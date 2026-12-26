from __future__ import annotations

import contextlib
import io
import json
import math
import shutil
import struct
import subprocess
import tempfile
import unittest
from pathlib import Path
from fractions import Fraction
from unittest import mock

import film_clock
import flipbook
import trim_stages
from device_under_test import frame_count, spoil_last_packet

CLOCK_PLACE = (30, 14)
START_MS = 1_000_000
WIDTH, HEIGHT = 640, 360
STAGE_START_S = 3.0
STAGE_END_S = 6.0
PUSH_S = 3.005
TICK_S = 0.05
FILM_SECONDS = 8
RECORD_MAGIC = b"MMCFCAP1"

# Each frame's bottom-right corner has a grey level that steps by MARKER_STEP with the frame number, so a frame of the
# source can be told from its neighbours after the encoder's noise. The rest of the picture is testsrc2, which changes
# in every frame, as a world with moving mobs and sky does.
MARKER_SIZE = 50
MARKER_STEP = 4
MARKER_SPAN = 216
MARKER_BASE = 16


AUDIO_SAMPLE_RATE = 48_000
AUDIO_TONE_HZ = 1000
AUDIO_TONE_AMPLITUDE = 0.8
AUDIO_TONE_DURATION_S = 0.3
AUDIO_ONSET_THRESHOLD = 0.1
AUDIO_SILENCE_THRESHOLD = 0.02
AUDIO_SCAN_WINDOW_SAMPLES = 48
FLOAT32_BYTES = 4
PUSH_OFFSET_S = 0.005
MAX_PTS_GAP_FRAMES = 1.5
MAX_AV_SHIFT_S = 0.010
MAX_AV_DURATION_DIFF_S = 0.05
AUDIO_TAIL_LEAD_S = 0.20
AUDIO_TAIL_OVERSHOOT_S = 0.20
AUDIO_TAIL_CHECK_WINDOW_S = 0.020
AUDIO_TAIL_EDGE_MARGIN_S = 0.002
AUDIO_POST_JOIN_DELAY_S = 0.015
AUDIO_POST_JOIN_WINDOW_S = 0.100
LATE_AUDIO_OFFSET_S = 1.2
LATE_AUDIO_DURATION_S = 6.0
PRE_MARGIN_FPS = 10
PRE_MARGIN_AUDIO_DURATION_S = 3.08
SHORT_AUDIO_DURATION_S = 2.9
DEFAULT_FPS = 30
DELAYED_CAPTION_LAG_FRAMES = 6
SOURCE_START_DELTA_MS = 1.0
LAYOUT_FIXTURE_DURATION_S = 0.1
UNKNOWN_LAYOUT_CHANNELS = 9


def marker_of(video, index):
    return subprocess.run(["ffmpeg", "-v", "error", "-i", str(video), "-vf",
                           f"select=eq(n\\,{index}),crop={MARKER_SIZE}:{MARKER_SIZE}:{WIDTH - MARKER_SIZE}:{HEIGHT - MARKER_SIZE},scale=1:1",
                           "-frames:v", "1", "-f", "rawvideo", "-pix_fmt", "gray", "-"],
                          check=True, capture_output=True).stdout[0]


def make_video(path, fps, audio_seconds=0, static=False, audio_source=None, audio_offset_s=0.0):
    """With `static`, every frame is the same grey picture, so only timestamps can tell the frames apart."""
    source = f"color=c=gray:s={WIDTH}x{HEIGHT}:r={fps}:d={FILM_SECONDS}" if static \
        else f"testsrc2=s={WIDTH}x{HEIGHT}:r={fps}:d={FILM_SECONDS}"
    command = ["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", source]
    audio_input = audio_source or (f"sine=d={audio_seconds}" if audio_seconds else None)
    if audio_input:
        if audio_offset_s:
            command += ["-itsoffset", f"{audio_offset_s:.6f}"]
        command += ["-f", "lavfi", "-i", audio_input]
    command += ["-vf", "null" if static else f"geq=lum='if(gte(X,{WIDTH - MARKER_SIZE})*gte(Y,{HEIGHT - MARKER_SIZE}),mod(N*{MARKER_STEP},{MARKER_SPAN})"
                       f"+{MARKER_BASE},lum(X,Y))':cb='cb(X,Y)':cr='cr(X,Y)'",
                "-c:v", "libx264", "-pix_fmt", "yuv420p", "-crf", "10"]
    if audio_input:
        command += ["-c:a", "aac"]
    subprocess.run(command + [str(path)], check=True)


def planned_frames_shifted(first_by, last_by):
    """A `trim_stages.selection` that keeps other source frames than the plan names."""
    original = trim_stages.selection
    return lambda clips: original([[*clip[:3], clip[3] + first_by, clip[4] + last_by, *clip[5:]] for clip in clips])


def frame_at_or_after(seconds, fps):
    return math.ceil(seconds * fps - 1e-6)


def ms(seconds):
    return START_MS + round(seconds * 1000)


def record_of(count, steps):
    """One id per frame: 0 until the first step, then the id of the latest step whose frame has been reached."""
    ids = [0] * count
    for first_frame, caption_id in sorted(steps):
        for index in range(first_frame, count):
            ids[index] = caption_id
    return ids


def record_bytes(ids, magic=RECORD_MAGIC, count=None):
    return magic + struct.pack("<I", len(ids) if count is None else count) + struct.pack(f"<{len(ids)}I", *ids)


