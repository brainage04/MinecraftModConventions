from __future__ import annotations

import contextlib
import io
import json
import math
import shutil
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import flipbook
import trim_stages

START_MS = 1_000_000
WIDTH, HEIGHT = 1920, 1080
STAGE_START_S = 3.0
STAGE_END_S = 6.0
PUSH_S = 3.005
TICK_S = 0.05
FILM_SECONDS = 8
MAX_LAG = trim_stages.MAX_CAPTION_LAG_FRAMES


def caption_box():
    return flipbook.overlay_geometry(WIDTH, HEIGHT, "showcase").caption


# Each frame's top-left corner has a grey level that steps by MARKER_STEP with the frame number, so a frame of the
# source can be told from its neighbours after the encoder's noise.
MARKER_SIZE = 50
MARKER_STEP = 4
MARKER_SPAN = 216
MARKER_BASE = 16


def marker_of(video, index):
    return subprocess.run(["ffmpeg", "-v", "error", "-i", str(video), "-vf",
                           f"select=eq(n\\,{index}),crop={MARKER_SIZE}:{MARKER_SIZE}:0:0,scale=1:1",
                           "-frames:v", "1", "-f", "rawvideo", "-pix_fmt", "gray", "-"],
                          check=True, capture_output=True).stdout[0]

