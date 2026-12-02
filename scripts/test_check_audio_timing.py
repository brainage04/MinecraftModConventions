from __future__ import annotations

import array
import contextlib
import io
import json
import math
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

import check_audio_timing

BASE_EPOCH_S = 1_700_000_000.0
CLICK_FREQ_HZ = 2000.0
CLICK_DURATION_S = 0.015
CLICK_AMPLITUDE = 0.45
DECAY_TAU_S = 0.005


def write_synthetic_recording(
    directory: Path,
    name: str,
    duration_s: float,
    stage_presses_s: list[tuple[str, float, float, list[float]]],
    click_times_s: list[float],
) -> tuple[Path, Path, Path]:
    """Builds a small synthetic mp4 (AAC audio + blank video) with matching events.jsonl and json."""
    sr = check_audio_timing.SAMPLE_RATE
    total_samples = int(duration_s * sr)
    pcm = array.array("h", [0] * total_samples)
    click_len = int(CLICK_DURATION_S * sr)
    for click_t in click_times_s:
        start = int(click_t * sr)
        for offset in range(click_len):
            idx = start + offset
            if 0 <= idx < total_samples:
                t = offset / sr
                envelope = math.exp(-t / DECAY_TAU_S)
                sample = int(CLICK_AMPLITUDE * envelope * math.sin(2.0 * math.pi * CLICK_FREQ_HZ * t) * 32767)
                mixed = max(-32768, min(32767, pcm[idx] + sample))
                pcm[idx] = mixed

    raw_pcm = directory / f"{name}.s16le"
    raw_pcm.write_bytes(pcm.tobytes())

    video = directory / f"{name}.mp4"
    subprocess.run(
        [
            "ffmpeg", "-v", "error", "-y",
            "-f", "lavfi", "-i", f"color=c=black:s=160x90:r=30:d={duration_s:.3f}",
            "-f", "s16le", "-ar", str(sr), "-ac", "1", "-i", str(raw_pcm),
            "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
            "-c:a", "aac", "-b:a", "128k", "-shortest", str(video),
        ],
        check=True,
    )

    events_path = directory / f"{name}.events.jsonl"
    lines = [json.dumps({
        "tick": 0, "client_tick": 0,
        "time_millis": int(BASE_EPOCH_S * 1000),
        "event": "manifest",
        "streams": ["ticks", "stage_start", "stage_end"],
        "take_id": name,
        "schema": "mmc-events-1",
        "clock": "epoch-millis",
    })]
    tick_num = 1
    for stage_id, start_s, end_s, presses_s in stage_presses_s:
        lines.append(json.dumps({
            "tick": tick_num, "client_tick": tick_num,
            "time_millis": int(round((BASE_EPOCH_S + start_s) * 1000)),
            "event": "stage_start", "stage_id": stage_id,
        }))
        for press_s in presses_s:
            tick_num += 5
            lines.append(json.dumps({
                "tick": tick_num, "client_tick": tick_num, "server_tick": tick_num,
                "time_millis": int(round((BASE_EPOCH_S + press_s) * 1000)),
                "event": "tick", "down": [check_audio_timing.ATTACK_KEY],
                "press": [check_audio_timing.ATTACK_KEY],
            }))
        tick_num += 4
        lines.append(json.dumps({
            "tick": tick_num, "client_tick": tick_num,
            "time_millis": int(round((BASE_EPOCH_S + end_s) * 1000)),
            "event": "stage_end", "stage_id": stage_id,
        }))
    events_path.write_text("\n".join(lines) + "\n", encoding="utf-8")

    meta_path = directory / f"{name}.json"
    meta_path.write_text(json.dumps({
        "boundaries": {"selectedStartEpochSeconds": BASE_EPOCH_S},
        "events": str(events_path),
    }), encoding="utf-8")
    return video, events_path, meta_path