class Fixture:
    """A video, its caption record, event log, metadata and run log.

    `stages` is [(id, start s, end s, live)], `captions` [(caption id, pushed at s, stage id or None)] and `shown`
    [(first frame, caption id)], the frames the recorder drew each caption into.
    """

    def __init__(self, test, fps=30, stages=None, captions=None, shown=None, tick_from_s=2.5, tick_until_s=7.0,
                 audio_seconds=0, key_record=True, static=False, audio_source=None, audio_offset_s=0.0):
        self.dir = Path(tempfile.mkdtemp())
        test.addCleanup(shutil.rmtree, self.dir)
        self.fps = fps
        self.video = self.dir / "film.mp4"
        make_video(self.video, fps, audio_seconds, static, audio_source, audio_offset_s)
        self.count = frame_count(self.video)
        self.stages = stages if stages is not None else [("a", STAGE_START_S, STAGE_END_S, False)]
        self.captions = captions if captions is not None else [(1, PUSH_S, "a")]
        self.events = self.dir / "film.events.jsonl"
        self.write_events(tick_from_s, tick_until_s)
        self.record = self.dir / "film.captions.bin"
        self.write_record(record_of(self.count, shown if shown is not None else [(frame_at_or_after(PUSH_S, fps), 1)]))
        self.meta = self.dir / "film.json"
        meta = {"events": str(self.events), "gpu": {"active": True}, "videoEncoder": "h264_nvenc", "fps": "60", "boundaries": {"selectedStartEpochSeconds": START_MS / 1000}}
        if key_record:
            meta["frameCaptions"] = str(self.record)
        self.meta.write_text(json.dumps(meta))
        self.log = self.dir / "film.log"
        self.log.write_text("".join(f"STAGE_START {ms(start)} {stage}\nSTAGE_END {ms(end)} {stage}\n"
                                    for stage, start, end, _ in self.stages))
        self.cut = self.dir / "cut.mp4"

    def write_events(self, tick_from_s, tick_until_s):
        lines = [{"tick": 0, "client_tick": 0, "time_millis": START_MS, "event": "manifest",
                  "streams": ["ticks", "caption"]},
                 {"event": "advancements", "time_millis": START_MS, "text": ""},
                 {"event": "stopwatch", "time_millis": START_MS, "left": CLOCK_PLACE[0], "top": CLOCK_PLACE[1]}]
        t = tick_from_s
        while t <= tick_until_s:
            tick = {"event": "tick", "time_millis": ms(t), "moved": 0.1, "down": [], "x": 0.0, "y": 0.0, "z": 0.0,
                    "yaw": 0.0, "pitch": 0.0}
            on_screen = [caption for caption in sorted(self.captions, key=lambda c: c[1]) if caption[1] <= t]
            if on_screen:
                tick["caption"] = on_screen[-1][3] if len(on_screen[-1]) > 3 else f"caption {on_screen[-1][0]}"
            lines.append(tick)
            t += TICK_S
        for stage, start, end, live in self.stages:
            started = {"event": "stage_start", "time_millis": ms(start), "stage_id": stage}
            if live:
                started["live_caption"] = True
            lines += [started, {"event": "stage_end", "time_millis": ms(end), "stage_id": stage}]
        for caption_id, at_s, stage, *text in self.captions:
            line = {"event": "caption", "time_millis": ms(at_s), "caption_id": caption_id,
                    "text": text[0] if text else f"caption {caption_id}"}
            if stage is not None:
                line["stage_id"] = stage
            lines.append(line)
        lines += [{"event": "view", "client_tick": 0, "time_millis": ms(frame / 30), "yaw": 0.0, "pitch": 0.0}
                  for frame in range(FILM_SECONDS * 30)]
        lines += [{"event": "server", "time_millis": ms(frame / 30), "tps": 20.0, "tick_rate": 20.0}
                  for frame in range(FILM_SECONDS * 30)]
        lines.sort(key=lambda line: line["time_millis"])
        self.events.write_text("".join(json.dumps(line) + "\n" for line in lines))

    def write_record(self, ids, **bad):
        self.record.write_bytes(record_bytes(ids, **bad))

    def trim(self, *options):
        with contextlib.redirect_stdout(io.StringIO()) as printed:
            status = trim_stages.main(["trim_stages.py", str(self.log), str(self.video), str(self.cut),
                                       str(self.meta), *options])
        return status, printed.getvalue()

    def cut_frame_is(self, cut_index, index):
        """Whether frame `cut_index` of the cut is source frame `index`, by the frame-number marker in its corner."""
        cut = marker_of(self.cut, cut_index)
        return abs(cut - marker_of(self.video, index)) < min(
            abs(cut - marker_of(self.video, other)) for other in (index - 1, index + 1) if other >= 0)

    def first_frame_is(self, index):
        return self.cut_frame_is(0, index)

    def held_frames(self):
        """The frame count of each clip of the cut, from `stages.json`."""
        stages = json.loads(self.cut.with_suffix(".stages.json").read_text())
        return [stage["endFrameExclusive"] - stage["startFrame"] for stage in stages]


def windows(begin_s=10.0, finish_s=20.0 + trim_stages.TRAIL, stage="first", first_frame=300, last_frame=603):
    return [[begin_s, finish_s, stage, first_frame, last_frame]]


