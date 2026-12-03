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
DEFAULT_SERVER_TICKS_PER_SECOND = 20


def write_synthetic_recording(
    directory: Path,
    name: str,
    duration_s: float,
    stage_presses_s: list[tuple[str, float, float, list[float]]],
    click_times_s: list[float],
    extra_clicks: list[tuple[float, float]] | None = None,
    pcm_hook=None,
    stage_tick_rates: dict[str, float] | None = None,
) -> tuple[Path, Path, Path]:
    """Builds a small synthetic mp4 (AAC audio + blank video) with matching events.jsonl and json."""
    sr = check_audio_timing.SAMPLE_RATE
    total_samples = int(duration_s * sr)
    pcm = array.array("h", [0] * total_samples)
    click_len = int(CLICK_DURATION_S * sr)

    def mix_click(click_t: float, amplitude: float) -> None:
        start = int(click_t * sr)
        for offset in range(click_len):
            idx = start + offset
            if 0 <= idx < total_samples:
                t = offset / sr
                envelope = math.exp(-t / DECAY_TAU_S)
                sample = int(amplitude * envelope * math.sin(2.0 * math.pi * CLICK_FREQ_HZ * t) * 32767)
                pcm[idx] = max(-32768, min(32767, pcm[idx] + sample))

    for click_t in click_times_s:
        mix_click(click_t, CLICK_AMPLITUDE)
    for click_t, amplitude in (extra_clicks or []):
        mix_click(click_t, amplitude)
    if pcm_hook is not None:
        pcm_hook(pcm, sr)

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
        prev_press_s: float | None = None
        for press_s in presses_s:
            tick_rate = (stage_tick_rates or {}).get(stage_id, DEFAULT_SERVER_TICKS_PER_SECOND)
            step = 5 if prev_press_s is None else max(1, int(round((press_s - prev_press_s) * tick_rate)))
            tick_num += step
            prev_press_s = press_s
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
    def test_video_alone_or_with_sidecars_and_strides(self) -> None:
        only_video = check_audio_timing.arguments(["take.mp4"])
        self.assertEqual(only_video.video, Path("take.mp4"))
        self.assertIsNone(only_video.events)
        self.assertIsNone(only_video.meta)
        self.assertEqual(only_video.stride, [])

        explicit = check_audio_timing.arguments([
            "--stride", "stage.a=2", "--stride", "stage.a=2:0", "--stride", "stage.b=2:1",
            "take.mp4", "take.events.jsonl", "take.json",
        ])
        self.assertEqual(explicit.events, Path("take.events.jsonl"))
        self.assertEqual(explicit.meta, Path("take.json"))
        self.assertEqual(
            check_audio_timing.parse_strides(explicit.stride),
            {
                "stage.a": check_audio_timing.StrideSpec(2, 0),
                "stage.b": check_audio_timing.StrideSpec(2, 1),
            },
        )

    def test_extra_or_missing_arguments_exit_two(self) -> None:
        for argv in ([], ["a.mp4", "b.jsonl", "c.json", "extra"]):
            with self.subTest(argv=argv), contextlib.redirect_stderr(io.StringIO()):
                with self.assertRaises(SystemExit) as exit_:
                    check_audio_timing.arguments(argv)
                self.assertEqual(exit_.exception.code, 2)

    def test_invalid_stride_specs_exit_two(self) -> None:
        bad_cases = (
            ["noequals"],
            ["=2"],
            ["stage="],
            ["stage=0"],
            ["stage=-1"],
            ["stage=abc"],
            ["stage=2:"],
            ["stage=2:2"],
            ["stage=2:-1"],
            ["stage=2:abc"],
            ["stage=2:0:1"],
            ["a=1", "a=2"],
            ["a=2", "a=2:1"],
        )
        for bad in bad_cases:
            with self.subTest(bad=bad):
                with self.assertRaises(check_audio_timing.InputError):
                    check_audio_timing.parse_strides(bad)
                err = io.StringIO()
                with contextlib.redirect_stderr(err):
                    status = check_audio_timing.main([x for s in bad for x in ("--stride", s)] + ["video.mp4"])
                self.assertEqual(status, 2)
                self.assertIn("error:", err.getvalue())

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
        self.assertAlmostEqual(check_audio_timing.nominal_input_spacing_ms(quantized), 253.4)


