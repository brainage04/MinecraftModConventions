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

import flipbook
import device_under_test  # noqa: F401  sets the card the tests run on

KEY = "key.mouse.left"
CELL = (0, 100)


def tick(t, tick_number, down=(), press=(), release=(), press_while_down=(), caption=""):
    line = {"tick": tick_number, "client_tick": tick_number, "time_millis": t, "event": "tick", "down": list(down)}
    if caption:
        line["caption"] = caption
    for name, value in (("press", press), ("release", release), ("press_while_down", press_while_down)):
        if value:
            line[name] = list(value)
    return line


def span(stage_id, start_ms, end_ms):
    return {"tick": 0, "client_tick": 0, "time_millis": end_ms, "event": "span", "stage_id": stage_id,
            "start_millis": start_ms}


def span_start(stage_id, start_ms):
    return {"tick": 0, "client_tick": 0, "time_millis": start_ms, "event": "span_start", "stage_id": stage_id,
            "start_millis": start_ms}


def measured(directory, video):
    """(decisions, frame numbers) of a video whose log marks no stage, through the real decode."""
    (directory / "empty.jsonl").write_text(json.dumps(tick(0, 0)) + "\n")
    (directory / "empty.json").write_text(json.dumps({"boundaries": {"selectedStartEpochSeconds": 0}}))
    take = flipbook.read_take(video, directory / "empty.jsonl", directory / "empty.json", directory / "numbers")
    graph, outputs = flipbook.measuring(take.layout, take.width, take.height)
    with tempfile.TemporaryDirectory() as work:
        return flipbook.measure(take, ["ffmpeg", "-v", "error", *flipbook.CARD.decode, "-i", str(video), "-filter_complex",
                                       graph, *outputs], work)


def boxes_of(strip, kind):
    return [box for box in strip.boxes if box.kind == kind]


class StagesTest(unittest.TestCase):
    def test_a_stage_runs_from_its_start_to_the_next_end_of_its_id(self):
        events = [{"event": "stage_start", "stage_id": "a", "time_millis": 10},
                  {"event": "stage_end", "stage_id": "a", "time_millis": 20},
                  {"event": "stage_start", "stage_id": "a", "time_millis": 30},
                  {"event": "stage_end", "stage_id": "a", "time_millis": 40}]
        self.assertEqual(flipbook.stages_from(events), [flipbook.Stage("a", 10, 20), flipbook.Stage("a", 30, 40)])

    def test_a_stage_without_an_end_runs_to_the_end_of_the_log(self):
        events = [{"event": "stage_start", "stage_id": "a", "time_millis": 10}, tick(50, 1)]
        self.assertEqual(flipbook.stages_from(events), [flipbook.Stage("a", 10, 51)])

    def test_gaps_between_stages_are_stretches_of_their_own(self):
        names = [(s.name, s.staged) for s in flipbook.segments_from([flipbook.Stage("a", 10, 20),
                                                                     flipbook.Stage("b", 30, 40)])]
        self.assertEqual(names, [("unstaged-1", False), ("a", True), ("unstaged-2", False), ("b", True),
                                 ("unstaged-3", False)])

    def test_every_frame_is_in_exactly_one_stretch_with_start_inclusive_and_end_exclusive(self):
        segments = flipbook.segments_from([flipbook.Stage("a", 10, 20)])
        self.assertEqual(flipbook.segment_of_frames([5, 10, 19, 20, 99], segments), [0, 1, 1, 2, 2])


class RepeatDetectionTest(unittest.TestCase):
    DELTA = 5
    MIN_CHANGED = 3

    def frame(self, **changes):
        """100 pixels of 3 channels, `p<first>_<count>=value` sets those pixels' three channels to value."""
        data = bytearray(3 * 100)
        for pixels, value in changes.items():
            first, count = (int(part) for part in pixels[1:].split("_"))
            for channel in range(3):
                data[100 * channel + first:100 * channel + first + count] = bytes([value]) * count
        return bytes(data)

    def run_classify(self, frames, segment_of=None):
        return flipbook.classify(frames, segment_of or [0] * len(frames), self.DELTA, self.MIN_CHANGED)

    def test_a_change_in_one_colour_channel_counts_the_pixel_once(self):
        base = bytearray(self.frame())
        other = bytearray(base)
        for pixel in range(5):
            other[200 + pixel] = 50
        other[1] = 40
        other[101] = 40
        self.assertEqual(flipbook.changed_pixels(bytes(base), bytes(other), self.DELTA), 5)
        self.assertEqual([d.kept for d in self.run_classify([bytes(base), bytes(other)])], [True, True])

    def test_identical_frames_and_encoder_noise_are_repeats_of_the_last_drawn_frame(self):
        base = self.frame()
        noisy = self.frame(p0_100=self.DELTA)
        decisions = self.run_classify([base, base, noisy, base])
        self.assertEqual([d.kept for d in decisions], [True, False, False, False])
        self.assertEqual(flipbook.repeat_ranges(decisions), [(1, 3, 0)])

    def test_fewer_changed_pixels_than_the_minimum_is_a_repeat_and_the_minimum_is_a_change(self):
        base = self.frame()
        decisions = self.run_classify([base, self.frame(p0_2=60), self.frame(p0_3=60)])
        self.assertEqual([d.kept for d in decisions], [True, False, True])
        self.assertEqual([d.changed for d in decisions], [-1, 2, 3])

    def test_a_change_adds_up_against_the_last_drawn_frame_not_the_one_before(self):
        # each frame is 4 levels from the one before (under DELTA), the third is 8 from the first
        frames = [self.frame(p0_10=4 * step) for step in range(4)]
        self.assertEqual([d.kept for d in self.run_classify(frames)], [True, False, True, False])

    def test_the_first_frame_of_every_stretch_is_drawn_even_when_identical_to_the_frame_before(self):
        base = self.frame()
        decisions = self.run_classify([base, base, base, base], segment_of=[0, 0, 1, 1])
        self.assertEqual([d.kept for d in decisions], [True, False, True, False])
        self.assertEqual(flipbook.repeat_ranges(decisions), [(1, 1, 0), (3, 3, 2)])

    def test_repeat_ranges_are_runs_of_dropped_frames_naming_the_frame_they_repeat(self):
        base, other = self.frame(), self.frame(p0_50=200)
        decisions = self.run_classify([base, base, base, other, other, base, base])
        self.assertEqual(flipbook.repeat_ranges(decisions), [(1, 2, 0), (4, 4, 3), (6, 6, 5)])


class TilingTest(unittest.TestCase):
    def test_twenty_tiles_make_five_across_and_four_down(self):
        self.assertEqual((flipbook.COLUMNS, flipbook.ROWS, flipbook.TILES_PER_IMAGE), (5, 4, 20))

    def test_drawn_frames_split_into_images_of_twenty_with_a_short_last_one(self):
        for count, sizes in ((0, []), (1, [1]), (20, [20]), (21, [20, 1]), (45, [20, 20, 5])):
            with self.subTest(count=count):
                self.assertEqual([len(p) for p in flipbook.pages(list(range(count)))], sizes)

    def test_pages_keep_the_frame_order(self):
        self.assertEqual(flipbook.pages(list(range(25)))[1], [20, 21, 22, 23, 24])