class StopwatchTest(unittest.TestCase):
    def test_the_time_is_minutes_seconds_and_hundredths(self):
        self.assertEqual("01:23.45", film_clock.clock_text(Fraction(5007, 60)))
        self.assertEqual("00:00.01", film_clock.clock_text(Fraction(1, 60)))

    def test_whole_seconds_are_exact_at_the_rate_read_from_a_recording(self):
        for fps in (30, 60):
            fixture = Fixture(self, fps=fps, static=True)
            _, rate = film_clock.video_height_and_rate(fixture.video)
            for second in range(600):
                self.assertEqual(f"{second // 60:02d}:{second % 60:02d}.00", film_clock.clock_text(second * fps / rate))

    def test_the_cut_shows_its_own_time_after_a_cut(self):
        fixture = Fixture(self, stages=[("a", 1.0, 2.5, False), ("b", 3.5, 5.0, False)],
                          captions=[(1, 1.005, "a"), (2, 3.505, "b")], shown=[(31, 1), (106, 2)],
                          tick_from_s=0.5, static=True)
        status, printed = fixture.trim()
        self.assertEqual(0, status, printed)
        self.assertEqual(film_clock.video_height_and_rate(fixture.video), film_clock.video_height_and_rate(fixture.cut))
        left, top = CLOCK_PLACE
        for frame in (0, fixture.held_frames()[0] + 5):
            width, height, picture = film_clock.clock_picture(film_clock.clock_text(Fraction(frame, 30)), 1)
            shown = subprocess.run(
                ["ffmpeg", "-v", "error", "-i", str(fixture.cut), "-vf",
                 f"select=eq(n\\,{frame}),crop={width}:{height}:{left}:{top}", "-frames:v", "1",
                 "-f", "rawvideo", "-pix_fmt", "gray", "-"], check=True, capture_output=True).stdout
            for pixel in range(width * height):
                if picture[pixel * 4:pixel * 4 + 4] == film_clock.CLOCK_COLOUR:
                    self.assertGreater(shown[pixel], 180, f"frame {frame} misses a lit pixel of its time")
                elif picture[pixel * 4:pixel * 4 + 4] == film_clock.CLOCK_BACKDROP:
                    self.assertLess(shown[pixel], 150, f"frame {frame} lights a pixel outside its time")


    def test_its_place_comes_from_the_log_and_stays(self):
        def place(millis, left):
            return {"event": "stopwatch", "time_millis": millis, "left": left, "top": 15}
        self.assertEqual((396, 15), film_clock.clock_place([place(0, 300), place(500, 396)], 1000))
        self.assertEqual((396, 15), film_clock.clock_place([place(1016, 396)], 1000))
        with self.assertRaisesRegex(SystemExit, "Record the take again"):
            film_clock.clock_place([{"event": "tick", "time_millis": 0}], 1000)
        with self.assertRaisesRegex(SystemExit, r"move 0\.50 s after"):
            film_clock.clock_place([place(500, 300), place(1500, 396)], 1000)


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


class CaptionRecordStartTest(unittest.TestCase):
    """A stage that pushes a caption is cut from the first frame whose record entry is that caption's id."""

    def test_a_caption_that_reaches_the_picture_one_to_seven_frames_late_at_30_and_60_fps_opens_the_cut_on_its_frame(self):
        for fps in (30, 60):
            for lag in (1, 3, 7):
                with self.subTest(fps=fps, lag=lag):
                    shown = frame_at_or_after(PUSH_S, fps) + lag
                    fixture = Fixture(self, fps=fps, shown=[(shown, 1)])
                    status, printed = fixture.trim()

                    self.assertEqual(status, 0, printed)
                    self.assertTrue(fixture.first_frame_is(shown), f"the cut does not open on frame {shown} ({printed})")

    def test_a_caption_never_drawn_fails_r5_naming_the_stage_and_caption(self):
        fixture = Fixture(self, shown=[])
        status, printed = fixture.trim()

        self.assertEqual(status, trim_stages.RULE_FAILURE_STATUS, printed)
        self.assertRegex(printed, r"R5 FAIL stage a: .*caption 1")

    def test_a_stage_whose_caption_came_from_the_stage_before_is_kept_from_its_start_marker(self):
        fixture = Fixture(self, captions=[(1, 1.0, None)], shown=[(frame_at_or_after(1.0, 30) + 2, 1)])
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)
        self.assertTrue(fixture.first_frame_is(frame_at_or_after(STAGE_START_S, 30)))

    def test_a_stage_that_pushes_the_text_already_on_screen_starts_at_its_marker_although_the_new_id_shows_3_frames_later(self):
        marker = frame_at_or_after(STAGE_START_S, 30)
        fixture = Fixture(self, captions=[(1, 1.0, None, "Same text"), (2, PUSH_S, "a", "Same text")],
                          shown=[(frame_at_or_after(1.0, 30) + 1, 1), (marker + 3, 2)])
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)
        self.assertTrue(fixture.first_frame_is(marker), f"the cut loses the frames that already show the text ({printed})")

    def test_a_live_caption_inherited_from_before_the_stage_starts_at_the_marker_not_at_the_counters_next_update(self):
        fixture = Fixture(self, stages=[("b", 4.0, 6.0, True)],
                          captions=[(3, 3.5, None), (4, 4.9, None)],
                          shown=[(frame_at_or_after(3.5, 30) + 1, 3), (frame_at_or_after(4.9, 30) + 1, 4)])
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)
        self.assertTrue(fixture.first_frame_is(frame_at_or_after(4.0, 30)))

    def test_an_inherited_caption_that_is_no_longer_in_the_picture_at_the_marker_fails_r5(self):
        shown = frame_at_or_after(1.0, 30)
        fixture = Fixture(self, captions=[(1, 1.0, None)], shown=[(shown, 1)])
        fixture.write_record(record_of(fixture.count, [(shown, 1)])[:shown + 5] + [0] * (fixture.count - shown - 5))
        status, printed = fixture.trim()

        self.assertEqual(status, trim_stages.RULE_FAILURE_STATUS, printed)
        self.assertRegex(printed, r"R5 FAIL stage a: caption 1 is in force at the start marker")

    def test_stages_json_records_source_start_millis_of_a_delayed_opening_caption_frame(self):
        shown = frame_at_or_after(PUSH_S, DEFAULT_FPS) + DELAYED_CAPTION_LAG_FRAMES
        fixture = Fixture(self, fps=DEFAULT_FPS, shown=[(shown, 1)])
        source_times = trim_stages.frame_times(fixture.video)
        expected_ms = START_MS + source_times[shown] * trim_stages.MILLIS_PER_SECOND

        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)
        stages = json.loads(fixture.cut.with_suffix(".stages.json").read_text())
        self.assertEqual(len(stages), 1)
        self.assertIn("sourceStartMillis", stages[0])
        self.assertNotIsInstance(stages[0]["sourceStartMillis"], bool)
        self.assertIsInstance(stages[0]["sourceStartMillis"], (int, float))
        self.assertAlmostEqual(stages[0]["sourceStartMillis"], expected_ms, delta=SOURCE_START_DELTA_MS)
        self.assertGreater(stages[0]["sourceStartMillis"], ms(STAGE_START_S))