def make_video(path, fps, caption_frame, audio_seconds=0):
    """A black picture whose caption box is white from `caption_frame` on."""
    x, y, w, h = caption_box()
    command = ["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i",
               f"color=c=black:s={WIDTH}x{HEIGHT}:r={fps}:d={FILM_SECONDS}"]
    if audio_seconds:
        command += ["-f", "lavfi", "-i", f"sine=d={audio_seconds}"]
    command += ["-vf", f"geq=lum='if(lt(X,{MARKER_SIZE})*lt(Y,{MARKER_SIZE}),mod(N*{MARKER_STEP},{MARKER_SPAN})"
                       f"+{MARKER_BASE},lum(X,Y))':cb=128:cr=128,"
                       f"drawbox=x={x}:y={y}:w={w}:h={h}:color=white:t=fill:enable='gte(n,{caption_frame})'",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-crf", "10"]
    if audio_seconds:
        command += ["-c:a", "aac"]
    subprocess.run(command + [str(path)], check=True)


def write_events(path, pushes_at_s=(PUSH_S,), until_s=7.0, truncate_last=False):
    """A tick every 50 ms from 2.5 s, whose caption starts as "old" and becomes "new" at each push time."""
    lines = []
    caption = "old"
    pushes = sorted(pushes_at_s)
    t = 2.5
    while t <= until_s:
        if pushes and t >= pushes[0]:
            caption = "new"
            pushes.pop(0)
        lines.append(json.dumps({"event": "tick", "time_millis": START_MS + round(t * 1000), "caption": caption}))
        t += TICK_S
    text = "\n".join(lines) + "\n"
    if truncate_last:
        text = text[:-30]
    Path(path).write_text(text)


def frame_at_or_after(seconds, fps):
    return math.ceil(seconds * fps - 1e-6)


class Fixture:
    def __init__(self, test, fps=30, caption_frame=None, audio_seconds=0, **events):
        self.dir = Path(tempfile.mkdtemp())
        test.addCleanup(shutil.rmtree, self.dir)
        self.fps = fps
        self.video = self.dir / "film.mp4"
        make_video(self.video, fps, caption_frame if caption_frame is not None else 10 ** 6, audio_seconds)
        self.events = self.dir / "film.events.jsonl"
        write_events(self.events, **events)
        self.meta = self.dir / "film.json"
        self.meta.write_text(json.dumps({"profile": "showcase", "events": str(self.events),
                                         "boundaries": {"selectedStartEpochSeconds": START_MS / 1000}}))
        self.log = self.dir / "film.log"
        self.log.write_text(f"STAGE_START {START_MS + round(STAGE_START_S * 1000)} a\n"
                            f"STAGE_END {START_MS + round(STAGE_END_S * 1000)} a\n")
        self.cut = self.dir / "cut.mp4"

    def trim(self):
        with contextlib.redirect_stdout(io.StringIO()) as printed:
            status = trim_stages.main(["trim_stages.py", str(self.log), str(self.video), str(self.cut),
                                       str(self.meta)])
        return status, printed.getvalue()

    def cut_frames(self):
        return int(subprocess.run(["ffprobe", "-v", "error", "-count_frames", "-select_streams", "v:0",
                                   "-show_entries", "stream=nb_read_frames", "-of", "csv=p=0", str(self.cut)],
                                  check=True, capture_output=True, text=True).stdout.strip())

    def first_frame_box_is_white(self):
        x, y, w, h = caption_box()
        pixel = subprocess.run(["ffmpeg", "-v", "error", "-i", str(self.cut), "-frames:v", "1", "-vf",
                                f"crop={w}:{h}:{x}:{y},scale=1:1", "-f", "rawvideo", "-pix_fmt", "gray", "-"],
                               check=True, capture_output=True).stdout
        return pixel[0] > 200

    def first_frame_is(self, index):
        """Whether the cut's first frame is source frame `index`, by the frame-number marker in its corner."""
        cut = marker_of(self.cut, 0)
        return abs(cut - marker_of(self.video, index)) < min(
            abs(cut - marker_of(self.video, index - 1)), abs(cut - marker_of(self.video, index + 1)))


def windows(begin_s=10.0, finish_s=20.0 + trim_stages.TRAIL, stage="first", first_frame=300, last_frame=603):
    return [[begin_s, finish_s, stage, first_frame, last_frame]]


class CutKeepsEveryStageTest(unittest.TestCase):
    def two(self):
        return [[10.0, 20.0 + trim_stages.TRAIL, "first", 300, 603], [30.0, 40.0 + trim_stages.TRAIL, "last", 900, 1203]]

    def failures(self, source_seconds, cut_seconds):
        return trim_stages.cut_failures(self.two(), source_seconds, cut_seconds)

    def expected_cut(self):
        return sum(clip[1] - clip[0] for clip in trim_stages.merge(self.two()))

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
        raw = [[10.0, 20.12, "a", 300, 603], [15.0, 30.12, "b", 450, 903]]

        self.assertEqual(len(trim_stages.merge(raw)), 1)
        failures = trim_stages.cut_failures(raw, 30.0, 25.0)
        self.assertTrue(any(f.startswith("R2 FAIL stage b:") for f in failures), failures)

    def test_a_start_with_no_end_is_refused(self):
        with self.assertRaises(SystemExit):
            trim_stages.stage_spans("STAGE_START 1010000 a\n")


class CaptionPushesTest(unittest.TestCase):
    def pushes(self, *captions):
        events = [{"event": "tick", "time_millis": 1000 + 50 * i, **({"caption": c} if c is not None else {})}
                  for i, c in enumerate(captions)]
        return trim_stages.caption_pushes(events)

    def test_a_push_is_a_tick_whose_caption_differs_from_the_tick_before(self):
        self.assertEqual(self.pushes("a", "a", "b", "b"), [[1000.0, "a"], [1100.0, "b"]])

    def test_a_caption_that_goes_away_and_comes_back_is_pushed_again(self):
        self.assertEqual(self.pushes("a", None, "a"), [[1000.0, "a"], [1100.0, "a"]])


class FirstCaptionFrameTest(unittest.TestCase):
    """The cut keeps a stage from the first frame whose caption box shows its caption, whatever the render delay."""

    def check(self, fps, lag):
        shown = frame_at_or_after(PUSH_S, fps) + lag
        fixture = Fixture(self, fps=fps, caption_frame=shown)
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)
        self.assertTrue(fixture.first_frame_box_is_white(), f"the cut opens before the caption shows ({printed})")
        self.assertTrue(fixture.first_frame_is(shown), "the cut opens on a later frame than the first to show the caption")

    def test_a_caption_one_frame_late_at_30_fps(self):
        self.check(30, 1)

    def test_a_caption_three_frames_late_at_30_fps(self):
        self.check(30, 3)

    def test_a_caption_seven_frames_late_at_30_fps(self):
        self.check(30, 7)

    def test_a_caption_one_frame_late_at_60_fps(self):
        self.check(60, 1)

    def test_a_caption_three_frames_late_at_60_fps(self):
        self.check(60, 3)

    def test_a_caption_seven_frames_late_at_60_fps(self):
        self.check(60, 7)

    def test_a_stage_whose_caption_did_not_change_is_kept_from_its_start_marker_and_loses_no_frame(self):
        fixture = Fixture(self, pushes_at_s=())
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)
        self.assertTrue(fixture.first_frame_is(frame_at_or_after(STAGE_START_S, 30)))

    def test_a_caption_the_event_log_pushes_but_the_picture_never_shows_fails_r5_naming_the_stage(self):
        fixture = Fixture(self)
        status, printed = fixture.trim()

        self.assertEqual(status, trim_stages.RULE_FAILURE_STATUS, printed)
        self.assertIn("R5 FAIL stage a:", printed)