class InputStripTest(unittest.TestCase):
    def test_a_press_and_release_in_one_tick_is_a_bar_of_zero_length_with_both_marks(self):
        bars, marks = flipbook.input_timeline([tick(40, 1, press=[KEY], release=[KEY])])
        self.assertEqual(bars[KEY], [flipbook.Bar(KEY, 40, 40)])
        self.assertEqual([m.kind for m in marks], [flipbook.PRESS, flipbook.RELEASE])

    def test_that_pulse_is_drawn_as_a_short_bar_and_two_marks_that_do_not_overlap(self):
        bars, marks = flipbook.input_timeline([tick(40, 1, press=[KEY], release=[KEY])])
        strip = flipbook.strip_layout([CELL], bars, marks, [KEY])
        (down,), (press,), (release,) = (boxes_of(strip, k) for k in (flipbook.DOWN, flipbook.PRESS, flipbook.RELEASE))
        self.assertGreater(down.w, 0)
        self.assertEqual(press.x, round(flipbook.TILE_WIDTH * 0.4))
        self.assertGreaterEqual(release.x, press.x + press.w)
        self.assertGreaterEqual(min(press.w, release.w), 1)

    def test_a_pulse_in_the_last_pixels_of_a_cell_stays_inside_the_cell_with_both_marks_visible(self):
        for t in (95, 99, 99.9):
            with self.subTest(t=t):
                bars, marks = flipbook.input_timeline([tick(t, 1, press=[KEY], release=[KEY])])
                strip = flipbook.strip_layout([CELL], bars, marks, [KEY])
                for box in strip.boxes:
                    if box.kind != flipbook.GRID:
                        self.assertLessEqual(box.x + box.w, flipbook.TILE_WIDTH)
                self.assertEqual(len(boxes_of(strip, flipbook.PRESS)), 1)
                self.assertEqual(len(boxes_of(strip, flipbook.RELEASE)), 1)
                self.assert_marks_apart(strip)

    def test_a_release_and_press_in_one_tick_of_a_held_key_at_the_edge_of_a_cell_keep_both_marks_visible(self):
        bars, marks = flipbook.input_timeline([tick(10, 1, down=[KEY], press=[KEY]),
                                               tick(99, 2, down=[KEY], press=[KEY], release=[KEY])])
        self.assert_marks_apart(flipbook.strip_layout([CELL], bars, marks, [KEY]))

    def test_a_held_key_is_one_bar_from_press_to_release_with_a_mark_at_each_end(self):
        bars, marks = flipbook.input_timeline([tick(10, 1, down=[KEY], press=[KEY]), tick(20, 2, down=[KEY]),
                                               tick(30, 3, release=[KEY])])
        self.assertEqual(bars[KEY], [flipbook.Bar(KEY, 10, 30)])
        self.assertEqual([(m.kind, m.time_ms) for m in marks], [(flipbook.PRESS, 10), (flipbook.RELEASE, 30)])

    def test_a_press_while_down_gets_a_red_mark_and_leaves_the_bar_unbroken(self):
        bars, marks = flipbook.input_timeline([
            tick(10, 1, down=[KEY], press=[KEY]), tick(20, 2, down=[KEY]),
            tick(30, 3, down=[KEY], press=[KEY], press_while_down=[KEY]), tick(40, 4, release=[KEY])])
        self.assertEqual(bars[KEY], [flipbook.Bar(KEY, 10, 40)])
        self.assertEqual([m.kind for m in marks], [flipbook.PRESS, flipbook.PRESS_WHILE_DOWN, flipbook.RELEASE])
        strip = flipbook.strip_layout([(0, 50)], bars, marks, [KEY])
        (red,) = boxes_of(strip, flipbook.PRESS_WHILE_DOWN)
        self.assertEqual(red.x, round(flipbook.TILE_WIDTH * 30 / 50))
        self.assertGreater(red.w, flipbook.MARK_WIDTH)
        self.assertIn("t3", [label.text for label in strip.labels])

    def test_a_release_and_press_in_one_tick_of_a_held_key_makes_two_bars(self):
        bars, marks = flipbook.input_timeline([tick(10, 1, down=[KEY], press=[KEY]),
                                               tick(30, 2, down=[KEY], press=[KEY], release=[KEY])])
        self.assertEqual(bars[KEY], [flipbook.Bar(KEY, 10, 30), flipbook.Bar(KEY, 30, 30)])
        self.assertEqual([m.kind for m in marks], [flipbook.PRESS, flipbook.RELEASE, flipbook.PRESS])

    def test_input_still_down_at_the_closing_record_ends_there(self):
        closing = tick(50, 3, release=[KEY])
        closing["event"] = "input_end"
        bars, _ = flipbook.input_timeline([tick(10, 1, down=[KEY], press=[KEY]), closing])
        self.assertEqual(bars[KEY], [flipbook.Bar(KEY, 10, 50)])

    def test_marks_sit_in_the_cell_of_their_time_so_the_strip_lines_up_with_the_tiles(self):
        bars, marks = flipbook.input_timeline([tick(250, 1, press=[KEY], release=[KEY])])
        cells = [(0, 100), (100, 200), (200, 300), (300, 400), (400, 500)]
        strip = flipbook.strip_layout(cells, bars, marks, [KEY])
        (press,) = boxes_of(strip, flipbook.PRESS)
        self.assertEqual(press.x, 2 * flipbook.TILE_WIDTH + flipbook.TILE_WIDTH // 2)

    def test_a_bar_that_runs_across_cells_is_drawn_in_each_cell_it_touches(self):
        bars, marks = flipbook.input_timeline([tick(150, 1, down=[KEY], press=[KEY]), tick(250, 2, release=[KEY])])
        strip = flipbook.strip_layout([(0, 100), (100, 200), (200, 300)], bars, marks, [KEY])
        downs = boxes_of(strip, flipbook.DOWN)
        self.assertEqual([(b.x, b.x + b.w) for b in downs],
                         [(flipbook.TILE_WIDTH + flipbook.TILE_WIDTH // 2, 2 * flipbook.TILE_WIDTH),
                          (2 * flipbook.TILE_WIDTH, 2 * flipbook.TILE_WIDTH + flipbook.TILE_WIDTH // 2)])

    def test_lanes_are_the_keys_pressed_in_the_stretch_in_order_of_first_use(self):
        bars, marks = flipbook.input_timeline([tick(10, 1, press=["key.keyboard.2"], release=["key.keyboard.2"]),
                                               tick(20, 2, press=[KEY], release=[KEY]),
                                               tick(500, 3, press=["key.keyboard.9"], release=["key.keyboard.9"])])
        self.assertEqual(flipbook.lanes_in(bars, marks, 0, 100), ["key.keyboard.2", KEY])

    def test_a_stretch_without_input_has_one_lane_that_says_so(self):
        strip = flipbook.strip_layout([CELL], {}, [], [])
        self.assertEqual(strip.height, flipbook.LANE_HEIGHT)
        self.assertEqual([label.text for label in strip.labels], ["no input under these tiles"])

    def test_two_presses_and_two_releases_of_a_key_in_one_tick_are_four_marks_that_do_not_overlap(self):
        bars, marks = flipbook.input_timeline([tick(40, 1, press=[KEY, KEY], release=[KEY, KEY])])
        self.assertEqual(sorted(m.kind for m in marks), [flipbook.PRESS] * 2 + [flipbook.RELEASE] * 2)
        self.assertEqual(bars[KEY], [flipbook.Bar(KEY, 40, 40)] * 2)
        strip = flipbook.strip_layout([CELL], bars, marks, [KEY])
        self.assertEqual(len(boxes_of(strip, flipbook.PRESS)), 2)
        self.assertEqual(len(boxes_of(strip, flipbook.RELEASE)), 2)
        self.assert_marks_apart(strip)

    def test_two_presses_while_down_in_one_tick_are_two_red_marks_and_the_bar_stays_unbroken(self):
        bars, marks = flipbook.input_timeline([
            tick(10, 1, down=[KEY], press=[KEY]),
            tick(30, 2, down=[KEY], press=[KEY, KEY], press_while_down=[KEY, KEY]), tick(40, 3, release=[KEY])])
        self.assertEqual([m.kind for m in marks], [flipbook.PRESS, flipbook.PRESS_WHILE_DOWN,
                                                    flipbook.PRESS_WHILE_DOWN, flipbook.RELEASE])
        self.assertEqual(bars[KEY], [flipbook.Bar(KEY, 10, 40)])
        strip = flipbook.strip_layout([(0, 50)], bars, marks, [KEY])
        self.assertEqual(len(boxes_of(strip, flipbook.PRESS_WHILE_DOWN)), 2)
        self.assert_marks_apart(strip)

    def test_a_second_press_of_a_key_that_was_up_keeps_the_first_as_an_ordinary_press(self):
        bars, marks = flipbook.input_timeline([
            tick(30, 1, down=[KEY], press=[KEY, KEY], press_while_down=[KEY]), tick(40, 2, release=[KEY])])
        self.assertEqual([m.kind for m in marks], [flipbook.PRESS, flipbook.PRESS_WHILE_DOWN, flipbook.RELEASE])
        self.assertEqual(bars[KEY], [flipbook.Bar(KEY, 30, 40)])

    def tile_boxes(self, strip, column):
        left = column * flipbook.TILE_WIDTH
        found = [b for b in strip.boxes if b.kind in (flipbook.PRESS, flipbook.RELEASE, flipbook.PRESS_WHILE_DOWN)
                 and left <= b.x + b.w - 1 < left + flipbook.TILE_WIDTH]
        for box in found:
            self.assertGreaterEqual(box.x, left, box)
        return found

    def test_49_presses_while_down_in_one_tick_are_counted_and_stay_inside_their_tile(self):
        bars, marks = flipbook.input_timeline([tick(10, 1, down=[KEY], press=[KEY]),
                                               tick(30, 2, down=[KEY], press=[KEY] * 49, press_while_down=[KEY] * 49)])
        strip = flipbook.strip_layout([(0, 20), (20, 40)], bars, marks, [KEY])
        self.tile_boxes(strip, 0)
        self.tile_boxes(strip, 1)
        self.assertIn("t2 x49", [label.text for label in strip.labels])

    def test_33_presses_and_33_releases_at_the_end_of_the_last_tile_are_counted_and_stay_inside_it(self):
        bars, marks = flipbook.input_timeline([tick(499, 1, press=[KEY] * 33, release=[KEY] * 33)])
        cells = [(100 * n, 100 * n + 100) for n in range(flipbook.COLUMNS)]
        strip = flipbook.strip_layout(cells, bars, marks, [KEY])
        self.tile_boxes(strip, flipbook.COLUMNS - 1)
        self.assertEqual(sorted(label.text for label in strip.labels if label.text.startswith("x")), ["x33", "x33"])

    def test_a_group_that_fits_in_the_tile_keeps_a_mark_for_every_event(self):
        bars, marks = flipbook.input_timeline([tick(30, 1, down=[KEY], press=[KEY] * 40, press_while_down=[KEY] * 40)])
        strip = flipbook.strip_layout([(0, 50)], bars, marks, [KEY])
        self.assertEqual(len(boxes_of(strip, flipbook.PRESS_WHILE_DOWN)), 40)
        self.tile_boxes(strip, 0)

    def assert_marks_apart(self, strip):
        found = [b for b in strip.boxes if b.kind in (flipbook.PRESS, flipbook.RELEASE, flipbook.PRESS_WHILE_DOWN)]
        for box in found:
            self.assertGreaterEqual(box.x, 0)
            self.assertLessEqual(box.x + box.w, flipbook.COLUMNS * flipbook.TILE_WIDTH)
        for i, a in enumerate(found):
            for b in found[i + 1:]:
                if a.y == b.y:
                    self.assertTrue(a.x + a.w <= b.x or b.x + b.w <= a.x, f"{a} overlaps {b}")


@unittest.skipUnless(shutil.which("ffmpeg") and shutil.which("ffprobe"), "needs ffmpeg and ffprobe")
class FlipbookEndToEndTest(unittest.TestCase):
    START_MS = 1_000_000
    FRAME_MS = 1000 / 30

    @classmethod
    def setUpClass(cls):
        cls.dir = Path(tempfile.mkdtemp())
        video = cls.dir / "film.mp4"
        # 10 red frames, 10 blue frames, then 20 frames that alternate white and black.
        fill = "drawbox=x=0:y=0:w=iw:h=ih:t=fill:color={}:enable='{}'"
        graph = ",".join(["color=c=red:s=320x180:r=30:d=1.3333", fill.format("blue", "between(n,10,19)"),
                          fill.format("white", "gte(n,20)*eq(mod(n,2),0)"),
                          fill.format("black", "gte(n,20)*eq(mod(n,2),1)"), "format=yuv420p"])
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", graph, "-c:v", "libx264", "-crf", "12",
                        str(video)], check=True)
        events = [{"tick": 0, "client_tick": 0, "time_millis": cls.START_MS, "event": "manifest"},
                  {"tick": 0, "client_tick": 1, "time_millis": cls.START_MS, "event": "stage_start", "stage_id": "a"},
                  {"tick": 0, "client_tick": 1, "time_millis": cls.START_MS + 500, "event": "stage_end", "stage_id": "a"},
                  {"tick": 0, "client_tick": 1, "time_millis": cls.START_MS + 500, "event": "stage_start", "stage_id": "b"},
                  {"tick": 0, "client_tick": 1, "time_millis": cls.START_MS + 1400, "event": "stage_end", "stage_id": "b"}]
        events += [tick(cls.START_MS + 50 * n, n) for n in range(29)]
        events += [tick(cls.START_MS + 100, 100, press=["key.keyboard.1"], release=["key.keyboard.1"]),
                   tick(cls.START_MS + 705, 101, down=[KEY], press=[KEY], press_while_down=[KEY])]
        events.sort(key=lambda e: e["time_millis"])
        (cls.dir / "film.events.jsonl").write_text("".join(json.dumps(e) + "\n" for e in events), encoding="utf-8")
        (cls.dir / "film.json").write_text(json.dumps({"boundaries": {"selectedStartEpochSeconds": cls.START_MS / 1000}}))
        cls.out = cls.dir / "film.flipbook"
        with contextlib.redirect_stdout(io.StringIO()):
            cls.exit = flipbook.main([str(video), str(cls.dir / "film.events.jsonl"), str(cls.dir / "film.json")])

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.dir)

    def png_size(self, name):
        header = (self.out / name).read_bytes()[:24]
        return struct.unpack(">II", header[16:24])

    def test_a_stage_whose_end_marker_lies_past_the_last_frame_fails_r2_with_the_rule_status(self):
        # Stage b ends at 1400 ms and the film at 1333 ms: it has no tail after the marker.
        self.assertEqual(self.exit, flipbook.RULE_FAILURE_STATUS)
        self.assertIn("R2 FAIL stage b:", (self.out / "flags.md").read_text(encoding="utf-8"))

    def test_selecting_a_still_reports_b_failure_and_preserves_the_full_flipbook(self):
        args = [str(self.dir / name) for name in ("film.mp4", "film.events.jsonl", "film.json")]
        full = (self.out / "01-a-to-b.png").read_bytes()
        for option, suffix, sheets in [(["--stage", "a"], "selected", ["01-a.png"]),
                                       (["--no-sheets"], "checks", [])]:
            with self.subTest(option=option), contextlib.redirect_stdout(io.StringIO()):
                self.assertEqual(flipbook.main(args + option), flipbook.RULE_FAILURE_STATUS)
                out = self.dir / f"film.{suffix}"
                self.assertEqual(sorted(p.name for p in out.glob("*.png")), sheets)
                for name in ("flags.md", "changed-pixels.csv", flipbook.FRAMES_FILE):
                    self.assertEqual((out / name).read_bytes(), (self.out / name).read_bytes())
                self.assertIn("frame 21: not on a sheet", (out / "index.md").read_text())
                self.assertEqual((self.out / "01-a-to-b.png").read_bytes(), full)

    def test_an_unknown_stage_does_not_erase_an_existing_review(self):
        args = [str(self.dir / name) for name in ("film.mp4", "film.events.jsonl", "film.json")]
        with self.assertRaisesRegex(SystemExit, "No recorded frames for stage: missing"):
            flipbook.main(args + ["--out", str(self.out), "--stage", "a", "--stage", "missing"])
        self.assertTrue((self.out / "01-a-to-b.png").is_file())

    def test_two_short_stages_and_the_start_of_a_longer_one_share_a_sheet_and_the_rest_is_the_next(self):
        self.assertEqual(sorted(p.name for p in self.out.glob("*.png")), ["01-a-to-b.png", "02-b.png"])

    def test_sheets_are_five_tiles_wide_with_a_header_where_a_stage_starts_and_a_strip_under_every_row(self):
        row = 216 + flipbook.LANE_HEIGHT
        self.assertEqual(self.png_size("01-a-to-b.png"), (5 * flipbook.TILE_WIDTH, 4 * row + 2 * flipbook.HEADER_HEIGHT))
        self.assertEqual(self.png_size("02-b.png"), (5 * flipbook.TILE_WIDTH, 2 * row + flipbook.HEADER_HEIGHT))

    def test_the_index_lists_the_repeats_and_the_press_while_down(self):
        index = (self.out / "index.md").read_text(encoding="utf-8")
        self.assertIn("Repeats: 1-9 (of 0), 11-14 (of 10).", index)
        self.assertIn("Repeats: 16-19 (of 15).", index)
        self.assertIn("- key.mouse.left at tick 101 (client tick 101), frame 21: 01-a-to-b.png", index)

    def test_the_csv_has_a_line_for_every_frame(self):
        lines = (self.out / "changed-pixels.csv").read_text(encoding="utf-8").splitlines()
        self.assertEqual(len(lines), 1 + 40)


class ColourAndSizeTest(unittest.TestCase):
    """Through the real encode, scale and decode path, at the size of a recording. The input overlay's LMB cap is
    about CAP_WIDTH x CAP_HEIGHT px at CAP_X, CAP_Y in a 1920x1080 frame (measured on frames 173-181 of the 28 Nov
    Accelerated Damage take)."""
    CAP_X, CAP_Y, CAP_WIDTH, CAP_HEIGHT = 1722, 807, 86, 57
    # A caption glyph is about 14 x 22 px (the caption's second line on frame 349 of the same take).
    DIGIT_X, DIGIT_Y, DIGIT_WIDTH, DIGIT_HEIGHT = 1500, 60, 14, 22

    @classmethod
    def setUpClass(cls):
        cls.dir = Path(tempfile.mkdtemp())

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.dir)

    def encode(self, name, size, graph):
        video = self.dir / name
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", f"color=c=gray:s={size}:r=30:d=0.1,{graph}",
                        "-c:v", "libx264", "-crf", "12", "-pix_fmt", "yuv420p", str(video)], check=True)
        return video

    def decisions(self, video):
        decisions, _ = measured(self.dir, video)
        self.assertEqual(len(decisions), 3)
        return [d.kept for d in decisions]

    @unittest.skipUnless(shutil.which("ffmpeg") and shutil.which("ffprobe"), "needs ffmpeg and ffprobe")
    def test_a_one_frame_change_of_colour_with_the_same_brightness_is_drawn(self):
        video = self.encode("chroma.mp4", "1280x720", "format=yuv420p,geq=lum='128':cb='if(eq(N,1)*lt(X,W/2),200,128)':cr='128'")
        self.assertEqual(self.decisions(video), [True, True, True])

    @unittest.skipUnless(shutil.which("ffmpeg") and shutil.which("ffprobe"), "needs ffmpeg and ffprobe")
    def test_a_one_frame_change_the_size_of_a_lit_key_cap_is_drawn(self):
        cap = f"drawbox=x={self.CAP_X}:y={self.CAP_Y}:w={self.CAP_WIDTH}:h={self.CAP_HEIGHT}:color=white:t=fill:enable='eq(n,1)'"
        video = self.encode("cap.mp4", "1920x1080", cap)
        self.assertEqual(self.decisions(video), [True, True, True])

    @unittest.skipUnless(shutil.which("ffmpeg") and shutil.which("ffprobe"), "needs ffmpeg and ffprobe")
    def test_a_one_frame_change_the_size_of_one_caption_digit_is_drawn(self):
        digit = f"drawbox=x={self.DIGIT_X}:y={self.DIGIT_Y}:w={self.DIGIT_WIDTH}:h={self.DIGIT_HEIGHT}:color=white:t=fill:enable='eq(n,1)'"
        video = self.encode("digit.mp4", "1920x1080", digit)
        self.assertEqual(self.decisions(video), [True, True, True])