class ClipEndTest(unittest.TestCase):
    """The last frame of a clip shows a caption pushed no later than the end marker of the stage that ends the clip."""

    def test_stages_whose_windows_overlap_are_one_clip_and_only_the_stage_that_ends_it_decides(self):
        fixture = Fixture(self, stages=[("a", 3.0, 6.0, False), ("b", 6.05, 7.0, False)],
                          captions=[(1, PUSH_S, "a"), (2, 6.05, "b")],
                          shown=[(frame_at_or_after(PUSH_S, 30), 1), (frame_at_or_after(6.05, 30), 2)])
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)
        self.assertEqual(len(fixture.held_frames()), 1, "the overlapping windows were cut as two clips")

    def test_a_separate_clip_that_ends_on_a_later_stages_caption_fails_r5_naming_stage_and_caption(self):
        fixture = Fixture(self, stages=[("a", 3.0, 6.0, False)],
                          captions=[(1, PUSH_S, "a"), (2, 6.05, "c")],
                          shown=[(frame_at_or_after(PUSH_S, 30), 1), (frame_at_or_after(6.05, 30), 2)])
        status, printed = fixture.trim()

        self.assertEqual(status, trim_stages.RULE_FAILURE_STATUS, printed)
        self.assertIn("R5 FAIL stage a: the clip ends on caption 2, pushed after the stage's end marker", printed)

    def test_a_live_stage_may_end_on_its_counters_update_pushed_inside_the_trail(self):
        fixture = Fixture(self, stages=[("a", 3.0, 6.0, True)],
                          captions=[(1, PUSH_S, "a"), (2, 6.05, None)],
                          shown=[(frame_at_or_after(PUSH_S, 30), 1), (frame_at_or_after(6.05, 30), 2)])
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)

    def test_a_stage_that_is_not_live_may_not_end_on_an_update_pushed_inside_the_trail(self):
        fixture = Fixture(self, stages=[("a", 3.0, 6.0, False)],
                          captions=[(1, PUSH_S, "a"), (2, 6.05, None)],
                          shown=[(frame_at_or_after(PUSH_S, 30), 1), (frame_at_or_after(6.05, 30), 2)])
        status, printed = fixture.trim()

        self.assertEqual(status, trim_stages.RULE_FAILURE_STATUS, printed)
        self.assertIn("R5 FAIL stage a: the clip ends on caption 2", printed)


class CutIsCheckedAgainstTheRecordTest(unittest.TestCase):
    def test_a_cut_that_opens_one_frame_early_fails_r5_naming_the_stage_and_frame_counts(self):
        fixture = Fixture(self, shown=[(frame_at_or_after(PUSH_S, 30) + 3, 1)])
        with mock.patch.object(trim_stages, "selection", planned_frames_shifted(-1, 0)):
            status, printed = fixture.trim()

        self.assertEqual(status, trim_stages.RULE_FAILURE_STATUS, printed)
        self.assertRegex(printed, r"R5 FAIL stage a: the cut holds \d+ frames, the source frames \d+-\d+ are \d+")

    def test_a_cut_shifted_one_source_frame_earlier_at_both_ends_fails_r5_although_it_holds_the_same_number_of_frames(self):
        fixture = Fixture(self, shown=[(frame_at_or_after(PUSH_S, 30) + 3, 1)])
        with mock.patch.object(trim_stages, "selection", planned_frames_shifted(-1, -1)):
            status, printed = fixture.trim()

        self.assertEqual(status, trim_stages.RULE_FAILURE_STATUS, printed)
        self.assertNotIn("the cut holds", printed, "the frame count alone caught the shift")
        self.assertRegex(printed, r"R5 FAIL stage a: the clip starts on source frame \d+ \(.*\), the plan starts on frame \d+")
        self.assertRegex(printed, r"R5 FAIL stage a: the clip ends on source frame \d+ \(.*\), the plan ends on frame \d+")

    def test_a_cut_shifted_one_frame_earlier_at_both_ends_fails_r5_even_when_every_frame_looks_the_same(self):
        fixture = Fixture(self, static=True, shown=[(frame_at_or_after(PUSH_S, 30) + 3, 1)])
        with mock.patch.object(trim_stages, "selection", planned_frames_shifted(-1, -1)):
            status, printed = fixture.trim()

        self.assertEqual(status, trim_stages.RULE_FAILURE_STATUS, printed)
        self.assertNotIn("the cut holds", printed, "the frame count alone caught the shift")
        self.assertRegex(printed, r"R5 FAIL stage a: the clip starts on source frame \d+ \(.*\), the plan starts on frame \d+")
        self.assertRegex(printed, r"R5 FAIL stage a: the clip ends on source frame \d+ \(.*\), the plan ends on frame \d+")

    def test_a_cut_of_a_static_picture_on_the_planned_frames_passes(self):
        fixture = Fixture(self, static=True, shown=[(frame_at_or_after(PUSH_S, 30) + 3, 1)])
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)

    def test_a_clip_that_begins_on_the_first_frame_of_the_video_keeps_its_last_frame(self):
        fixture = Fixture(self, stages=[("a", 0.0, 2.0, False)], captions=[(1, 0.0, "a")], shown=[(0, 1)],
                          tick_from_s=0.0)
        status, printed = fixture.trim()
        last = frame_at_or_after(2.0 + trim_stages.TRAIL, 30) - 1

        self.assertEqual(status, 0, printed)
        self.assertEqual(fixture.held_frames(), [last + 1], printed)
        self.assertTrue(fixture.first_frame_is(0))
        self.assertTrue(fixture.cut_frame_is(last, last), "the cut's last frame is not the planned source frame")

    def test_a_cut_that_holds_exactly_the_source_frames_of_its_window_passes(self):
        fixture = Fixture(self, shown=[(frame_at_or_after(PUSH_S, 30) + 3, 1)])
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)


