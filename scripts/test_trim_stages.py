from __future__ import annotations

import contextlib
import io
import json
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path

import trim_stages

VIDEO_START_MS = 1_000_000.0
LOG = """STAGE_START 1010000 first
STAGE_END 1020000 first
STAGE_START 1030000 last
STAGE_END 1040000 last
"""


def windows():
    return trim_stages.windows_from(LOG, VIDEO_START_MS, 1.0 / 30)


class WindowsTest(unittest.TestCase):
    def test_a_start_with_no_end_is_refused(self):
        with self.assertRaises(SystemExit):
            trim_stages.windows_from("STAGE_START 1010000 a\n", VIDEO_START_MS, 1.0 / 30)


class CutKeepsEveryStageTest(unittest.TestCase):
    def failures(self, source_seconds, cut_seconds):
        return trim_stages.cut_failures(windows(), source_seconds, cut_seconds)

    def expected_cut(self):
        return sum(finish - begin for begin, finish, _ in trim_stages.merge(windows()))

    def test_a_recording_that_stops_before_the_last_end_marker_and_its_tail_fails_naming_the_stage(self):
        failures = self.failures(40.05, self.expected_cut() - 0.07)

        self.assertEqual(len([f for f in failures if f.startswith("R2 FAIL stage last:")]), 1, failures)

    def test_a_recording_that_holds_every_tail_passes(self):
        self.assertEqual(self.failures(41.0, self.expected_cut()), [])

    def test_a_cut_shorter_than_its_windows_fails_naming_the_last_stage(self):
        failures = self.failures(41.0, self.expected_cut() - 1.0)

        self.assertEqual(len(failures), 1, failures)
        self.assertTrue(failures[0].startswith("R2 FAIL stage last: the cut film is"), failures[0])

    def test_a_cut_within_the_tolerance_of_its_windows_passes(self):
        self.assertEqual(self.failures(41.0, self.expected_cut() - trim_stages.CUT_TOLERANCE_S / 2), [])

    def test_overlapping_stages_are_one_clip_and_the_check_names_the_stage_that_ends_it(self):
        log = "STAGE_START 1010000 a\nSTAGE_START 1015000 b\nSTAGE_END 1020000 a\nSTAGE_END 1030000 b\n"
        raw = trim_stages.windows_from(log, VIDEO_START_MS, 1.0 / 30)
        self.assertEqual(len(trim_stages.merge(raw)), 1)
        failures = trim_stages.cut_failures(raw, 30.0, 25.0)
        self.assertTrue(any(f.startswith("R2 FAIL stage b:") for f in failures), failures)


FPS = 30
FRAME_S = 1.0 / FPS
# The caption is pushed on the first tick after the stage's start marker (the game logs a tick every 50 ms).
PUSH_MS = VIDEO_START_MS + 10_005
PUSHES = [(VIDEO_START_MS + 9_000, "old"), (PUSH_MS, "new")]
# The first frame at or after the push is frame 301 (10.005 s at 30 fps); the screen shows the caption one frame later.
CAPTION_FRAME = 302


class CaptionShownTest(unittest.TestCase):
    def kept(self):
        return trim_stages.windows_from(LOG, VIDEO_START_MS, FRAME_S, PUSHES)

    def test_a_stage_is_kept_from_the_frame_that_shows_its_caption_to_a_tail_after_its_end(self):
        first, last = self.kept()
        self.assertAlmostEqual(first[0], CAPTION_FRAME / FPS)
        self.assertAlmostEqual(first[1], 20.0 + trim_stages.TRAIL)
        self.assertEqual(first[2], "first")
        # No caption push inside the last stage: it is kept from the frame after its start marker.
        self.assertAlmostEqual(last[0], (30.0 * FPS + trim_stages.CAPTION_LAG_FRAMES) / FPS)

    def test_a_cut_that_starts_where_the_windows_say_has_no_frame_before_its_caption(self):
        self.assertEqual(trim_stages.caption_failures(self.kept(), LOG, VIDEO_START_MS, FRAME_S, PUSHES), [])

    def test_a_clip_that_keeps_lead_frames_before_its_caption_shows_fails_r5_naming_the_stage_and_frames(self):
        lead = 0.10
        early = [[10.0 - lead, 20.0 + trim_stages.TRAIL, "first"]]

        failures = trim_stages.caption_failures(early, LOG, VIDEO_START_MS, FRAME_S, PUSHES)

        self.assertEqual(failures, [f"R5 FAIL stage first: frames 297-{CAPTION_FRAME - 1} of the recording are kept "
                                    f"before the stage's caption shows on frame {CAPTION_FRAME}"])

    def test_a_clip_that_keeps_frames_after_its_stage_tail_fails_r5_naming_the_stage_and_frames(self):
        late = [[CAPTION_FRAME / FPS, 20.0 + trim_stages.TRAIL + 0.5, "first"]]

        failures = trim_stages.caption_failures(late, LOG, VIDEO_START_MS, FRAME_S, PUSHES)

        self.assertEqual(len(failures), 1, failures)
        self.assertTrue(failures[0].startswith("R5 FAIL stage first: frames 604-618 "), failures[0])

    def test_the_caption_lag_is_the_flipbooks_screen_lag(self):
        import flipbook

        self.assertEqual(trim_stages.CAPTION_LAG_FRAMES, flipbook.SCREEN_LAG_FRAMES)