class OutputDirectoryTest(unittest.TestCase):
    def setUp(self):
        self.dir = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.dir)

    def claim(self, out, planned):
        flipbook.claim_out_dir(out, flipbook.owned_files(out), planned)

    def test_a_directory_with_other_files_and_no_manifest_is_refused_and_keeps_them(self):
        (self.dir / "screenshot.png").write_bytes(b"x")
        with self.assertRaises(SystemExit):
            flipbook.owned_files(self.dir)
        self.assertTrue((self.dir / "screenshot.png").exists())

    def test_a_rerun_removes_the_files_the_manifest_lists_and_no_other_png(self):
        out = self.dir / "film.flipbook"
        self.claim(out, ["01-a.png"])
        (out / "01-a.png").write_bytes(b"x")
        (out / "screenshot.png").write_bytes(b"x")
        self.claim(out, ["02-b.png"])
        self.assertFalse((out / "01-a.png").exists())
        self.assertTrue((out / "screenshot.png").exists())
        self.assertIn("02-b.png", json.loads((out / flipbook.MANIFEST).read_text())["files"])

    def test_a_planned_name_held_by_a_file_the_manifest_does_not_list_is_refused_and_nothing_is_touched(self):
        out = self.dir / "film.flipbook"
        self.claim(out, ["01-old.png"])
        (out / "01-old.png").write_bytes(b"ours")
        (out / "01-new.png").write_bytes(b"theirs")
        with self.assertRaises(SystemExit):
            self.claim(out, ["01-new.png"])
        self.assertEqual((out / "01-new.png").read_bytes(), b"theirs")
        self.assertEqual((out / "01-old.png").read_bytes(), b"ours")
        self.assertEqual(json.loads((out / flipbook.MANIFEST).read_text())["files"], ["01-old.png"])

    def test_a_planned_name_the_manifest_lists_is_replaced(self):
        out = self.dir / "film.flipbook"
        self.claim(out, ["01-a.png"])
        (out / "01-a.png").write_bytes(b"old")
        self.claim(out, ["01-a.png"])
        self.assertFalse((out / "01-a.png").exists())

    def test_a_dangling_symlink_at_a_planned_name_is_refused_and_nothing_is_created_or_removed(self):
        out = self.dir / "film.flipbook"
        self.claim(out, ["01-old.png"])
        (out / "01-old.png").write_bytes(b"ours")
        target = self.dir / "elsewhere.txt"
        (out / ".01-new.graph").symlink_to(target)
        manifest = (out / flipbook.MANIFEST).read_bytes()
        with self.assertRaises(SystemExit):
            self.claim(out, ["01-new.png", ".01-new.graph"])
        self.assertTrue((out / ".01-new.graph").is_symlink())
        self.assertFalse(target.exists())
        self.assertEqual((out / "01-old.png").read_bytes(), b"ours")
        self.assertEqual((out / flipbook.MANIFEST).read_bytes(), manifest)

    def test_a_subdirectory_the_manifest_lists_is_made_and_removed_with_its_files(self):
        out = self.dir / "film.flipbook"
        self.claim(out, ["crops/", "crops/f00001-frame.png"])
        self.assertTrue((out / "crops").is_dir())
        (out / "crops" / "f00001-frame.png").write_bytes(b"ours")
        self.claim(out, [])
        self.assertFalse((out / "crops").exists())

    def test_a_subdirectory_or_symlink_at_a_planned_directory_name_is_refused(self):
        out = self.dir / "film.flipbook"
        self.claim(out, ["01-old.png"])
        (out / "crops").symlink_to(self.dir)
        with self.assertRaises(SystemExit):
            self.claim(out, ["crops/", "crops/f00001-frame.png"])
        self.assertTrue((out / "crops").is_symlink())
        self.assertFalse((self.dir / "f00001-frame.png").exists())

    def test_a_manifest_name_that_leaves_the_directory_is_not_removed(self):
        out = self.dir / "film.flipbook"
        self.claim(out, ["01-old.png"])
        (self.dir / "outside.txt").write_bytes(b"keep")
        (out / flipbook.MANIFEST).write_text(json.dumps({"files": ["../outside.txt", "01-old.png"]}), encoding="utf-8")
        self.claim(out, [])
        self.assertEqual((self.dir / "outside.txt").read_bytes(), b"keep")

    def test_an_owned_directory_replaced_by_a_symlink_is_refused_and_nothing_outside_is_touched(self):
        out = self.dir / "film.flipbook"
        planned = ["01-a.png", "crops/", "crops/f00001-frame.png"]
        self.claim(out, planned)
        (out / "01-a.png").write_bytes(b"ours")
        shutil.rmtree(out / "crops")
        outside = self.dir / "outside"
        outside.mkdir()
        (outside / "f00001-frame.png").write_bytes(b"theirs")
        (out / "crops").symlink_to(outside)
        manifest = (out / flipbook.MANIFEST).read_bytes()
        with self.assertRaises(SystemExit):
            self.claim(out, planned)
        self.assertEqual((outside / "f00001-frame.png").read_bytes(), b"theirs")
        self.assertEqual(sorted(path.name for path in outside.iterdir()), ["f00001-frame.png"])
        self.assertTrue((out / "crops").is_symlink())
        self.assertEqual((out / "01-a.png").read_bytes(), b"ours")
        self.assertEqual((out / flipbook.MANIFEST).read_bytes(), manifest)

    def test_an_owned_file_replaced_by_a_symlink_is_only_unlinked_not_followed(self):
        out = self.dir / "film.flipbook"
        self.claim(out, ["01-a.png"])
        target = self.dir / "target.txt"
        target.write_bytes(b"theirs")
        (out / "01-a.png").symlink_to(target)
        self.claim(out, [])
        self.assertEqual(target.read_bytes(), b"theirs")
        self.assertFalse((out / "01-a.png").is_symlink())

    def test_an_empty_or_missing_directory_is_fine(self):
        self.claim(self.dir, [])
        self.claim(self.dir / "new", [])
        self.assertTrue((self.dir / "new").is_dir())