class ArgumentsAndSpacingTest(unittest.TestCase):
    def test_video_alone_or_with_sidecars(self) -> None:
        only_video = check_audio_timing.arguments(["take.mp4"])
        self.assertEqual(only_video.video, Path("take.mp4"))
        self.assertIsNone(only_video.events)
        self.assertIsNone(only_video.meta)

        explicit = check_audio_timing.arguments(["take.mp4", "take.events.jsonl", "take.json"])
        self.assertEqual(explicit.events, Path("take.events.jsonl"))
        self.assertEqual(explicit.meta, Path("take.json"))

    def test_extra_or_missing_arguments_exit_two(self) -> None:
        for argv in ([], ["a.mp4", "b.jsonl", "c.json", "extra"]):
            with self.subTest(argv=argv), contextlib.redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit) as exit_:
                    check_audio_timing.arguments(argv)
                self.assertEqual(exit_.exception.code, 2)

    def test_nominal_spacing_requires_four_regular_presses(self) -> None:
        short = [check_audio_timing.Press(t, idx * 5) for idx, t in enumerate([0.5, 0.75, 1.0])]
        self.assertIsNone(check_audio_timing.nominal_input_spacing_ms(short))

        irregular = [check_audio_timing.Press(t, None) for t in [0.5, 0.75, 1.5, 1.75]]
        self.assertIsNone(check_audio_timing.nominal_input_spacing_ms(irregular))

        # Alternating 233 and 267 ms (30 fps quantization of 5 ticks = 250 ms) is regular.
        quantized = [
            check_audio_timing.Press(t, 100 + idx * 5)
            for idx, t in enumerate([0.500, 0.767, 1.000, 1.267, 1.500, 1.767])
        ]
        self.assertEqual(check_audio_timing.nominal_input_spacing_ms(quantized), 250.0)


@unittest.skipUnless(
    shutil.which("ffmpeg") and shutil.which("ffprobe"),
    "ffmpeg and ffprobe are required",
)
class SyntheticAudioTimingTest(unittest.TestCase):
    def test_even_click_track_passes(self) -> None:
        presses = [0.500, 0.767, 1.000, 1.267, 1.500, 1.767, 2.000, 2.267]
        clicks = [p + 0.075 for p in presses]
        with tempfile.TemporaryDirectory() as tmp:
            video, events, meta = write_synthetic_recording(
                Path(tmp), "even", 2.8, [("stage.even", 0.3, 2.6, presses)], clicks
            )
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                status = check_audio_timing.main([str(video), str(events), str(meta)])
            self.assertEqual(status, 0, buf.getvalue())
            self.assertIn("PASS stage.even", buf.getvalue())

    def test_stride_two_iframes_click_track_passes(self) -> None:
        presses = [0.500, 0.750, 1.000, 1.250, 1.500, 1.750, 2.000, 2.250]
        # Every second swing lands a hit (500 ms spacing), as under vanilla i-frames.
        clicks = [presses[i] + 0.080 for i in range(0, len(presses), 2)]
        with tempfile.TemporaryDirectory() as tmp:
            video, events, meta = write_synthetic_recording(
                Path(tmp), "iframes", 2.8, [("stage.iframes", 0.3, 2.6, presses)], clicks
            )
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                status = check_audio_timing.main([str(video)])
            self.assertEqual(status, 0, buf.getvalue())
            self.assertIn("PASS stage.iframes", buf.getvalue())

    def test_bunched_click_track_fails_on_gap_deviation_and_spread(self) -> None:
        presses = [0.500, 0.750, 1.000, 1.250, 1.500, 1.750, 2.000, 2.250]
        # Click 2 sits 200 ms after click 1, click 3 jumps late to create a 380 ms hole then a 170 ms gap.
        # Every click stays after its press so this tests gap deviation and spread alone.
        clicks = [0.570, 0.770, 1.150, 1.320, 1.570, 1.820, 2.070, 2.320]
        with tempfile.TemporaryDirectory() as tmp:
            video, events, meta = write_synthetic_recording(
                Path(tmp), "bunched", 2.8, [("stage.bunched", 0.3, 2.6, presses)], clicks
            )
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                status = check_audio_timing.main([str(video), str(events), str(meta)])
            output = buf.getvalue()
            self.assertEqual(status, 1, output)
            self.assertIn("FAIL stage.bunched: uneven gap", output)
            self.assertIn("FAIL stage.bunched: gap spread", output)
            self.assertNotIn("early sound", output)

    def test_early_click_track_fails_on_causality(self) -> None:
        presses = [0.500, 0.750, 1.000, 1.250, 1.500, 1.750, 2.000, 2.250]
        # Exact 250 ms spacing (0 ms gap deviation and spread), but every click starts 30 ms before its press.
        clicks = [p - 0.030 for p in presses]
        with tempfile.TemporaryDirectory() as tmp:
            video, events, meta = write_synthetic_recording(
                Path(tmp), "early", 2.8, [("stage.early", 0.3, 2.6, presses)], clicks
            )
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                status = check_audio_timing.main([str(video), str(events), str(meta)])
            output = buf.getvalue()
            self.assertEqual(status, 1, output)
            self.assertIn("FAIL stage.early: early sound", output)
            self.assertNotIn("uneven gap", output)
            self.assertNotIn("gap spread", output)


if __name__ == "__main__":
    unittest.main()