@unittest.skipUnless(
    shutil.which("ffmpeg") and shutil.which("ffprobe"),
    "ffmpeg and ffprobe are required",
)
class SyntheticAudioTimingTest(unittest.TestCase):
    def test_normal_and_nondefault_rate_stages_are_both_evaluated(self) -> None:
        normal = [0.5, 0.75, 1.0, 1.25]
        slow = [2.0, 2.5, 3.0, 3.5]
        stages = [("normal", 0.3, 1.5, normal), ("slow", 1.8, 3.8, slow)]
        for missing_stage in (None, "normal", "slow"):
            with self.subTest(missing_stage=missing_stage), tempfile.TemporaryDirectory() as tmp:
                clicks = [press + 0.075 for stage, _, _, presses in stages
                          if stage != missing_stage for press in presses]
                video, events, meta = write_synthetic_recording(
                    Path(tmp), "mixed_rates", 4.0, stages, clicks,
                    stage_tick_rates={"slow": DEFAULT_SERVER_TICKS_PER_SECOND / 2},
                )
                results = check_audio_timing.check_recording(video, events, meta)
                self.assertEqual({result.stage_id for result in results}, {"normal", "slow"})
                for result in results:
                    self.assertEqual(result.status, check_audio_timing.STATUS_FAIL
                                     if result.stage_id == missing_stage else check_audio_timing.STATUS_PASS)
                output = io.StringIO()
                with contextlib.redirect_stdout(output):
                    status = check_audio_timing.main([str(video)])
                self.assertEqual(status, 0 if missing_stage is None else 1, output.getvalue())

    def test_irregular_attack_stage_fails_without_skipping_small_or_nonattack_stages(self) -> None:
        normal = [0.5, 0.75, 1.0, 1.25]
        irregular = [2.0, 2.25, 3.0, 3.25]
        stages = [
            ("normal", 0.3, 1.5, normal),
            ("irregular", 1.8, 3.5, irregular),
            ("small", 3.6, 3.9, [3.7]),
            ("nonattack", 4.0, 4.2, []),
        ]
        with tempfile.TemporaryDirectory() as tmp:
            video, events, meta = write_synthetic_recording(
                Path(tmp), "irregular", 4.4, stages, [press + 0.075 for press in normal],
            )
            results = check_audio_timing.check_recording(video, events, meta)
            self.assertEqual({result.stage_id for result in results}, {"normal", "irregular"})
            result = next(result for result in results if result.stage_id == "irregular")
            self.assertEqual(result.status, check_audio_timing.STATUS_NOT_EVALUATED)
            self.assertIn("irregular", result.reason)
            output = io.StringIO()
            with contextlib.redirect_stdout(output):
                status = check_audio_timing.main([str(video)])
            self.assertEqual(status, 1, output.getvalue())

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

    def test_stride_two_iframes_click_track_passes_only_with_explicit_flag(self) -> None:
        presses = [0.500, 0.750, 1.000, 1.250, 1.500, 1.750, 2.000, 2.250]
        # Every second swing lands a hit (500 ms spacing), as under vanilla i-frames.
        clicks = [presses[i] + 0.080 for i in range(0, len(presses), 2)]
        with tempfile.TemporaryDirectory() as tmp:
            video, _, _ = write_synthetic_recording(
                Path(tmp), "iframes", 2.8, [("stage.iframes", 0.3, 2.6, presses)], clicks
            )
            # Without --stride, losing alternating hits in an expected stride-1 stage MUST fail.
            buf_default = io.StringIO()
            with contextlib.redirect_stdout(buf_default):
                default_status = check_audio_timing.main([str(video)])
            self.assertEqual(default_status, 1, buf_default.getvalue())
            self.assertIn("FAIL stage.iframes: missing or merged hits", buf_default.getvalue())
            self.assertIn("FAIL stage.iframes: uneven gap", buf_default.getvalue())

            # With explicit --stride stage.iframes=2, the same recording passes.
            buf_stride = io.StringIO()
            with contextlib.redirect_stdout(buf_stride):
                stride_status = check_audio_timing.main(["--stride", "stage.iframes=2", str(video)])
            self.assertEqual(stride_status, 0, buf_stride.getvalue())
            self.assertIn("PASS stage.iframes", buf_stride.getvalue())

    def test_stride_phase_is_explicit_for_five_press_stages(self) -> None:
        presses = [0.500, 0.750, 1.000, 1.250, 1.500]
        with tempfile.TemporaryDirectory() as tmp:
            # Five presses with hits on presses 1 and 3 (phase 1): passes with 2:1, fails with phase 0.
            phase1_clicks = [presses[1] + 0.080, presses[3] + 0.080]
            vid_p1, ev_p1, meta_p1 = write_synthetic_recording(
                Path(tmp), "phase1", 2.2, [("stage.p1", 0.3, 2.0, presses)], phase1_clicks
            )
            buf_p1 = io.StringIO()
            with contextlib.redirect_stdout(buf_p1):
                status_p1 = check_audio_timing.main([
                    "--stride", "stage.p1=2:1", str(vid_p1), str(ev_p1), str(meta_p1)
                ])
            self.assertEqual(status_p1, 0, buf_p1.getvalue())
            self.assertIn("PASS stage.p1: 2/2 onsets", buf_p1.getvalue())

            buf_p1_wrong = io.StringIO()
            with contextlib.redirect_stdout(buf_p1_wrong):
                status_p1_wrong = check_audio_timing.main([
                    "--stride", "stage.p1=2", str(vid_p1), str(ev_p1), str(meta_p1)
                ])
            self.assertEqual(status_p1_wrong, 1, buf_p1_wrong.getvalue())
            self.assertIn("FAIL stage.p1: missing or merged hits", buf_p1_wrong.getvalue())

            # Five presses with phase-0 hits on presses 0 and 2 only (missing third hit on press 4):
            # fails with phase 0 (missing hit) and fails with phase 1 (pairing never shifts to audio).
            phase0_missing = [presses[0] + 0.080, presses[2] + 0.080]
            vid_p0, ev_p0, meta_p0 = write_synthetic_recording(
                Path(tmp), "phase0_missing", 2.2, [("stage.p0", 0.3, 2.0, presses)], phase0_missing
            )
            buf_p0 = io.StringIO()
            with contextlib.redirect_stdout(buf_p0):
                status_p0 = check_audio_timing.main([
                    "--stride", "stage.p0=2", str(vid_p0), str(ev_p0), str(meta_p0)
                ])
            self.assertEqual(status_p0, 1, buf_p0.getvalue())
            self.assertIn("FAIL stage.p0: missing or merged hits", buf_p0.getvalue())

            buf_p0_as_p1 = io.StringIO()
            with contextlib.redirect_stdout(buf_p0_as_p1):
                status_p0_as_p1 = check_audio_timing.main([
                    "--stride", "stage.p0=2:1", str(vid_p0), str(ev_p0), str(meta_p0)
                ])
            self.assertEqual(status_p0_as_p1, 1, buf_p0_as_p1.getvalue())
            self.assertIn("FAIL stage.p0: early sound", buf_p0_as_p1.getvalue())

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

    def test_missing_merged_truncated_and_silent_tracks_fail(self) -> None:
        presses = [0.500, 0.750, 1.000, 1.250, 1.500, 1.750, 2.000, 2.250]
        normal = [p + 0.075 for p in presses]
        cases = [
            # End-of-stage 20 ms double: hit 8 jumps 230 ms early to 20 ms after hit 7 (below 45 ms refractory).
            ("end_20ms_double", normal[:7] + [normal[6] + 0.020]),
            # End-of-stage 0 ms merge: hit 7 and hit 8 superimposed on the exact same sample.
            ("end_0ms_merge", normal[:7] + [normal[6]]),
            # Truncated audio: only 3 of 8 hits present.
            ("truncated_3_of_8", normal[:3]),
            # Silent track: 0 hits.
            ("silent", []),
        ]
        with tempfile.TemporaryDirectory() as tmp:
            for name, clicks in cases:
                with self.subTest(case=name):
                    video, events, meta = write_synthetic_recording(
                        Path(tmp), name, 2.8, [(f"stage.{name}", 0.3, 2.6, presses)], clicks
                    )
                    buf = io.StringIO()
                    with contextlib.redirect_stdout(buf):
                        status = check_audio_timing.main([str(video), str(events), str(meta)])
                    output = buf.getvalue()
                    self.assertEqual(status, 1, output)
                    self.assertIn(f"FAIL stage.{name}: missing or merged hits", output)

    def test_mismatched_timeline_outside_video_fails(self) -> None:
        # Stage presses sit past the 1.0 s video duration.
        presses = [5.000, 5.250, 5.500, 5.750]
        with tempfile.TemporaryDirectory() as tmp:
            video, events, meta = write_synthetic_recording(
                Path(tmp), "outside", 1.0, [("stage.outside", 4.9, 6.0, presses)], []
            )
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                status = check_audio_timing.main([str(video), str(events), str(meta)])
            output = buf.getvalue()
            self.assertEqual(status, 1, output)
            self.assertIn("FAIL stage.outside: missing or merged hits", output)
            self.assertIn("video duration", output)

    def test_no_evaluated_stage_or_unmatched_stride_exits_one(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            # No stage with >= 4 regular presses: must print NOT EVALUATED and exit 1.
            video_none, ev_none, meta_none = write_synthetic_recording(
                Path(tmp), "none", 1.5, [("stage.short", 0.3, 1.0, [0.5, 0.75])], [0.58, 0.83]
            )
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                status = check_audio_timing.main([str(video_none), str(ev_none), str(meta_none)])
            self.assertEqual(status, 1, buf.getvalue())
            self.assertIn("NOT EVALUATED", buf.getvalue())

            # A passing stage plus an unmatched --stride flag must report NOT EVALUATED and exit 1.
            presses = [0.500, 0.750, 1.000, 1.250]
            clicks = [p + 0.075 for p in presses]
            video_ok, ev_ok, meta_ok = write_synthetic_recording(
                Path(tmp), "ok", 1.8, [("stage.ok", 0.3, 1.6, presses)], clicks
            )
            buf2 = io.StringIO()
            with contextlib.redirect_stdout(buf2):
                status2 = check_audio_timing.main([
                    "--stride", "stage.missing=2", str(video_ok), str(ev_ok), str(meta_ok)
                ])
            self.assertEqual(status2, 1, buf2.getvalue())
            self.assertIn("NOT EVALUATED stage.missing", buf2.getvalue())

            # A stride that leaves fewer than 2 expected hits cannot check spacing -> NOT EVALUATED, exit 1.
            buf3 = io.StringIO()
            with contextlib.redirect_stdout(buf3):
                status3 = check_audio_timing.main([
                    "--stride", "stage.ok=4", str(video_ok), str(ev_ok), str(meta_ok)
                ])
            self.assertEqual(status3, 1, buf3.getvalue())
            self.assertIn("NOT EVALUATED stage.ok", buf3.getvalue())

    def test_early_first_hit_detected_when_stage_start_is_two_ms_before_first_press(self) -> None:
        presses = [0.500, 0.750, 1.000, 1.250, 1.500, 1.750, 2.000, 2.250]
        # stage_start sits 2 ms before press 0, matching round 11 thorns-off and cooldown-off.
        stage_start = 0.498
        with tempfile.TemporaryDirectory() as tmp:
            # All 8 clicks shifted 120 ms early: hit 1 sits 118 ms before stage_start and must not be clipped.
            clicks_shifted = [p - 0.120 for p in presses]
            video, events, meta = write_synthetic_recording(
                Path(tmp), "tight_all_early", 2.8,
                [("stage.tight", stage_start, 2.6, presses)], clicks_shifted,
            )
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                status = check_audio_timing.main([str(video), str(events), str(meta)])
            output = buf.getvalue()
            self.assertEqual(status, 1, output)
            self.assertIn("FAIL stage.tight: early sound", output)
            self.assertNotIn("missing or merged hits", output)

            # Single early hit 1 at -13 ms (11 ms before stage_start), matching round 11 thorns-off.
            clicks_hit1_early = [presses[0] - 0.013] + [p + 0.075 for p in presses[1:]]
            video_h1, events_h1, meta_h1 = write_synthetic_recording(
                Path(tmp), "tight_hit1_early", 2.8,
                [("stage.tight", stage_start, 2.6, presses)], clicks_hit1_early,
            )
            buf_h1 = io.StringIO()
            with contextlib.redirect_stdout(buf_h1):
                status_h1 = check_audio_timing.main([str(video_h1), str(events_h1), str(meta_h1)])
            output_h1 = buf_h1.getvalue()
            self.assertEqual(status_h1, 1, output_h1)
            self.assertIn("FAIL stage.tight: early sound", output_h1)
            self.assertNotIn("missing or merged hits", output_h1)

            # A touching zero-press stage still bounds the next stage's pre-search, so an early
            # Hit 1 at -50 ms inside it is clipped: the take fails on the missing hit.
            clicks_hit1_in_silent = [presses[0] - 0.050] + [p + 0.075 for p in presses[1:]]
            video_silent_prev, events_silent_prev, meta_silent_prev = write_synthetic_recording(
                Path(tmp), "silent_prev", 2.8,
                [("stage.ready", 0.100, 0.497, []), ("stage.tight", stage_start, 2.6, presses)],
                clicks_hit1_in_silent,
            )
            buf_silent_prev = io.StringIO()
            with contextlib.redirect_stdout(buf_silent_prev):
                status_silent_prev = check_audio_timing.main([
                    str(video_silent_prev), str(events_silent_prev), str(meta_silent_prev)
                ])
            output_silent_prev = buf_silent_prev.getvalue()
            self.assertEqual(status_silent_prev, 1, output_silent_prev)
            self.assertIn("FAIL stage.tight: missing or merged hits", output_silent_prev)

            # A click inside a checked previous stage within PRE_SEARCH_S stays excluded by its end boundary.
            # Last prev click sits at 1.400 s, 100 ms before next_presses[0] = 1.500 s (inside PRE_SEARCH_S = 150 ms).
            prev_presses = [0.575, 0.825, 1.075, 1.325]
            next_presses = [1.500, 1.750, 2.000, 2.250]
            prev_clicks = [p + 0.075 for p in prev_presses]
            next_clicks = [p + 0.075 for p in next_presses]
            video_prev, events_prev, meta_prev = write_synthetic_recording(
                Path(tmp), "prev_boundary", 2.8,
                [("stage.prev", 0.400, 1.450, prev_presses), ("stage.tight", 1.498, 2.6, next_presses)],
                prev_clicks + next_clicks,
            )
            buf_prev = io.StringIO()
            with contextlib.redirect_stdout(buf_prev):
                status_prev = check_audio_timing.main([str(video_prev), str(events_prev), str(meta_prev)])
            self.assertEqual(status_prev, 0, buf_prev.getvalue())
            self.assertIn("PASS stage.prev: 4/4 onsets", buf_prev.getvalue())
            self.assertIn("PASS stage.tight: 4/4 onsets", buf_prev.getvalue())

            # An unchecked one-press stage with a sound still bounds the next stage's pre-search,
            # so its click 100 ms before the next press 0 is not counted as the next stage's.
            video_one, events_one, meta_one = write_synthetic_recording(
                Path(tmp), "unchecked_prev", 2.8,
                [("stage.prev", 0.400, 1.450, [1.325]), ("stage.tight", 1.498, 2.6, next_presses)],
                [1.400] + next_clicks,
            )
            buf_one = io.StringIO()
            with contextlib.redirect_stdout(buf_one):
                status_one = check_audio_timing.main([str(video_one), str(events_one), str(meta_one)])
            self.assertEqual(status_one, 0, buf_one.getvalue())
            self.assertIn("PASS stage.tight: 4/4 onsets", buf_one.getvalue())

            # The same holds for a zero-press stage that owns a sound: its click 100 ms before the
            # next press 0 is not counted as the next stage's.
            video_zero, events_zero, meta_zero = write_synthetic_recording(
                Path(tmp), "zero_press_prev", 2.8,
                [("stage.prev", 0.400, 1.450, []), ("stage.tight", 1.498, 2.6, next_presses)],
                [1.400] + next_clicks,
            )
            buf_zero = io.StringIO()
            with contextlib.redirect_stdout(buf_zero):
                status_zero = check_audio_timing.main([str(video_zero), str(events_zero), str(meta_zero)])
            self.assertEqual(status_zero, 0, buf_zero.getvalue())
            self.assertIn("PASS stage.tight: 4/4 onsets", buf_zero.getvalue())

    def test_sustained_hit_tail_with_sharp_internal_step_is_not_an_extra_onset(self) -> None:
        presses = [0.500, 0.750, 1.000, 1.250, 1.500, 1.750]
        clicks = [p + 0.075 for p in presses]

        def add_sustained_tails(pcm: array.array, sr: int) -> None:
            # Each hit carries a loud low-frequency sustained tail (250 Hz, amplitude 0.28) from +12 ms to +110 ms,
            # with a sharp 2000 Hz internal step at +80 ms at the same envelope peak (matching round 11 sword tails).
            tail_amp = 0.28
            for hit_t in clicks:
                start_i = int((hit_t + 0.012) * sr)
                step_i = int((hit_t + 0.080) * sr)
                step_end_i = int((hit_t + 0.095) * sr)
                end_i = int((hit_t + 0.110) * sr)
                for idx in range(start_i, min(end_i, len(pcm))):
                    t = (idx - start_i) / sr
                    if step_i <= idx < step_end_i:
                        dt = (idx - step_i) / sr
                        val = int(tail_amp * math.sin(2.0 * math.pi * CLICK_FREQ_HZ * dt) * 32767)
                    else:
                        val = int(tail_amp * math.sin(2.0 * math.pi * 250.0 * t) * 32767)
                    pcm[idx] = max(-32768, min(32767, val))

        with tempfile.TemporaryDirectory() as tmp:
            video, events, meta = write_synthetic_recording(
                Path(tmp), "tail_step", 2.3,
                [("stage.tail", 0.3, 2.1, presses)], clicks, pcm_hook=add_sustained_tails,
            )
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                status = check_audio_timing.main([str(video), str(events), str(meta)])
            self.assertEqual(status, 0, buf.getvalue())
            self.assertIn("PASS stage.tail: 6/6 onsets", buf.getvalue())

    def test_mixed_loudness_stage_with_two_loud_and_two_normal_hits_passes(self) -> None:
        presses = [0.500, 0.750, 1.000, 1.250]
        mixed_clicks = [
            (presses[0] + 0.075, 0.32),
            (presses[1] + 0.075, 0.165),
            (presses[2] + 0.075, 0.32),
            (presses[3] + 0.075, 0.165),
        ]
        with tempfile.TemporaryDirectory() as tmp:
            video, events, meta = write_synthetic_recording(
                Path(tmp), "mixed_loudness", 1.9,
                [("stage.mixed", 0.3, 1.7, presses)], [], extra_clicks=mixed_clicks,
            )
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                status = check_audio_timing.main([str(video), str(events), str(meta)])
            self.assertEqual(status, 0, buf.getvalue())
            self.assertIn("PASS stage.mixed: 4/4 onsets", buf.getvalue())

    def test_sparse_long_stage_rejects_background_transients_above_min_floor(self) -> None:
        # 5 s stage with 4 presses (1 s spacing) and stride 2 -> 2 real hits (30 ms total, 0.6% of window).
        # Scattered quiet pulses at amplitude 0.09 (above MIN_PEAK=0.05) must not trigger false onsets.
        presses = [0.800, 1.800, 2.800, 3.800]
        clicks = [presses[0] + 0.080, presses[2] + 0.080]
        background_pulses = [(0.500 + i * 0.250, 0.09) for i in range(16)
                             if all(abs((0.500 + i * 0.250) - c) > 0.080 for c in clicks)]
        with tempfile.TemporaryDirectory() as tmp:
            video, events, meta = write_synthetic_recording(
                Path(tmp), "sparse", 5.2,
                [("stage.sparse", 0.3, 4.9, presses)], clicks, extra_clicks=background_pulses,
            )
            buf = io.StringIO()
            with contextlib.redirect_stdout(buf):
                status = check_audio_timing.main([
                    "--stride", "stage.sparse=2", str(video), str(events), str(meta)
                ])
            self.assertEqual(status, 0, buf.getvalue())
            self.assertIn("PASS stage.sparse: 2/2 onsets", buf.getvalue())


@unittest.skipUnless(
    shutil.which("ffmpeg") and shutil.which("ffprobe"),
    "ffmpeg and ffprobe are required",
)
class MalformedInputExitCodeTest(unittest.TestCase):
    def test_metadata_named_events_cannot_fall_back_but_explicit_override_works(self) -> None:
        presses = [0.5, 0.75, 1.0, 1.25]
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            video, events, meta = write_synthetic_recording(
                root, "authoritative", 1.8, [("stage.ok", 0.3, 1.6, presses)],
                [press + 0.075 for press in presses],
            )
            metadata = json.loads(meta.read_text())
            for unusable in (root / "missing.events.jsonl", root):
                with self.subTest(path=unusable):
                    metadata["events"] = str(unusable)
                    meta.write_text(json.dumps(metadata))
                    error = io.StringIO()
                    with contextlib.redirect_stderr(error), contextlib.redirect_stdout(io.StringIO()):
                        status = check_audio_timing.main([str(video)])
                    self.assertEqual(status, 2, error.getvalue())
                    self.assertIn(str(unusable), error.getvalue())
                    self.assertIn("explicit events positional argument", error.getvalue())
                    with contextlib.redirect_stdout(io.StringIO()):
                        self.assertEqual(check_audio_timing.main([str(video), str(events)]), 0)
            del metadata["events"]
            meta.write_text(json.dumps(metadata))
            with contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(check_audio_timing.main([str(video)]), 0)

    def test_malformed_inputs_exit_two(self) -> None:
        presses = [0.500, 0.750, 1.000, 1.250]
        clicks = [p + 0.075 for p in presses]
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            video, events, meta = write_synthetic_recording(
                root, "valid", 1.8, [("stage.ok", 0.3, 1.6, presses)], clicks
            )

            # 1. Malformed JSON in metadata.
            bad_meta_json = root / "bad_meta.json"
            bad_meta_json.write_text("{not json", encoding="utf-8")

            # 2. Non-object JSON in metadata (a list).
            list_meta = root / "list_meta.json"
            list_meta.write_text("[1, 2, 3]", encoding="utf-8")

            # 3. Missing boundaries.selectedStartEpochSeconds.
            missing_start = root / "missing_start.json"
            missing_start.write_text(json.dumps({"boundaries": {}}), encoding="utf-8")

            # 4. Non-numeric and boolean selectedStartEpochSeconds.
            str_start = root / "str_start.json"
            str_start.write_text(
                json.dumps({"boundaries": {"selectedStartEpochSeconds": "nope"}}), encoding="utf-8"
            )
            bool_start = root / "bool_start.json"
            bool_start.write_text(
                json.dumps({"boundaries": {"selectedStartEpochSeconds": True}}), encoding="utf-8"
            )

            # 5. Malformed JSON and non-object line in events.jsonl.
            bad_events = root / "bad.events.jsonl"
            bad_events.write_text("{broken\n", encoding="utf-8")
            list_events = root / "list.events.jsonl"
            list_events.write_text("[1, 2]\n", encoding="utf-8")
            missing_stage_id = root / "no_id.events.jsonl"
            missing_stage_id.write_text(
                json.dumps({"time_millis": int(BASE_EPOCH_S * 1000), "event": "stage_start"}) + "\n",
                encoding="utf-8",
            )

            # 6. Non-UTF-8 bytes in metadata and event logs.
            non_utf8_meta = root / "binary_meta.json"
            non_utf8_meta.write_bytes(b"\xff\xfe\x80\x81")
            non_utf8_events = root / "binary.events.jsonl"
            non_utf8_events.write_bytes(b"\xff\xfe\x80\x81")

            # 7. Audio-less video.
            no_audio = root / "no_audio.mp4"
            subprocess.run(
                [
                    "ffmpeg", "-v", "error", "-y",
                    "-f", "lavfi", "-i", "color=c=black:s=160x90:r=30:d=1.0",
                    "-an", "-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p",
                    str(no_audio),
                ],
                check=True,
            )

            cases = [
                ("malformed_meta_json", [str(video), str(events), str(bad_meta_json)]),
                ("non_object_meta", [str(video), str(events), str(list_meta)]),
                ("missing_selected_start", [str(video), str(events), str(missing_start)]),
                ("string_selected_start", [str(video), str(events), str(str_start)]),
                ("bool_selected_start", [str(video), str(events), str(bool_start)]),
                ("malformed_events_json", [str(video), str(bad_events), str(meta)]),
                ("non_object_events_line", [str(video), str(list_events), str(meta)]),
                ("missing_stage_id", [str(video), str(missing_stage_id), str(meta)]),
                ("non_utf8_meta", [str(video), str(events), str(non_utf8_meta)]),
                ("non_utf8_events", [str(video), str(non_utf8_events), str(meta)]),
                ("audioless_video", [str(no_audio), str(events), str(meta)]),
            ]
            for label, argv in cases:
                with self.subTest(case=label):
                    err = io.StringIO()
                    with contextlib.redirect_stderr(err):
                        status = check_audio_timing.main(argv)
                    self.assertEqual(status, 2, f"{label}: stderr={err.getvalue()!r}")
                    self.assertIn("error:", err.getvalue())

            # Also verify non-object metadata when sidecars are resolved automatically (events omitted).
            auto_vid = root / "auto_bad.mp4"
            shutil.copy2(video, auto_vid)
            (root / "auto_bad.json").write_text("[]", encoding="utf-8")
            err = io.StringIO()
            with contextlib.redirect_stderr(err):
                status = check_audio_timing.main([str(auto_vid)])
            self.assertEqual(status, 2, err.getvalue())
            self.assertIn("error:", err.getvalue())


if __name__ == "__main__":
    unittest.main()