@unittest.skipUnless(shutil.which("ffmpeg") and shutil.which("ffprobe"), "needs ffmpeg and ffprobe")
class StaticTailTest(unittest.TestCase):
    START_MS = 2_000_000

    @classmethod
    def setUpClass(cls):
        cls.dir = Path(tempfile.mkdtemp())
        video = cls.dir / "still.mp4"
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "color=c=red:s=320x180:r=30:d=1",
                        "-c:v", "libx264", "-pix_fmt", "yuv420p", str(video)], check=True)
        events = [tick(cls.START_MS + 33 * n, n) for n in range(30)]
        events.append(tick(cls.START_MS + 850, 25, down=[KEY], press=[KEY, KEY], press_while_down=[KEY, KEY]))
        events.sort(key=lambda e: e["time_millis"])
        (cls.dir / "still.events.jsonl").write_text("".join(json.dumps(e) + "\n" for e in events), encoding="utf-8")
        (cls.dir / "still.json").write_text(json.dumps({"boundaries": {"selectedStartEpochSeconds": cls.START_MS / 1000}}))
        with contextlib.redirect_stdout(io.StringIO()):
            flipbook.main([str(video), str(cls.dir / "still.events.jsonl"), str(cls.dir / "still.json")])
        cls.index = (cls.dir / "still.flipbook" / "index.md").read_text(encoding="utf-8")

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.dir)

    def test_input_in_a_trailing_run_of_repeats_is_inside_the_last_image(self):
        self.assertIn("frame 25: 01-unstaged-1.png", self.index)
        self.assertNotIn("outside the video", self.index)

    def test_two_presses_while_down_in_one_tick_have_an_entry_each(self):
        self.assertIn("(1 of 2)", self.index)
        self.assertIn("(2 of 2)", self.index)
        self.assertNotIn("(3 of", self.index)


class RowLanesTest(unittest.TestCase):
    def test_a_row_draws_only_the_lanes_of_keys_active_under_its_tiles(self):
        a, b = "key.keyboard.a", "key.keyboard.b"
        bars, marks = flipbook.input_timeline([tick(10, 1, press=[a], release=[a]), tick(450, 2, press=[b], release=[b])])
        stretch = flipbook.lanes_in(bars, marks, 0, 500)
        self.assertEqual(stretch, [a, b])
        self.assertEqual(flipbook.lanes_for_row(stretch, bars, marks, [(0, 100), (100, 200)]), [a])
        self.assertEqual(flipbook.lanes_for_row(stretch, bars, marks, [(400, 500)]), [b])
        self.assertEqual(flipbook.lanes_for_row(stretch, bars, marks, [(200, 300)]), [])

    def test_a_key_held_across_the_row_has_its_lane(self):
        bars, marks = flipbook.input_timeline([tick(10, 1, down=[KEY], press=[KEY]), tick(900, 2, release=[KEY])])
        self.assertEqual(flipbook.lanes_for_row([KEY], bars, marks, [(400, 500)]), [KEY])


class StretchCellsTest(unittest.TestCase):
    FRAME_MS = [100 * n for n in range(20)]
    VIDEO_END = 2000

    def test_the_last_cell_of_the_open_ended_stretch_runs_to_the_end_of_the_video_not_the_last_drawn_frame(self):
        segment = flipbook.Segment("unstaged-1", -math.inf, math.inf, False)
        starts, ends = flipbook.stretch_cells([0, 5], self.FRAME_MS, segment, self.VIDEO_END)
        self.assertEqual((starts, ends), ([0, 500], [500, self.VIDEO_END]))

    def test_a_stage_that_ends_after_the_video_is_cut_at_the_end_of_the_video(self):
        segment = flipbook.Segment("a", 0, 5000, True)
        self.assertEqual(flipbook.stretch_cells([0], self.FRAME_MS, segment, self.VIDEO_END), ([0], [self.VIDEO_END]))

    def test_a_stage_that_ends_inside_the_video_ends_there(self):
        segment = flipbook.Segment("a", 0, 1500, True)
        self.assertEqual(flipbook.stretch_cells([0, 3], self.FRAME_MS, segment, self.VIDEO_END), ([0, 300], [300, 1500]))


class EventIndexTest(unittest.TestCase):
    IMAGES = [{"file": "01-a.png", "rows": [{"start_ms": 0, "end_ms": 100}]}]
    FRAME_MS = [0, 33, 66, 99]

    def test_a_time_in_any_row_of_a_sheet_finds_the_sheet_and_a_time_between_its_rows_does_not(self):
        images = [{"file": "01.png", "rows": [{"start_ms": 0, "end_ms": 100}, {"start_ms": 500, "end_ms": 600}]}]
        self.assertEqual(flipbook.image_of(images, 550), "01.png")
        self.assertIsNone(flipbook.image_of(images, 300))

    def test_every_press_while_down_has_its_own_line(self):
        marks = [flipbook.Mark(flipbook.PRESS_WHILE_DOWN, KEY, 50, 7, 8)] * 2
        lines = flipbook.down_entries(marks, self.FRAME_MS, self.IMAGES)
        self.assertEqual(len(lines), 2)
        self.assertIn("(1 of 2)", lines[0])
        self.assertIn("(2 of 2)", lines[1])
        self.assertIn("tick 7 (client tick 8), frame 1: 01-a.png", lines[0])

    def test_a_lone_press_while_down_has_no_count(self):
        marks = [flipbook.Mark(flipbook.PRESS_WHILE_DOWN, KEY, 50, 7, 8)]
        self.assertNotIn(" of ", flipbook.down_entries(marks, self.FRAME_MS, self.IMAGES)[0])

    def test_a_tick_with_several_events_of_one_kind_is_listed_with_the_counts(self):
        _, marks = flipbook.input_timeline([tick(50, 7, press=[KEY, KEY], release=[KEY, KEY])])
        (line,) = flipbook.repeated_entries(marks, self.FRAME_MS, self.IMAGES)
        self.assertIn("2 presses, 2 releases", line)
        self.assertIn("01-a.png", line)

    def test_a_tick_with_one_event_of_each_kind_is_not_listed(self):
        _, marks = flipbook.input_timeline([tick(50, 7, press=[KEY], release=[KEY])])
        self.assertEqual(flipbook.repeated_entries(marks, self.FRAME_MS, self.IMAGES), [])


class PackingTest(unittest.TestCase):
    @staticmethod
    def stretch(name, tiles, staged=True):
        return flipbook.Stretch(name, staged, [], [(n, n * 10, n * 10 + 10) for n in range(tiles)])

    def test_short_stages_share_a_sheet_and_no_row_holds_two_stages(self):
        sheets = flipbook.pack([self.stretch("a", 2), self.stretch("b", 6), self.stretch("c", 1)])
        self.assertEqual([[row.name for row in sheet] for sheet in sheets], [["a", "b", "b", "c"]])
        self.assertEqual([len(row.tiles) for row in sheets[0]], [2, 5, 1, 1])

    def test_a_stage_that_runs_on_flags_its_later_rows_as_continued(self):
        (sheet,) = flipbook.pack([self.stretch("a", 2), self.stretch("b", 6)])
        self.assertEqual([row.continued for row in sheet], [False, False, True])

    def test_a_sheet_holds_at_most_four_rows_and_so_twenty_tiles(self):
        sheets = flipbook.pack([self.stretch("a", 21)])
        self.assertEqual([len(sheet) for sheet in sheets], [4, 1])
        self.assertEqual(sum(len(row.tiles) for row in sheets[0]), flipbook.TILES_PER_IMAGE)

    def test_five_rows_of_short_stages_make_two_sheets(self):
        sheets = flipbook.pack([self.stretch(n, 1) for n in "abcde"])
        self.assertEqual([len(sheet) for sheet in sheets], [4, 1])

    def test_every_stage_start_and_the_top_of_every_sheet_has_a_header_naming_the_stage(self):
        sheets = flipbook.pack([self.stretch("a", 2), self.stretch("b", 25)])
        self.assertEqual(flipbook.headers_of(sheets[0]), ["a", "b", None, None])
        self.assertEqual(flipbook.headers_of(sheets[1]), ["b (continued)", None])

    def test_a_sheet_is_named_after_its_first_and_last_stretch(self):
        sheets = flipbook.pack([self.stretch("a", 2), self.stretch("b", 6)])
        self.assertEqual(flipbook.sheet_name(3, sheets[0]), "03-a-to-b")
        self.assertEqual(flipbook.sheet_name(4, flipbook.pack([self.stretch("showcase.x", 1)])[0]), "04-showcase.x")