class FlipbookFromTheSameDecodeTest(unittest.TestCase):
    @staticmethod
    def number_ticks(fixture):
        """The flipbook names ticks by number."""
        lines = [json.loads(line) for line in fixture.events.read_text().splitlines()]
        for number, line in enumerate(lines):
            if line["event"] == "tick":
                line |= {"tick": number, "client_tick": number}
        fixture.events.write_text("".join(json.dumps(line) + "\n" for line in lines))

    def test_the_trim_writes_the_files_flipbook_writes_on_its_own_and_cuts_the_same_film(self):
        fixture = Fixture(self, stages=[("a", 1.0, 2.5, False), ("b", 3.5, 5.0, False)],
                          captions=[(1, 1.005, "a"), (2, 3.505, "b")], shown=[(31, 1), (106, 2)], tick_from_s=0.5)
        self.number_ticks(fixture)
        together, alone = fixture.dir / "together", fixture.dir / "alone"
        status, printed = fixture.trim("--flipbook", str(together))
        self.assertEqual(0, status, printed)
        with contextlib.redirect_stdout(io.StringIO()):
            self.assertEqual(0, flipbook.main([str(fixture.video), str(fixture.events), str(fixture.meta), "--no-sheets",
                                               "--out", str(alone)]))
        names = sorted(str(path.relative_to(alone)) for path in alone.rglob("*") if path.is_file())
        self.assertIn(flipbook.FRAMES_FILE, names)
        for name in names:
            self.assertEqual((alone / name).read_bytes(), (together / name).read_bytes(), name)
        self.assertEqual([48, 48], fixture.held_frames())

    def test_a_still_film_fails_r3_in_the_trim(self):
        fixture = Fixture(self, static=True)
        self.number_ticks(fixture)
        status, printed = fixture.trim("--flipbook", str(fixture.dir / "checks"))
        self.assertEqual(trim_stages.RULE_FAILURE_STATUS, status)
        self.assertRegex(printed, r"R3 FAIL stage a: frames \d+-\d+ identical")


class FailsClosedTest(unittest.TestCase):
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

    def test_an_event_log_with_no_tick_refuses_the_trim(self):
        fixture = Fixture(self, tick_from_s=9.0, tick_until_s=8.0)

        self.assertIn("R5 not evaluated", self.refused(fixture))

    def test_a_packet_without_a_picture_outside_every_stage_refuses_the_trim(self):
        fixture = Fixture(self)
        spoil_last_packet(fixture.video)
        self.assertEqual(fixture.count - 1, frame_count(fixture.video))

        self.assertIn(f"has {fixture.count - 1} frames but ffprobe lists {fixture.count} packets", self.refused(fixture))

    def test_an_event_log_with_no_manifest_line_refuses_the_trim(self):
        fixture = Fixture(self)
        lines = fixture.events.read_text().splitlines()
        fixture.events.write_text("".join(line + "\n" for line in lines if '"manifest"' not in line))

        self.assertIn("manifest", self.refused(fixture))

    def test_a_truncated_line_refuses_the_trim_naming_the_line(self):
        fixture = Fixture(self)
        fixture.events.write_text(fixture.events.read_text()[:-30])
        lines = len(fixture.events.read_text().splitlines())

        message = self.refused(fixture)

        self.assertIn("R5 not evaluated", message)
        self.assertIn(f"line {lines}", message)

    def test_an_event_log_that_stops_before_the_stages_end_marker_refuses_the_trim_naming_the_stage(self):
        fixture = Fixture(self, tick_until_s=5.0)

        message = self.refused(fixture)

        self.assertIn("R5 not evaluated", message)
        self.assertIn("stage a", message)

    def test_an_event_log_that_starts_after_the_stages_start_marker_refuses_the_trim_naming_the_stage(self):
        fixture = Fixture(self, tick_from_s=3.5)

        message = self.refused(fixture)

        self.assertIn("R5 not evaluated", message)
        self.assertIn("stage a", message)

    def test_a_caption_id_in_the_record_that_the_event_log_never_pushed_refuses_the_trim_naming_the_id(self):
        fixture = Fixture(self)
        ids = record_of(fixture.count, [(frame_at_or_after(PUSH_S, 30), 1), (200, 7)])
        fixture.write_record(ids)

        message = self.refused(fixture)

        self.assertIn("R5 not evaluated", message)
        self.assertIn("caption 7", message)

    def test_a_missing_record_refuses_the_trim(self):
        fixture = Fixture(self)
        fixture.record.unlink()

        self.assertIn("R5 not evaluated", self.refused(fixture))

    def test_a_record_with_the_wrong_magic_refuses_the_trim(self):
        fixture = Fixture(self)
        fixture.write_record([0] * fixture.count, magic=b"MMCFCAP2")

        self.assertIn("R5 not evaluated", self.refused(fixture))

    def test_a_record_whose_size_does_not_match_its_count_refuses_the_trim(self):
        fixture = Fixture(self)
        fixture.write_record([0] * fixture.count, count=fixture.count + 1)

        self.assertIn("R5 not evaluated", self.refused(fixture))

    def test_a_record_with_another_frame_count_than_the_video_refuses_the_trim(self):
        fixture = Fixture(self)
        fixture.write_record([0] * (fixture.count - 1))

        self.assertIn("R5 not evaluated", self.refused(fixture))

    def test_a_take_without_a_card_or_below_60_fps_is_refused_before_the_cut(self):
        for change in ({"gpu": {"active": False}}, {"videoEncoder": "libx264"}, {"fps": "30"}):
            fixture = Fixture(self)
            fixture.meta.write_text(json.dumps(json.loads(fixture.meta.read_text()) | change))
            with self.assertRaisesRegex(SystemExit, "R23 FAIL"):
                fixture.trim()
            self.assertFalse(fixture.cut.exists())

    def test_the_record_beside_the_metadata_is_used_when_the_metadata_names_none(self):
        fixture = Fixture(self, key_record=False, shown=[(frame_at_or_after(PUSH_S, 30) + 1, 1)])

        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)

    def test_the_event_log_beside_the_metadata_is_used_when_the_metadata_names_another_path(self):
        fixture = Fixture(self, shown=[(frame_at_or_after(PUSH_S, 30) + 1, 1)])
        meta = json.loads(fixture.meta.read_text())
        meta["events"] = str(fixture.dir / "elsewhere.jsonl")
        fixture.meta.write_text(json.dumps(meta))

        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)