class CutStartsAtItsCaptionTest(unittest.TestCase):
    """A recording whose frames are blue until the caption shows and red from then on."""
    START_MS = 1_000_000

    @classmethod
    def setUpClass(cls):
        cls.dir = Path(tempfile.mkdtemp())
        cls.video = cls.dir / "film.mp4"
        # Pushed 3.005 s in: the first frame at or after is frame 91, so the caption shows from frame 92.
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-filter_complex",
                        "color=c=blue:s=64x64:r=30,trim=end_frame=92[b];color=c=red:s=64x64:r=30,trim=end_frame=89[r];"
                        "[b][r]concat=n=2:v=1:a=0[v]", "-map", "[v]", "-c:v", "libx264", "-pix_fmt", "yuv420p",
                        "-crf", "10", str(cls.video)], check=True)
        cls.meta = cls.dir / "film.json"
        cls.events = cls.dir / "film.events.jsonl"
        cls.events.write_text("".join(json.dumps({"event": "tick", "time_millis": cls.START_MS + ms, "caption": text})
                                      + "\n" for ms, text in [(2900, "old"), (2950, "old"), (3005, "new"),
                                                              (3055, "new")]))
        cls.meta.write_text(json.dumps({"boundaries": {"selectedStartEpochSeconds": cls.START_MS / 1000},
                                        "events": str(cls.events)}))
        cls.log = cls.dir / "film.log"
        cls.log.write_text(f"STAGE_START {cls.START_MS + 3000} a\nSTAGE_END {cls.START_MS + 5000} a\n")

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.dir)

    def first_frame_is_red(self, cut):
        pixel = subprocess.run(["ffmpeg", "-v", "error", "-i", str(cut), "-frames:v", "1", "-vf", "scale=1:1",
                                "-f", "rawvideo", "-pix_fmt", "rgb24", "-"], check=True, capture_output=True).stdout
        return pixel[0] > 200 and pixel[2] < 60

    def test_the_first_frame_of_the_cut_shows_the_new_caption(self):
        cut = self.dir / "cut.mp4"
        with contextlib.redirect_stdout(io.StringIO()) as printed:
            status = trim_stages.main(["trim_stages.py", str(self.log), str(self.video), str(cut), str(self.meta)])

        self.assertEqual(status, 0, printed.getvalue())
        self.assertTrue(self.first_frame_is_red(cut), "the cut opens on a frame from before the caption")


class VideoStreamEndTest(unittest.TestCase):
    """A real recording whose audio runs past its video: the container is longer than the picture."""
    VIDEO_SECONDS = 6
    AUDIO_SECONDS = 10
    START_MS = 1_000_000

    @classmethod
    def setUpClass(cls):
        cls.dir = Path(tempfile.mkdtemp())
        cls.video = cls.dir / "film.mp4"
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i",
                        f"testsrc=s=160x90:r=30:d={cls.VIDEO_SECONDS}", "-f", "lavfi", "-i",
                        f"sine=d={cls.AUDIO_SECONDS}", "-c:v", "libx264", "-pix_fmt", "yuv420p", "-c:a", "aac",
                        str(cls.video)], check=True)
        cls.meta = cls.dir / "film.json"
        cls.meta.write_text(json.dumps({"boundaries": {"selectedStartEpochSeconds": cls.START_MS / 1000}}))

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.dir)

    def trim(self, name, end_ms):
        log = self.dir / f"{name}.log"
        log.write_text(f"STAGE_START {self.START_MS + 3000} a\nSTAGE_END {self.START_MS + end_ms} a\n")
        with contextlib.redirect_stdout(io.StringIO()) as printed:
            status = trim_stages.main(["trim_stages.py", str(log), str(self.video), str(self.dir / f"{name}.mp4"),
                                       str(self.meta)])
        return status, printed.getvalue()

    def test_the_video_end_is_the_end_of_the_picture_not_of_the_audio(self):
        self.assertAlmostEqual(trim_stages.video_end_seconds(self.video), self.VIDEO_SECONDS, delta=0.05)
        container = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0",
                                    str(self.video)], check=True, capture_output=True, text=True).stdout
        self.assertGreater(float(container), self.VIDEO_SECONDS + 3)

    def test_a_stage_that_ends_after_the_picture_but_inside_the_audio_fails_r2_naming_the_stage(self):
        status, printed = self.trim("late", 8000)

        self.assertEqual(status, trim_stages.RULE_FAILURE_STATUS, printed)
        self.assertIn("R2 FAIL stage a:", printed)

    def test_a_stage_that_ends_inside_the_picture_passes(self):
        status, printed = self.trim("early", 5000)

        self.assertEqual(status, 0, printed)


if __name__ == "__main__":
    unittest.main()