@unittest.skipUnless(shutil.which("ffmpeg") and shutil.which("ffprobe"), "needs ffmpeg and ffprobe")
class CollisionTest(unittest.TestCase):
    def test_a_file_the_run_did_not_write_survives_even_when_a_stage_is_named_after_it(self):
        directory = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, directory)
        video = directory / "still.mp4"
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", "color=c=red:s=320x180:r=30:d=0.5",
                        "-c:v", "libx264", "-pix_fmt", "yuv420p", str(video)], check=True)
        (directory / "still.events.jsonl").write_text(json.dumps(tick(3_000_000, 1)) + "\n", encoding="utf-8")
        (directory / "still.json").write_text(json.dumps({"boundaries": {"selectedStartEpochSeconds": 3000}}))
        out = directory / "still.flipbook"
        out.mkdir()
        (out / flipbook.MANIFEST).write_text(json.dumps({"files": ["01-earlier.png"]}))
        (out / "01-earlier.png").write_bytes(b"ours")
        (out / "01-unstaged-1.png").write_bytes(b"theirs")
        with self.assertRaises(SystemExit), contextlib.redirect_stdout(io.StringIO()):
            flipbook.main([str(video), str(directory / "still.events.jsonl"), str(directory / "still.json")])
        self.assertEqual((out / "01-unstaged-1.png").read_bytes(), b"theirs")
        self.assertEqual((out / "01-earlier.png").read_bytes(), b"ours")


# A capital's ink rows (Font.lineHeight 9 less InputOverlay.SPARE_LINE_ROWS 2) at two video pixels each.
LEGEND_HEIGHT = 14


class GeometryTest(unittest.TestCase):
    def test_the_showcase_overlay_and_caption_box_follow_the_recorders_layout(self):
        geometry = flipbook.overlay_geometry(1920, 1080, "showcase")
        self.assertEqual(geometry.gui_scale, 3)
        self.assertEqual(geometry.caps["LMB"], (1730, 793, 56, 27))
        self.assertEqual(geometry.caps["RMB"], (1846, 793, 56, 27))
        self.assertEqual(geometry.caption, (1047, 15, 858, 150))

    def test_a_smoke_profile_recording_has_the_recorders_gui_scale_and_the_taller_caption_box(self):
        geometry = flipbook.overlay_geometry(1920, 1080, "smoke")
        self.assertEqual(geometry.gui_scale, 3)
        self.assertEqual(geometry.caps["LMB"], (1730, 793, 56, 27))
        self.assertEqual(geometry.caption, (1047, 15, 858, 116 * 3))

    def test_minecraft_lowers_the_gui_scale_where_the_gui_would_fall_under_320_by_240(self):
        self.assertEqual(flipbook.effective_gui_scale(1920, 1080), 3)
        self.assertEqual(flipbook.effective_gui_scale(1280, 720), 3)
        self.assertEqual(flipbook.effective_gui_scale(1280, 600), 2)
        self.assertEqual(flipbook.effective_gui_scale(854, 480), 2)
        self.assertEqual(flipbook.effective_gui_scale(320, 240), 1)
        geometry = flipbook.overlay_geometry(1280, 600, "showcase")
        self.assertEqual(geometry.gui_scale, 2)
        self.assertEqual(geometry.caps["LMB"], (1095, 318, 56, 27))

    def test_options_replace_what_the_layout_gives(self):
        geometry = flipbook.overlay_geometry(1920, 1080, "showcase", gui_scale=2, caps={"LMB": (1, 2, 3, 4)},
                                             caption=(5, 6, 7, 8))
        self.assertEqual(geometry.gui_scale, 2)
        self.assertEqual(geometry.caps["LMB"], (1, 2, 3, 4))
        self.assertEqual(geometry.caps["RMB"][2:], (56, 27))
        self.assertEqual(geometry.caption, (5, 6, 7, 8))

    def test_the_patch_of_a_cap_lies_inside_it_above_its_label_at_every_scale(self):
        label_top = (flipbook.KEY_HEIGHT - LEGEND_HEIGHT) // 2
        for width, height, scale in ((1920, 1080, 3), (1280, 600, 2)):
            geometry = flipbook.overlay_geometry(width, height, "showcase")
            self.assertEqual(geometry.gui_scale, scale)
            for name, (x, y, w, h) in flipbook.g_layout(geometry, width, height).patches:
                cx, cy, cw, ch = geometry.caps[name]
                self.assertTrue(cx <= x and x + w <= cx + cw and cy <= y and y + h <= cy + label_top,
                                f"{name} at scale {scale}")

    def test_a_rectangle_option_is_four_comma_separated_numbers(self):
        self.assertEqual(flipbook.parse_rect("1,2,3,4"), (1, 2, 3, 4))
        for bad in ("1,2,3", "a,b,c,d", "1,2,0,4"):
            with self.assertRaises(SystemExit):
                flipbook.parse_rect(bad)


@unittest.skipUnless(shutil.which("ffmpeg") and shutil.which("ffprobe"), "needs ffmpeg and ffprobe")
class FrameNumbersTest(unittest.TestCase):
    """Five grey 1080p frames: a plain one, one ten levels brighter, the same again, one with a brighter caption box and
    lit caps, and one with the same caption box that is brighter outside it."""
    LEVELS = 1.0

    @classmethod
    def setUpClass(cls):
        directory = Path(tempfile.mkdtemp())
        cls.addClassCleanup(shutil.rmtree, directory)
        geometry = flipbook.overlay_geometry(1920, 1080, "showcase")
        x, y, w, h = geometry.caption

        def fill(level, frames, x="0", y="0", w="iw", h="ih"):
            return f"drawbox=x={x}:y={y}:w={w}:h={h}:color=0x{level:02x}{level:02x}{level:02x}:t=fill:enable='{frames}'"

        graph = ",".join(["color=c=0x646464:s=1920x1080:r=30:d=0.17", fill(110, "gte(n,1)"),
                          fill(120, "gte(n,3)", x, y, w, h), fill(210, "eq(n,3)", *geometry.caps["LMB"]),
                          fill(250, "eq(n,3)", *geometry.caps["W"]), fill(200, "eq(n,4)", 0, 700, 400, 200),
                          "format=yuv420p"])
        video = directory / "levels.mp4"
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", graph, "-frames:v", "5", "-c:v", "libx264",
                        "-crf", "1", str(video)], check=True)
        _, cls.rows = measured(directory, video)

    def test_luma_is_the_mean_and_the_first_frame_has_no_change(self):
        first, second = self.rows[:2]
        # ffmpeg rounds down on the way through RGB, by up to two levels.
        self.assertAlmostEqual(first.luma, 100, delta=2 * self.LEVELS)
        self.assertEqual(first.diff, 0.0)
        self.assertAlmostEqual(second.luma, 110, delta=2 * self.LEVELS)
        self.assertAlmostEqual(second.diff, 10, delta=self.LEVELS)

    def test_identical_frames_have_no_change(self):
        self.assertLess(self.rows[2].diff, flipbook.REPEAT_DIFF)
        self.assertLess(self.rows[2].cdiff, flipbook.REPEAT_DIFF)

    def test_a_lit_cap_is_how_much_brighter_it_is_than_the_unpressed_caps(self):
        self.assertAlmostEqual(self.rows[3].exc["LMB"], 100, delta=2 * self.LEVELS)
        self.assertAlmostEqual(self.rows[3].exc["RMB"], 0, delta=self.LEVELS)

    def test_the_caption_change_counts_only_inside_the_caption_box(self):
        self.assertAlmostEqual(self.rows[3].cdiff, 10, delta=self.LEVELS)
        self.assertLess(self.rows[4].cdiff, flipbook.REPEAT_DIFF)
        self.assertAlmostEqual(self.rows[1].cdiff, 10, delta=self.LEVELS)
        self.assertGreater(self.rows[4].diff, 1.0)


def series(count, changes):
    base = flipbook.FrameNumbers(100.0, 1.0, {"LMB": 0.0, "RMB": 0.0}, 0.0)
    rows = [base] * count
    for frame, fields in changes.items():
        for index in range(frame, fields.pop("to", frame) + 1):
            rows[index] = rows[index]._replace(**fields)
    return rows


def lit(value, key="LMB"):
    return {"exc": {"LMB": 0.0, "RMB": 0.0, key: value}}