class VideoStreamEndTest(unittest.TestCase):
    """A real recording whose audio runs past its video: the container is longer than the picture."""
    AUDIO_SECONDS = 12

    def trim(self, end_s):
        fixture = Fixture(self, audio_seconds=self.AUDIO_SECONDS, stages=[("a", 3.0, end_s, False)], captions=[],
                          shown=[], tick_until_s=end_s + 0.5)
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


def decoded_frame_times(video, stream):
    output = subprocess.run([
        "ffprobe", "-v", "error", "-select_streams", stream,
        "-show_frames", "-show_entries", "frame=best_effort_timestamp_time",
        "-of", "csv=p=0", str(video),
    ], check=True, capture_output=True, text=True).stdout
    return [float(line.strip().split(",")[0]) for line in output.splitlines() if line.strip()]


def decoded_audio_samples(video):
    raw = subprocess.run([
        "ffmpeg", "-v", "error", "-i", str(video),
        "-vn", "-ac", "1", "-ar", str(AUDIO_SAMPLE_RATE), "-f", "f32le", "-",
    ], check=True, capture_output=True).stdout
    samples = struct.unpack(f"<{len(raw) // FLOAT32_BYTES}f", raw)
    return decoded_frame_times(video, "a:0")[0], samples


def audio_end_seconds(video):
    output = subprocess.run([
        "ffprobe", "-v", "error", "-select_streams", "a:0",
        "-show_frames", "-show_entries", "frame=best_effort_timestamp_time,duration_time",
        "-of", "csv=p=0", str(video),
    ], check=True, capture_output=True, text=True).stdout
    end = 0.0
    for line in output.splitlines():
        fields = [field.strip() for field in line.strip().split(",")]
        if len(fields) >= 2 and fields[0] not in ("", "N/A") and fields[1] not in ("", "N/A"):
            end = max(end, float(fields[0]) + float(fields[1]))
    return end


def audio_window_peak(audio_start, samples, start_s, end_s):
    first = max(0, int(round((start_s - audio_start) * AUDIO_SAMPLE_RATE)))
    last = min(len(samples), int(round((end_s - audio_start) * AUDIO_SAMPLE_RATE)))
    return max((abs(sample) for sample in samples[first:last]), default=0.0)


def tone_burst_onsets(video):
    audio_start, samples = decoded_audio_samples(video)
    onsets = []
    in_tone = False
    for index in range(0, len(samples), AUDIO_SCAN_WINDOW_SAMPLES):
        peak = max(abs(sample) for sample in samples[index:index + AUDIO_SCAN_WINDOW_SAMPLES])
        if peak > AUDIO_ONSET_THRESHOLD and not in_tone:
            end = min(len(samples), index + AUDIO_SCAN_WINDOW_SAMPLES)
            onset_sample = next(i for i in range(index, end) if abs(samples[i]) > AUDIO_ONSET_THRESHOLD)
            onsets.append(audio_start + onset_sample / AUDIO_SAMPLE_RATE)
            in_tone = True
        elif peak < AUDIO_SILENCE_THRESHOLD and in_tone:
            in_tone = False
    return onsets


def tone_burst_source(intervals, duration_s=FILM_SECONDS):
    gate = "+".join(f"between(t,{start:.3f},{end:.3f})" for start, end in intervals)
    return (
        f"aevalsrc='if({gate},{AUDIO_TONE_AMPLITUDE}*sin(2*PI*{AUDIO_TONE_HZ}*t),0)'"
        f":s={AUDIO_SAMPLE_RATE}:d={duration_s}"
    )


class AudioStreamInfoTest(unittest.TestCase):
    def test_unknown_encoded_layout_is_rejected(self):
        with tempfile.TemporaryDirectory() as tmp:
            path = Path(tmp) / "unknown.wav"
            subprocess.run([
                "ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i",
                f"anullsrc=r={AUDIO_SAMPLE_RATE}:cl={UNKNOWN_LAYOUT_CHANNELS}C",
                "-t", str(LAYOUT_FIXTURE_DURATION_S), "-c:a", "pcm_s16le", str(path),
            ], check=True)
            with self.assertRaisesRegex(SystemExit, "channel layout"):
                trim_stages.audio_stream_info(path)

    def test_encoded_layouts_and_no_audio_remain_supported(self):
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for layout in ("mono", "stereo"):
                with self.subTest(layout=layout):
                    path = root / f"{layout}.m4a"
                    subprocess.run([
                        "ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i",
                        f"anullsrc=r={AUDIO_SAMPLE_RATE}:cl={layout}",
                        "-t", str(LAYOUT_FIXTURE_DURATION_S), "-c:a", "aac", str(path),
                    ], check=True)
                    self.assertEqual(trim_stages.audio_stream_info(path), (str(AUDIO_SAMPLE_RATE), layout))
            video = root / "silent.mp4"
            subprocess.run([
                "ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i",
                f"color=s=16x16:d={LAYOUT_FIXTURE_DURATION_S}", "-an", "-c:v", "libx264", str(video),
            ], check=True)
            self.assertIsNone(trim_stages.audio_stream_info(video))

    def test_absent_layout_is_rejected(self):
        probe = subprocess.CompletedProcess([], 0, stdout=f"{AUDIO_SAMPLE_RATE}\n", stderr="")
        with mock.patch.object(trim_stages.subprocess, "run", return_value=probe):
            with self.assertRaisesRegex(SystemExit, "channel layout"):
                trim_stages.audio_stream_info(Path("absent-layout.wav"))