class CutIsCheckedAgainstTheSourceTest(unittest.TestCase):
    def test_a_cut_that_keeps_a_frame_from_before_the_caption_fails_r5_naming_the_stage_and_frames(self):
        fixture = Fixture(self, caption_frame=frame_at_or_after(PUSH_S, 30) + 3)
        original = trim_stages.cut_clip
        early = 3 / 30

        def starts_early(video, begin, finish, part):
            original(video, begin - early, finish, part)

        with mock.patch.object(trim_stages, "cut_clip", starts_early):
            status, printed = fixture.trim()

        self.assertEqual(status, trim_stages.RULE_FAILURE_STATUS, printed)
        self.assertRegex(printed, r"R5 FAIL stage a: frame \d+ of the cut,.*source frame \d+")


class EventLogFailsClosedTest(unittest.TestCase):
    def refused(self, fixture):
        with self.assertRaises(SystemExit) as raised:
            fixture.trim()
        self.assertFalse(fixture.cut.exists(), "a cut was written although R5 could not be judged")
        return str(raised.exception)

    def test_a_missing_event_log_refuses_the_trim_saying_r5_is_not_evaluated(self):
        fixture = Fixture(self)
        fixture.events.unlink()

        self.assertIn("R5 not evaluated", self.refused(fixture))

    def test_an_empty_event_log_refuses_the_trim(self):
        fixture = Fixture(self)
        fixture.events.write_text("")

        self.assertIn("R5 not evaluated", self.refused(fixture))

    def test_a_truncated_caption_line_refuses_the_trim_naming_the_line(self):
        fixture = Fixture(self, truncate_last=True)
        lines = len(fixture.events.read_text().splitlines())

        message = self.refused(fixture)

        self.assertIn("R5 not evaluated", message)
        self.assertIn(f"line {lines}", message)

    def test_an_event_log_that_stops_before_the_stage_refuses_the_trim_naming_the_stage(self):
        fixture = Fixture(self, until_s=2.9)

        message = self.refused(fixture)

        self.assertIn("R5 not evaluated", message)
        self.assertIn("stage a", message)

    def test_the_event_log_beside_the_metadata_is_used_when_the_metadata_names_another_path(self):
        fixture = Fixture(self, caption_frame=frame_at_or_after(PUSH_S, 30) + 1)
        meta = json.loads(fixture.meta.read_text())
        meta["events"] = str(fixture.dir / "elsewhere.jsonl")
        fixture.meta.write_text(json.dumps(meta))
        fixture.events.rename(fixture.dir / "film.events.jsonl")

        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)


class VideoStreamEndTest(unittest.TestCase):
    """A real recording whose audio runs past its video: the container is longer than the picture."""
    AUDIO_SECONDS = 12

    def trim(self, end_s):
        fixture = Fixture(self, audio_seconds=self.AUDIO_SECONDS, pushes_at_s=(), until_s=end_s + 0.5)
        fixture.log.write_text(f"STAGE_START {START_MS + 3000} a\nSTAGE_END {START_MS + round(end_s * 1000)} a\n")
        self.fixture = fixture
        return fixture.trim()

    def test_the_video_end_is_the_end_of_the_picture_not_of_the_audio(self):
        fixture = Fixture(self, audio_seconds=self.AUDIO_SECONDS)

        self.assertAlmostEqual(trim_stages.video_end_seconds(fixture.video), FILM_SECONDS, delta=0.05)
        container = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format=duration", "-of", "csv=p=0",
                                    str(fixture.video)], check=True, capture_output=True, text=True).stdout
        self.assertGreater(float(container), FILM_SECONDS + 3)

    def test_a_stage_that_ends_after_the_picture_but_inside_the_audio_fails_r2_naming_the_stage(self):
        status, printed = self.trim(10.0)

        self.assertEqual(status, trim_stages.RULE_FAILURE_STATUS, printed)
        self.assertIn("R2 FAIL stage a:", printed)

    def test_a_stage_that_ends_inside_the_picture_passes(self):
        status, printed = self.trim(7.0)

        self.assertEqual(status, 0, printed)


if __name__ == "__main__":
    unittest.main()