class FlagsTest(unittest.TestCase):
    def kinds(self, flags):
        return [(flag.kind, flag.frame) for flag in flags]

    def test_a_cap_lit_with_no_logged_press_is_flagged_at_its_first_frame(self):
        (flag,) = flipbook.raise_flags(series(30, {10: {"to": 12, **lit(80.0)}}), {})
        self.assertEqual((flag.kind, flag.frame), ("cap", 10))
        self.assertEqual(flag.text, "LMB cap lit at frames 10-12 but the log has no LMB press there")

    def test_a_logged_press_of_that_key_explains_the_lit_cap_and_another_keys_press_does_not(self):
        rows = series(30, {10: {"to": 12, **lit(80.0)}})
        self.assertEqual(flipbook.raise_flags(rows, {"LMB": {9, 10, 11, 12}}), [])
        self.assertEqual(self.kinds(flipbook.raise_flags(rows, {"RMB": {10, 11, 12}})), [("cap", 10)])

    def test_a_cap_at_the_threshold_is_not_lit(self):
        self.assertEqual(flipbook.raise_flags(series(30, {10: lit(flipbook.LIT_EXCESS)}), {}), [])

    def test_two_flashes_one_unlit_frame_apart_are_two_flags_and_both_get_crops(self):
        rows = series(30, {10: {"to": 11, **lit(80.0)}, 13: {"to": 14, **lit(80.0)}})
        flags = flipbook.raise_flags(rows, {})
        self.assertEqual([(flag.kind, flag.frame) for flag in flags], [("cap", 10), ("cap", 13)])
        geometry = flipbook.overlay_geometry(1920, 1080, "showcase")
        crops = flipbook.flag_crops(flags, geometry, 1920, 1080, 30)
        self.assertEqual([crop.frame for crop in crops], [10, 11, 13, 14])

    def test_an_almost_black_run_is_flagged_and_a_quarter_of_the_usual_brightness_is_not(self):
        (flag,) = flipbook.raise_flags(series(30, {20: {"to": 22, "luma": 5.0}}), {})
        self.assertEqual((flag.kind, flag.frame, flag.text), ("dark", 20, "picture almost black at frames 20-22"))
        self.assertEqual(flipbook.raise_flags(series(30, {20: {"luma": 100.0 * flipbook.DARK_FRACTION}}), {}), [])

    def test_three_identical_frames_are_flagged_at_the_frame_before_them_and_two_are_not(self):
        (flag,) = flipbook.raise_flags(series(40, {30: {"to": 34, "diff": 0.0}}), {})
        self.assertEqual((flag.kind, flag.frame), ("still", 29))
        self.assertEqual(flag.text, "picture identical to the frame before for frames 30-34 (5 frames)")
        self.assertEqual(flipbook.raise_flags(series(40, {30: {"to": 31, "diff": 0.0}}), {}), [])
        self.assertEqual(self.kinds(flipbook.raise_flags(series(40, {30: {"to": 32, "diff": 0.0}}), {})), [("still", 29)])

    def test_the_first_frame_never_counts_as_identical_and_only_the_longest_runs_are_flagged(self):
        changes = {0: {"to": 2, "diff": 0.0}}
        for n in range(9):
            changes[10 + 15 * n] = {"to": 10 + 15 * n + 2 + n, "diff": 0.0}
        flags = flipbook.raise_flags(series(160, changes), {})
        self.assertEqual(len(flags), flipbook.STILL_FLAG_MAX)
        self.assertEqual(flags[0].frame, 129)
        self.assertNotIn(9, [flag.frame for flag in flags])
        self.assertNotIn(0, [flag.frame for flag in flags])

    def test_a_caption_that_changes_and_changes_back_is_flagged(self):
        (flag,) = flipbook.raise_flags(series(40, {20: {"to": 21, "cdiff": 9.0}}), {})
        self.assertEqual((flag.kind, flag.frame), ("caption", 20))
        self.assertEqual(flag.text, "caption box changes at frame 20 and changes again at frame 21")

    def test_one_change_of_the_caption_or_three_in_a_row_are_not_flagged(self):
        self.assertEqual(flipbook.raise_flags(series(40, {20: {"cdiff": 9.0}}), {}), [])
        self.assertEqual(flipbook.raise_flags(series(40, {20: {"to": 22, "cdiff": 9.0}}), {}), [])

    def test_a_caption_change_inside_a_black_run_is_not_flagged_again(self):
        rows = series(40, {20: {"to": 22, "luma": 5.0}, 21: {"to": 22, "cdiff": 9.0}})
        self.assertEqual([flag.kind for flag in flipbook.raise_flags(rows, {})], ["dark"])

    def test_the_dark_window_hides_caption_flags_from_the_frame_before_it_to_four_after_and_no_further(self):
        dark = 20
        for first, hidden in ((dark - flipbook.DARK_WINDOW_LEAD, True), (dark - flipbook.DARK_WINDOW_LEAD - 1, False),
                              (dark + flipbook.DARK_WINDOW_TRAIL, True), (dark + flipbook.DARK_WINDOW_TRAIL + 1, False)):
            rows = series(40, {dark: {"luma": 5.0}, first: {"to": first + 1, "cdiff": 9.0}})
            kinds = [flag.kind for flag in flipbook.raise_flags(rows, {})]
            self.assertEqual(kinds, ["dark"] if hidden else ["dark", "caption"], first)


class LoggedFramesTest(unittest.TestCase):
    FRAME_MS = [n * 1000 / 30 for n in range(60)]

    def test_a_pulse_explains_the_frames_it_lights_allowing_for_the_screen_lag_and_the_fade(self):
        bars, _ = flipbook.input_timeline([tick(self.FRAME_MS[10], 1, press=["key.mouse.left"],
                                                release=["key.mouse.left"])])
        first = 10 + flipbook.SCREEN_LAG_FRAMES - flipbook.LOG_LEAD_FRAMES
        last = 10 + flipbook.SCREEN_LAG_FRAMES + flipbook.LOG_TRAIL_FRAMES
        self.assertEqual(flipbook.logged_frames(bars, self.FRAME_MS), {"LMB": set(range(first, last + 1)), "RMB": set()})

    def test_a_held_key_explains_every_frame_it_is_down(self):
        bars, _ = flipbook.input_timeline([tick(self.FRAME_MS[10], 1, down=["key.mouse.right"], press=["key.mouse.right"]),
                                           tick(self.FRAME_MS[20], 2, release=["key.mouse.right"])])
        frames = flipbook.logged_frames(bars, self.FRAME_MS)["RMB"]
        self.assertTrue(set(range(10 + flipbook.SCREEN_LAG_FRAMES, 20 + flipbook.SCREEN_LAG_FRAMES)) <= frames)
        self.assertNotIn(9 + flipbook.SCREEN_LAG_FRAMES - flipbook.LOG_LEAD_FRAMES, frames)

    def test_presses_queued_in_one_tick_wait_for_the_cap_to_fade_so_the_second_is_explained_later(self):
        key = "key.mouse.left"
        bars, _ = flipbook.input_timeline([tick(self.FRAME_MS[10], 1, press=[key, key], release=[key, key])])
        fade = math.ceil(flipbook.OVERLAY_TRANSITION_MS * 30 / 1000)
        shown = 10 + flipbook.SCREEN_LAG_FRAMES
        second = shown + fade + 1
        self.assertEqual(flipbook.logged_frames(bars, self.FRAME_MS)["LMB"],
                         set(range(shown - flipbook.LOG_LEAD_FRAMES, second + flipbook.LOG_TRAIL_FRAMES + 1)))

    def test_a_press_released_long_before_the_film_does_not_explain_a_flash_at_its_start(self):
        film_ms = [1000 + ms for ms in self.FRAME_MS]
        bars, _ = flipbook.input_timeline([tick(0, 1, press=["key.mouse.left"], release=["key.mouse.left"])])
        logged = flipbook.logged_frames(bars, film_ms)
        self.assertEqual(logged["LMB"], set())
        (flag,) = flipbook.raise_flags(series(30, {0: {"to": 1, **lit(80.0)}}), logged)
        self.assertEqual((flag.kind, flag.frame), ("cap", 0))

    def test_a_press_released_one_frame_before_the_film_still_explains_the_fade_at_its_start(self):
        film_ms = [1000 + ms for ms in self.FRAME_MS]
        bars, _ = flipbook.input_timeline([tick(film_ms[0] - 1000 / 30, 1, press=["key.mouse.left"],
                                                release=["key.mouse.left"])])
        self.assertIn(0, flipbook.logged_frames(bars, film_ms)["LMB"])

    def test_a_keyboard_that_steps_aside_explains_what_the_menu_shows_in_its_corner(self):
        def goes(index, spot):
            return {"event": "keyboard", "time_millis": self.FRAME_MS[index], "text": spot}
        away = flipbook.keyboard_away([goes(2, "middle"), goes(4, "other corner"), goes(6, "corner"), goes(9, "middle")])
        self.assertEqual(away, [(self.FRAME_MS[2], self.FRAME_MS[6]), (self.FRAME_MS[9], math.inf)])
        self.assertEqual(flipbook.logged_frames({}, self.FRAME_MS, away[:1])["LMB"], {2, 3, 4, 5, 6})

    def test_a_press_after_the_film_ends_explains_no_frame(self):
        bars, _ = flipbook.input_timeline([tick(self.FRAME_MS[-1] + 5000, 1, press=["key.mouse.left"],
                                                release=["key.mouse.left"])])
        self.assertEqual(flipbook.logged_frames(bars, self.FRAME_MS)["LMB"], set())


class CropsAndTextTest(unittest.TestCase):
    def setUp(self):
        self.geometry = flipbook.overlay_geometry(1920, 1080, "showcase")

    def crops(self, kind, frame, count=60):
        return flipbook.flag_crops([flipbook.Flag(kind, frame, "text", "LMB")], self.geometry, 1920, 1080, count)

    def test_a_cap_flag_has_the_cap_at_its_first_two_frames_zoomed(self):
        crops = self.crops("cap", 12)
        self.assertEqual([c.name for c in crops], ["crops/f00012-cap-LMB.png", "crops/f00013-cap-LMB.png"])
        self.assertEqual([c.frame for c in crops], [12, 13])
        margin = flipbook.CROP_MARGIN
        self.assertIn(f"crop={56 + 2 * margin}:{27 + 2 * margin}:{1730 - margin}:{793 - margin}", crops[0].filter)
        self.assertIn(f"scale=iw*{flipbook.CAP_ZOOM}", crops[0].filter)

    def test_a_caption_flag_has_the_box_at_the_frame_before_it_and_the_one_after(self):
        crops = self.crops("caption", 20)
        self.assertEqual([c.frame for c in crops], [19, 20, 21])
        self.assertIn("crop=858:150:1047:15", crops[0].filter)

    def test_a_dark_or_still_flag_has_the_whole_frame_at_the_width_of_the_numbers(self):
        for kind in ("dark", "still"):
            (crop,) = self.crops(kind, 40)
            self.assertEqual((crop.name, crop.frame), ("crops/f00040-frame.png", 40))
            self.assertIn(f"scale={flipbook.G_WIDTH}:-2", crop.filter)

    def test_a_crop_beyond_the_film_is_left_out(self):
        self.assertEqual([c.frame for c in self.crops("cap", 59)], [59])
        self.assertEqual([c.frame for c in self.crops("caption", 0)], [0, 1])

    def test_the_frame_table_has_a_row_for_every_frame_with_the_numbers_scaled_for_reading(self):
        rows = [flipbook.FrameNumbers(100.4, 0.26, {"LMB": 80.4, "RMB": -3.0}, 0.94)] * 2
        self.assertEqual(flipbook.frames_tsv(rows).splitlines(), ["f\tluma\tchg\tLMB\tRMB\tcap", "0\t100\t3\t80\t0\t9",
                                                                  "1\t100\t3\t80\t0\t9"])