class ClipJoinTimingTest(unittest.TestCase):
    """Joining separate clips leaves no video PTS gap and keeps audio aligned with video across every join."""
    FPS = 30
    STAGES = [("a", 1.0, 2.5, False), ("b", 3.5, 5.0, False), ("c", 6.0, 7.2, False)]
    TONE_ONSETS_S = (1.5, 4.0, 6.5)

    def make_stage_fixture(self, stages=None, audio_source=None, audio_offset_s=0.0, fps=None):
        fps = self.FPS if fps is None else fps
        stages = self.STAGES if stages is None else stages
        captions = [
            (index, start + PUSH_OFFSET_S, stage) for index, (stage, start, _, _) in enumerate(stages, start=1)
        ]
        shown = [(frame_at_or_after(at_s, fps), caption_id) for caption_id, at_s, _ in captions]
        fixture = Fixture(self, fps=fps, stages=stages, captions=captions, shown=shown,
                          tick_from_s=0.5, tick_until_s=7.5, audio_source=audio_source,
                          audio_offset_s=audio_offset_s)
        return fixture, shown

    def assert_pts_steps_within_limit(self, video_pts, fps=None):
        fps = self.FPS if fps is None else fps
        steps = [later - earlier for earlier, later in zip(video_pts, video_pts[1:])]
        max_step = max(steps)
        limit_s = MAX_PTS_GAP_FRAMES / fps
        self.assertLessEqual(
            max_step, limit_s,
            f"largest video PTS step is {max_step * trim_stages.MILLIS_PER_SECOND:.3f} ms "
            f"(limit {limit_s * trim_stages.MILLIS_PER_SECOND:.3f} ms)",
        )

    def assert_audio_onsets_match_video(self, fixture, shown, stages, video_pts, expected_onsets_s):
        onsets = tone_burst_onsets(fixture.cut)
        self.assertEqual(len(onsets), len(expected_onsets_s),
                         f"expected {len(expected_onsets_s)} tone bursts, got {onsets}")
        for (first_src_frame, _), stage_span, source_onset_s, cut_onset_s in zip(
            shown, stages, expected_onsets_s, onsets
        ):
            source_frame = round(source_onset_s * fixture.fps)
            cut_frame = stage_span["startFrame"] + (source_frame - first_src_frame)
            self.assertTrue(fixture.cut_frame_is(cut_frame, source_frame),
                            f"stage {stage_span['stage']} frame {cut_frame} is not source frame {source_frame}")
            shift_s = abs(cut_onset_s - video_pts[cut_frame])
            with self.subTest(stage=stage_span["stage"]):
                self.assertLessEqual(
                    shift_s, MAX_AV_SHIFT_S,
                    f"stage {stage_span['stage']} A/V shift is {shift_s * trim_stages.MILLIS_PER_SECOND:.3f} ms "
                    f"(audio {cut_onset_s:.6f} s vs video {video_pts[cut_frame]:.6f} s)",
                )

    def test_joined_clips_have_no_pts_gap_and_keep_audio_aligned_at_every_join(self):
        audio_source = tone_burst_source(
            [(onset, onset + AUDIO_TONE_DURATION_S) for onset in self.TONE_ONSETS_S]
        )
        fixture, shown = self.make_stage_fixture(audio_source=audio_source)
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)
        video_pts = decoded_frame_times(fixture.cut, "v:0")
        with self.subTest("video_pts_steps"):
            self.assert_pts_steps_within_limit(video_pts)
        stages = json.loads(fixture.cut.with_suffix(".stages.json").read_text())
        self.assert_audio_onsets_match_video(fixture, shown, stages, video_pts, self.TONE_ONSETS_S)

    def test_tone_tail_crossing_a_clips_last_kept_frame_survives_the_join(self):
        clip_a_finish_s = self.STAGES[0][2] + trim_stages.TRAIL
        audio_source = tone_burst_source(
            [(clip_a_finish_s - AUDIO_TAIL_LEAD_S, clip_a_finish_s + AUDIO_TAIL_OVERSHOOT_S)]
        )
        fixture, _ = self.make_stage_fixture(audio_source=audio_source)
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)
        video_pts = decoded_frame_times(fixture.cut, "v:0")
        self.assert_pts_steps_within_limit(video_pts)
        stages = json.loads(fixture.cut.with_suffix(".stages.json").read_text())
        join_time_s = video_pts[stages[0]["endFrameExclusive"]]
        audio_start, samples = decoded_audio_samples(fixture.cut)
        tail_peak = audio_window_peak(
            audio_start, samples,
            join_time_s - AUDIO_TAIL_CHECK_WINDOW_S,
            join_time_s - AUDIO_TAIL_EDGE_MARGIN_S,
        )
        self.assertGreater(
            tail_peak, AUDIO_ONSET_THRESHOLD,
            f"clip a final {AUDIO_TAIL_CHECK_WINDOW_S * trim_stages.MILLIS_PER_SECOND:.0f} ms before join "
            f"dropped to peak {tail_peak:.4f}",
        )
        post_join_peak = audio_window_peak(
            audio_start, samples,
            join_time_s + AUDIO_POST_JOIN_DELAY_S,
            join_time_s + AUDIO_POST_JOIN_DELAY_S + AUDIO_POST_JOIN_WINDOW_S,
        )
        self.assertLess(
            post_join_peak, AUDIO_SILENCE_THRESHOLD,
            f"clip a tail bled past join into clip b (peak {post_join_peak:.4f})",
        )

    def test_late_starting_audio_keeps_leading_silence_aligned_to_video_start(self):
        local_intervals = [
            (onset - LATE_AUDIO_OFFSET_S, onset - LATE_AUDIO_OFFSET_S + AUDIO_TONE_DURATION_S)
            for onset in self.TONE_ONSETS_S
        ]
        audio_source = tone_burst_source(local_intervals, duration_s=LATE_AUDIO_DURATION_S)
        fixture, shown = self.make_stage_fixture(audio_source=audio_source, audio_offset_s=LATE_AUDIO_OFFSET_S)
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)
        video_pts = decoded_frame_times(fixture.cut, "v:0")
        self.assert_pts_steps_within_limit(video_pts)
        stages = json.loads(fixture.cut.with_suffix(".stages.json").read_text())
        self.assert_audio_onsets_match_video(fixture, shown, stages, video_pts, self.TONE_ONSETS_S)

    def test_audio_ending_inside_a_parts_pre_margin_does_not_crash_or_corrupt_duration(self):
        stages_def = [("a", 1.0, 2.0, False), ("b", 3.0, 4.5, False), ("c", 5.5, 6.8, False)]
        audio_source = tone_burst_source(
            [(self.TONE_ONSETS_S[0], self.TONE_ONSETS_S[0] + AUDIO_TONE_DURATION_S)],
            duration_s=PRE_MARGIN_AUDIO_DURATION_S,
        )
        fixture, shown = self.make_stage_fixture(
            stages=stages_def, audio_source=audio_source, fps=PRE_MARGIN_FPS,
        )
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)
        video_pts = decoded_frame_times(fixture.cut, "v:0")
        self.assert_pts_steps_within_limit(video_pts, fps=PRE_MARGIN_FPS)
        stages = json.loads(fixture.cut.with_suffix(".stages.json").read_text())
        self.assert_audio_onsets_match_video(fixture, shown[:1], stages[:1], video_pts, self.TONE_ONSETS_S[:1])
        self.assertAlmostEqual(
            audio_end_seconds(fixture.cut), trim_stages.video_end_seconds(fixture.cut),
            delta=MAX_AV_DURATION_DIFF_S,
        )

    def test_multi_clip_video_only_join_keeps_frames_and_has_no_pts_gap(self):
        fixture, shown = self.make_stage_fixture(audio_source=None)
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)
        self.assertIsNone(trim_stages.audio_stream_info(fixture.cut))
        video_pts = decoded_frame_times(fixture.cut, "v:0")
        self.assert_pts_steps_within_limit(video_pts)
        stages = json.loads(fixture.cut.with_suffix(".stages.json").read_text())
        self.assertEqual(len(stages), len(self.STAGES))
        for (first_src_frame, _), stage_span in zip(shown, stages):
            self.assertTrue(
                fixture.cut_frame_is(stage_span["startFrame"], first_src_frame),
                f"stage {stage_span['stage']} does not open on source frame {first_src_frame}",
            )

    def test_anullsrc_pads_parts_past_the_end_of_source_audio(self):
        audio_source = tone_burst_source(
            [(self.TONE_ONSETS_S[0], self.TONE_ONSETS_S[0] + AUDIO_TONE_DURATION_S)],
            duration_s=SHORT_AUDIO_DURATION_S,
        )
        fixture, shown = self.make_stage_fixture(audio_source=audio_source)
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)
        video_pts = decoded_frame_times(fixture.cut, "v:0")
        self.assert_pts_steps_within_limit(video_pts)
        stages = json.loads(fixture.cut.with_suffix(".stages.json").read_text())
        self.assert_audio_onsets_match_video(fixture, shown[:1], stages[:1], video_pts, self.TONE_ONSETS_S[:1])
        self.assertAlmostEqual(
            audio_end_seconds(fixture.cut), trim_stages.video_end_seconds(fixture.cut),
            delta=MAX_AV_DURATION_DIFF_S,
        )
        audio_start, samples = decoded_audio_samples(fixture.cut)
        post_audio_peak = audio_window_peak(
            audio_start, samples,
            video_pts[stages[1]["startFrame"]] + AUDIO_POST_JOIN_DELAY_S,
            video_pts[-1],
        )
        self.assertLess(post_audio_peak, AUDIO_SILENCE_THRESHOLD)

    def test_trim_onto_its_own_recording_replaces_it(self):
        audio_source = tone_burst_source(
            [(onset, onset + AUDIO_TONE_DURATION_S) for onset in self.TONE_ONSETS_S]
        )
        fixture, _ = self.make_stage_fixture(audio_source=audio_source)
        comment = '{ "mod": "SimpleTPA", "version": "1.2.0" }'
        tagged = fixture.video.with_name("tagged.mp4")
        subprocess.run(["ffmpeg", "-v", "error", "-i", str(fixture.video), "-c", "copy",
                        "-metadata", f"comment={comment}", str(tagged)], check=True)
        tagged.replace(fixture.video)
        fixture.cut = fixture.video
        status, printed = fixture.trim()

        self.assertEqual(status, 0, printed)
        tag = subprocess.run(["ffprobe", "-v", "error", "-show_entries", "format_tags=comment", "-of",
                              "default=nw=1:nk=1", str(fixture.cut)], check=True, capture_output=True, text=True).stdout
        self.assertEqual(tag.strip(), comment)
        stages = json.loads(fixture.cut.with_suffix(".stages.json").read_text())
        self.assertEqual(frame_count(fixture.cut), stages[-1]["endFrameExclusive"])
        self.assertLess(frame_count(fixture.cut), fixture.count)
        self.assertIsNotNone(trim_stages.audio_stream_info(fixture.cut))


if __name__ == "__main__":
    unittest.main()