@unittest.skipUnless(shutil.which("ffmpeg") and shutil.which("ffprobe"), "needs ffmpeg and ffprobe")
class FrameNumbersFilmTest(unittest.TestCase):
    """A 1080p film with one fault of each kind, through the real scale, crop and decode path."""
    START_MS = 4_000_000
    FRAMES = 60

    @classmethod
    def setUpClass(cls):
        cls.dir = Path(tempfile.mkdtemp())
        geometry = flipbook.overlay_geometry(1920, 1080, "showcase")
        layout = flipbook.g_layout(geometry, 1920, 1080)
        patch = dict(layout.patches)["LMB"]
        lit = "drawbox=x={}:y={}:w={}:h={}:color=white:t=fill:enable='{}'".format(*patch, "between(n,10,11)+between(n,30,31)")
        black = "drawbox=x=0:y=0:w=iw:h=ih:color=black:t=fill:enable='between(n,40,42)'"
        box = geometry.caption
        caption = f"drawbox=x={box[0] + 100}:y={box[1] + 10}:w=600:h=80:color=white:t=fill:enable='eq(n,20)'"
        graph = ("color=c=gray:s=1920x1080:r=30:d=2[bg];color=c=white:s=100x100:r=30[bar];"
                 "[bg][bar]overlay=x='if(between(t,49.5/30,54.5/30),980,20*floor(t*30+0.5))':y=400:eval=frame,"
                 f"{lit},{black},{caption},format=yuv420p")
        video = cls.dir / "film.mp4"
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", graph, "-frames:v", str(cls.FRAMES), "-c:v",
                        "libx264", "-crf", "12", str(video)], check=True)
        frame_ms = 1000 / 30
        events = [tick(cls.START_MS + frame_ms * n, n) for n in range(cls.FRAMES)]
        events.append(tick(cls.START_MS + frame_ms * 30, 100, press=["key.mouse.left"], release=["key.mouse.left"]))
        events.sort(key=lambda e: e["time_millis"])
        (cls.dir / "film.events.jsonl").write_text("".join(json.dumps(e) + "\n" for e in events), encoding="utf-8")
        (cls.dir / "film.json").write_text(json.dumps({"profile": "showcase",
                                                       "boundaries": {"selectedStartEpochSeconds": cls.START_MS / 1000}}))
        with contextlib.redirect_stdout(io.StringIO()):
            flipbook.main([str(video), str(cls.dir / "film.events.jsonl"), str(cls.dir / "film.json")])
        cls.out = cls.dir / "film.flipbook"
        cls.flags = (cls.out / "flags.md").read_text(encoding="utf-8")

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.dir)

    def test_a_lit_cap_with_no_press_in_the_log_is_flagged_and_one_with_a_press_is_not(self):
        self.assertIn("LMB cap lit at frames 10-11 but the log has no LMB press there", self.flags)
        self.assertNotIn("frames 30-31", self.flags)

    def test_a_black_run_a_still_run_and_a_caption_blink_are_flagged(self):
        self.assertIn("picture almost black at frames 40-42", self.flags)
        self.assertIn("picture identical to the frame before for frames 50-54 (5 frames)", self.flags)
        self.assertIn("caption box changes at frame 20 and changes again at frame 21", self.flags)

    def test_the_frame_table_has_a_row_for_every_frame(self):
        lines = (self.out / "frames.tsv").read_text(encoding="utf-8").splitlines()
        self.assertEqual(len(lines), 1 + self.FRAMES)
        self.assertEqual(lines[0], "f\tluma\tchg\tLMB\tRMB\tcap")

    def test_every_flagged_frame_has_a_crop_named_in_the_flag_list(self):
        for name in ("crops/f00010-cap-LMB.png", "crops/f00040-frame.png", "crops/f00020-caption.png"):
            self.assertTrue((self.out / name).is_file(), name)
            self.assertIn(name, self.flags)


FRAME_MS = 1000.0 / 30


def numbers(diffs):
    """FrameNumbers rows whose mean change from the frame before is each of `diffs`."""
    return [flipbook.FrameNumbers(100.0, d, {"LMB": 0, "RMB": 0}, 0.0) for d in diffs]


class FrozenFilmTest(unittest.TestCase):
    """A film with 30 identical frames inside its only stage, run through the whole flipbook."""
    START_MS = 1_000_000
    FRAME_MS = 1000 / 30
    FRAMES = 70
    FROZEN_FIRST = 10
    FROZEN_LAST = 39
    TAIL_FRAMES = 8

    @classmethod
    def setUpClass(cls):
        cls.dir = Path(tempfile.mkdtemp())
        video = cls.dir / "film.mp4"
        fill = "drawbox=x=0:y=0:w=iw:h=ih:t=fill:color={}:enable='{}'"
        changing = f"(lt(n,{cls.FROZEN_FIRST})+gt(n,{cls.FROZEN_LAST}))"
        graph = ",".join([f"color=c=red:s=320x180:r=30:d={cls.FRAMES / 30}",
                          fill.format("blue", f"between(n,{cls.FROZEN_FIRST},{cls.FROZEN_LAST})"),
                          fill.format("white", f"{changing}*eq(mod(n,2),0)"),
                          fill.format("black", f"{changing}*eq(mod(n,2),1)"), "format=yuv420p"])
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i", graph, "-c:v", "libx264", "-crf", "12",
                        str(video)], check=True)
        cls.video = video

    @classmethod
    def tearDownClass(cls):
        shutil.rmtree(cls.dir)

    def run_flipbook(self, name, extra_events=()):
        end_ms = self.START_MS + (self.FRAMES - self.TAIL_FRAMES) * self.FRAME_MS
        events = [{"tick": 0, "client_tick": 0, "time_millis": self.START_MS, "event": "manifest"},
                  {"tick": 0, "client_tick": 1, "time_millis": self.START_MS, "event": "stage_start", "stage_id": "a"},
                  {"tick": 0, "client_tick": 1, "time_millis": end_ms, "event": "stage_end", "stage_id": "a"}]
        events += [tick(self.START_MS + 50 * n, n) for n in range(40)]
        events += list(extra_events)
        events.sort(key=lambda e: e["time_millis"])
        (self.dir / f"{name}.events.jsonl").write_text("".join(json.dumps(e) + "\n" for e in events), encoding="utf-8")
        (self.dir / f"{name}.json").write_text(
            json.dumps({"boundaries": {"selectedStartEpochSeconds": self.START_MS / 1000}}))
        with contextlib.redirect_stdout(io.StringIO()) as printed:
            status = flipbook.main([str(self.video), str(self.dir / f"{name}.events.jsonl"),
                                    str(self.dir / f"{name}.json"), "--out", str(self.dir / f"{name}.flipbook")])
        return status, printed.getvalue(), (self.dir / f"{name}.flipbook" / "flags.md").read_text(encoding="utf-8")

    def test_thirty_identical_frames_in_a_stage_with_no_hold_fail_r3_naming_the_stage_and_the_frames(self):
        status, printed, flags = self.run_flipbook("nohold")

        self.assertEqual(status, flipbook.RULE_FAILURE_STATUS)
        expected = (f"R3 FAIL stage a: frames {self.FROZEN_FIRST}-{self.FROZEN_LAST} identical (30 frames, limit "
                    f"{flipbook.MAX_FROZEN_FRAMES}), not covered by a declared hold")
        self.assertIn(expected, printed)
        self.assertIn(expected, flags)

    def test_typed_letters_break_up_a_frozen_run_but_do_not_excuse_a_pause(self):
        letters = [{"event": "typed", "text": letter, "time_millis": self.START_MS + frame * self.FRAME_MS}
                   for letter, frame in zip("hi", (20, 30))]

        status, printed, _ = self.run_flipbook("typing", letters)
        self.assertEqual(status, 0, printed)

        status, _, flags = self.run_flipbook("paused", letters[:1])
        self.assertEqual(status, flipbook.RULE_FAILURE_STATUS)
        self.assertIn("R3 FAIL stage a: frames 20-39 identical", flags)

    def test_the_same_film_passes_when_the_stage_declares_a_hold_over_the_frames(self):
        hold = [{"tick": 0, "client_tick": 1, "time_millis": self.START_MS + self.FROZEN_FIRST * self.FRAME_MS,
                 "event": "hold_start", "ticks": 20},
                {"tick": 0, "client_tick": 1, "time_millis": self.START_MS + (self.FROZEN_LAST + 1) * self.FRAME_MS,
                 "event": "hold_end", "ticks": 20}]

        status, printed, flags = self.run_flipbook("hold", hold)

        self.assertEqual(status, 0, printed)
        self.assertIn("R2 and R3 pass.", flags)

    def run_caption_only_flipbook(self, name, extra_events=()):
        """The same video from a film with no stage lines: one caption on screen from its first frame to its last tick."""
        end_ms = self.START_MS + (self.FRAMES - self.TAIL_FRAMES) * self.FRAME_MS
        events = [{"tick": 0, "client_tick": 0, "time_millis": self.START_MS, "event": "manifest"}]
        events += [tick(self.START_MS + 50 * n, n, caption="Spawn | A command") for n in range(40)]
        events.append(tick(end_ms, 40))
        events += list(extra_events)
        events.sort(key=lambda e: e["time_millis"])
        (self.dir / f"{name}.events.jsonl").write_text("".join(json.dumps(e) + "\n" for e in events), encoding="utf-8")
        (self.dir / f"{name}.json").write_text(
            json.dumps({"boundaries": {"selectedStartEpochSeconds": self.START_MS / 1000}}))
        with contextlib.redirect_stdout(io.StringIO()) as printed:
            status = flipbook.main([str(self.video), str(self.dir / f"{name}.events.jsonl"),
                                    str(self.dir / f"{name}.json"), "--out", str(self.dir / f"{name}.flipbook")])
        return status, printed.getvalue()

    def test_a_film_with_no_stage_lines_fails_r3_in_its_caption_span_naming_the_caption(self):
        status, printed = self.run_caption_only_flipbook("captionsfrozen")

        self.assertEqual(status, flipbook.RULE_FAILURE_STATUS, printed)
        self.assertIn("R3 FAIL stage Spawn | A command: frames", printed)

    def test_a_film_with_no_stage_lines_passes_when_its_caption_span_declares_the_hold(self):
        hold = [{"tick": 0, "client_tick": 1, "time_millis": self.START_MS + self.FROZEN_FIRST * self.FRAME_MS,
                 "event": "hold_start"},
                {"tick": 0, "client_tick": 1, "time_millis": self.START_MS + (self.FROZEN_LAST + 1) * self.FRAME_MS,
                 "event": "hold_end", "ticks": 20}]

        status, printed = self.run_caption_only_flipbook("captionshold", hold)

        self.assertEqual(status, 0, printed)

    def test_a_caption_only_film_whose_last_span_ends_after_the_video_fails_r2_naming_the_span(self):
        video_end_ms = self.START_MS + self.FRAMES * self.FRAME_MS
        persisted = [span("Spawn | A command", self.START_MS, video_end_ms + 5 * self.FRAME_MS)]

        status, printed = self.run_caption_only_flipbook("captionsunfinished", persisted)

        self.assertEqual(status, flipbook.RULE_FAILURE_STATUS, printed)
        self.assertIn("R2 FAIL stage Spawn | A command", printed)

    def test_a_caption_only_film_whose_spans_end_inside_the_video_passes_r2(self):
        hold = [{"tick": 0, "client_tick": 1, "time_millis": self.START_MS + self.FROZEN_FIRST * self.FRAME_MS,
                 "event": "hold_start"},
                {"tick": 0, "client_tick": 1, "time_millis": self.START_MS + (self.FROZEN_LAST + 1) * self.FRAME_MS,
                 "event": "hold_end", "ticks": 20}]
        persisted = [span("Spawn | A command", self.START_MS, self.START_MS + 40 * self.FRAME_MS)]

        status, printed = self.run_caption_only_flipbook("captionsfinished", hold + persisted)

        self.assertEqual(status, 0, printed)


class CaptionSpanTest(unittest.TestCase):
    def test_a_log_with_no_stage_lines_is_cut_into_one_span_per_caption(self):
        events = [tick(0, 0, caption="A"), tick(50, 1, caption="A"), tick(100, 2, caption="B"), tick(150, 3, caption="B"),
                  tick(200, 4)]

        self.assertEqual(flipbook.caption_spans_from(events), [flipbook.Stage("A", 0, 100), flipbook.Stage("B", 100, 200)])

    def test_a_tick_with_no_caption_ends_the_span_before_it(self):
        events = [tick(0, 0, caption="A"), tick(50, 1), tick(100, 2, caption="A")]

        self.assertEqual(flipbook.caption_spans_from(events), [flipbook.Stage("A", 0, 50), flipbook.Stage("A", 100, 100)])

    def test_a_long_caption_names_its_span_by_its_first_characters(self):
        events = [tick(0, 0, caption="x" * 200)]

        self.assertEqual(len(flipbook.caption_spans_from(events)[0].id), flipbook.SPAN_NAME_CHARS)

    def test_a_log_with_stage_lines_has_stages_and_no_caption_spans(self):
        events = [{"tick": 0, "client_tick": 1, "time_millis": 0, "event": "stage_start", "stage_id": "a"},
                  {"tick": 0, "client_tick": 1, "time_millis": 100, "event": "stage_end", "stage_id": "a"},
                  tick(0, 0, caption="A")]

        self.assertEqual(flipbook.film_stages_from(events), [flipbook.Stage("a", 0, 100)])

    def test_a_log_with_span_lines_and_no_stage_lines_has_those_spans_not_the_caption_inference(self):
        events = [span("A", 0, 100), span("A", 200, 300), tick(0, 0, caption="B"), tick(50, 1)]

        self.assertEqual(flipbook.film_stages_from(events), [flipbook.Stage("A", 0, 100), flipbook.Stage("A", 200, 300)])

    def test_a_caption_span_open_at_the_end_of_the_log_is_a_stage_to_the_last_tick(self):
        events = [span_start("A", 0), span("A", 0, 100), span_start("B", 100), tick(120, 1), tick(180, 2)]

        self.assertEqual(flipbook.film_stages_from(events), [flipbook.Stage("A", 0, 100), flipbook.Stage("B", 100, 180)])

    def test_spans_that_open_and_close_are_not_repeated_as_open_ones(self):
        events = [span_start("A", 0), span("A", 0, 100), span_start("A", 100), span("A", 100, 200), tick(200, 1)]

        self.assertEqual(flipbook.film_stages_from(events), [flipbook.Stage("A", 0, 100), flipbook.Stage("A", 100, 200)])

    def test_a_log_with_no_stage_or_span_lines_falls_back_to_the_caption_inference(self):
        events = [tick(0, 0, caption="A"), tick(50, 1)]

        self.assertEqual(flipbook.stages_from(events), [])
        self.assertEqual(flipbook.film_stages_from(events), flipbook.caption_spans_from(events))

    def test_marked_stages_win_over_span_lines(self):
        events = [{"tick": 0, "client_tick": 1, "time_millis": 0, "event": "stage_start", "stage_id": "a"},
                  {"tick": 0, "client_tick": 1, "time_millis": 100, "event": "stage_end", "stage_id": "a"},
                  span("A", 0, 100)]

        self.assertEqual(flipbook.film_stages_from(events), [flipbook.Stage("a", 0, 100)])


class FrozenRunTest(unittest.TestCase):
    STAGES = [flipbook.Stage("a", 0, 100 * FRAME_MS)]

    def check(self, diffs, stages=None, holds=(), frames=None, cursor=()):
        rows = numbers(diffs)
        frame_ms = [i * FRAME_MS for i in range(len(rows))]
        segments = flipbook.segments_from(stages or self.STAGES)
        return flipbook.frozen_failures(rows, segments, flipbook.segment_of_frames(frame_ms, segments), frame_ms,
                                        list(holds), flipbook.unseen_cursor_moves(cursor))

    @staticmethod
    def cursor(step, first=0, last=60):
        return [{"event": "cursor", "time_millis": i * FRAME_MS, "x": step * min(max(i, first), last), "y": 0.0}
                for i in range(100)]

    def test_a_cursor_that_creeps_through_an_identical_run_is_not_frozen(self):
        self.assertEqual(self.check(self.run_of(30), cursor=self.cursor(1.5)), [])

    def test_the_cursor_is_rounded_to_a_pixel_as_the_game_draws_it(self):
        self.assertEqual(flipbook.drawn_pixel({"x": 2.5, "y": 3.5}), (3, 4))

    def test_a_cursor_that_rests_too_long_or_jumps_unseen_is_still_frozen(self):
        self.assertEqual(len(self.check(self.run_of(30), cursor=self.cursor(0.0))), 1)
        self.assertEqual(len(self.check(self.run_of(30), cursor=self.cursor(1.5, last=20))), 1)
        self.assertEqual(len(self.check(self.run_of(30), cursor=self.cursor(20.0))), 1)

    def run_of(self, length, before=10, after=5):
        """A film that changes every frame, except for `length` identical frames starting at frame `before`."""
        return [1.0] * before + [1.0] + [0.0] * (length - 1) + [1.0] * after

    def test_a_still_run_of_thirty_frames_with_no_hold_fails_naming_the_rule_the_stage_and_the_frames(self):
        failures = self.check(self.run_of(30))
        self.assertEqual(failures, ["R3 FAIL stage a: frames 10-39 identical (30 frames, limit "
                                    f"{flipbook.MAX_FROZEN_FRAMES}), not covered by a declared hold"])

    def test_a_run_of_the_limit_passes_and_one_more_frame_fails(self):
        self.assertEqual(self.check(self.run_of(flipbook.MAX_FROZEN_FRAMES)), [])
        self.assertEqual(len(self.check(self.run_of(flipbook.MAX_FROZEN_FRAMES + 1))), 1)

    def test_a_run_inside_a_declared_hold_passes(self):
        hold = (10 * FRAME_MS, 40 * FRAME_MS)
        self.assertEqual(self.check(self.run_of(30), holds=[hold]), [])

    def test_a_hold_excuses_its_slack_frames_and_no_more(self):
        hold = (12 * FRAME_MS, 30 * FRAME_MS)
        self.assertEqual(self.check(self.run_of(30), holds=[hold]), [])
        short = (12 * FRAME_MS, 20 * FRAME_MS)
        failures = self.check(self.run_of(30), holds=[short])
        self.assertEqual(len(failures), 1)
        self.assertEqual(failures, ["R3 FAIL stage a: frames 23-39 identical (17 frames, limit "
                                    f"{flipbook.MAX_FROZEN_FRAMES}), not covered by a declared hold"])

    def test_a_run_between_stages_is_not_judged(self):
        stages = [flipbook.Stage("a", 0, 5 * FRAME_MS), flipbook.Stage("b", 80 * FRAME_MS, 100 * FRAME_MS)]
        self.assertEqual(self.check(self.run_of(30), stages=stages), [])

    def test_only_the_part_of_a_run_inside_a_stage_counts(self):
        stages = [flipbook.Stage("a", 0, (10 + flipbook.MAX_FROZEN_FRAMES) * FRAME_MS)]
        self.assertEqual(self.check(self.run_of(40), stages=stages), [])

    def test_a_film_that_always_changes_passes(self):
        self.assertEqual(self.check([1.0] * 60), [])

    def test_holds_pair_each_start_with_the_next_end(self):
        events = [{"event": "hold_start", "time_millis": 10, "ticks": 20}, {"event": "hold_end", "time_millis": 1010},
                  {"event": "hold_start", "time_millis": 2000, "ticks": 5}, {"event": "hold_end", "time_millis": 2250}]
        self.assertEqual(flipbook.holds_from(events), [(10, 1010), (2000, 2250)])


class StageTailTest(unittest.TestCase):
    def check(self, stages, frame_count):
        frame_ms = [i * FRAME_MS for i in range(frame_count)]
        return flipbook.unfinished_failures(stages, frame_ms, FRAME_MS)

    def test_a_film_that_ends_before_the_last_end_marker_and_its_tail_fails_naming_the_stage(self):
        stages = [flipbook.Stage("first", 0, 500), flipbook.Stage("last", 600, 1000)]
        failures = self.check(stages, 30)
        self.assertEqual(len(failures), 1)
        self.assertTrue(failures[0].startswith("R2 FAIL stage last: the film ends"), failures[0])

    def test_a_film_that_ends_before_the_marker_says_how_long_before(self):
        stages = [flipbook.Stage("last", 600, 2000)]
        failures = self.check(stages, 30)
        self.assertIn("1.00 s before its end marker", failures[0])

    def test_a_film_that_ends_after_the_marker_but_short_of_the_tail_says_how_long_after(self):
        stages = [flipbook.Stage("last", 600, 1000)]
        failures = self.check(stages, 33)
        self.assertIn("0.10 s after its end marker", failures[0])

    def test_a_film_that_holds_every_stage_through_its_tail_passes(self):
        stages = [flipbook.Stage("first", 0, 500), flipbook.Stage("last", 600, 1000)]
        self.assertEqual(self.check(stages, 50), [])

    def test_the_tail_is_kept_after_the_end_marker(self):
        stages = [flipbook.Stage("last", 0, 1000)]
        film_end = 1000 + FRAME_MS
        frames = int(film_end / FRAME_MS)
        self.assertEqual(len(self.check(stages, frames)), 1, "no room for the tail")
        self.assertEqual(self.check(stages, frames + math.ceil(flipbook.STAGE_TAIL_MS / FRAME_MS)), [])


if __name__ == "__main__":
    unittest.main()
