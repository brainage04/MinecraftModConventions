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

KEY = "key.mouse.left"
CELL = (0, 100)


def tick(t, tick_number, down=(), press=(), release=(), press_while_down=()):
    line = {"tick": tick_number, "client_tick": tick_number, "time_millis": t, "event": "tick", "down": list(down)}
    for name, value in (("press", press), ("release", release), ("press_while_down", press_while_down)):
        if value:
            line[name] = list(value)
    return line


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
            data[3 * first:3 * (first + count)] = bytes([value]) * (3 * count)
        return bytes(data)

    def run_classify(self, frames, segment_of=None):
        return flipbook.classify(frames, segment_of or [0] * len(frames), self.DELTA, self.MIN_CHANGED)

    def test_a_change_in_one_colour_channel_counts_the_pixel_once(self):
        base = bytearray(self.frame())
        other = bytearray(base)
        for pixel in range(5):
            other[3 * pixel + 2] = 50
        other[3] = 40
        other[4] = 40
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

    def test_a_stage_with_21_drawn_frames_makes_two_images_and_the_other_one(self):
        self.assertEqual(self.exit, 0)
        self.assertEqual(sorted(p.name for p in self.out.glob("*.png")),
                         ["01-a.png", "02-b-1of2.png", "02-b-2of2.png"])

    def test_images_are_five_tiles_wide_with_a_strip_under_every_row(self):
        tile_height = 216
        self.assertEqual(self.png_size("01-a.png"), (5 * flipbook.TILE_WIDTH, tile_height + flipbook.LANE_HEIGHT))
        self.assertEqual(self.png_size("02-b-1of2.png"),
                         (5 * flipbook.TILE_WIDTH, 4 * (tile_height + flipbook.LANE_HEIGHT)))
        self.assertEqual(self.png_size("02-b-2of2.png"), (5 * flipbook.TILE_WIDTH, tile_height + flipbook.LANE_HEIGHT))

    def test_the_index_lists_the_repeats_and_the_press_while_down(self):
        index = (self.out / "index.md").read_text(encoding="utf-8")
        self.assertIn("Repeats: 1-9 (of 0), 11-14 (of 10).", index)
        self.assertIn("Repeats: 16-19 (of 15).", index)
        self.assertIn("- key.mouse.left at tick 101 (client tick 101), frame 21: 02-b-1of2.png", index)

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
        width, height, pts = flipbook.probe(str(video))
        analysis_height = round(flipbook.ANALYSIS_WIDTH * height / width)
        frames = list(flipbook.analysis_frames(str(video), flipbook.ANALYSIS_WIDTH, analysis_height))
        self.assertEqual(len(frames), 3)
        return [d.kept for d in flipbook.classify(frames, [0, 0, 0])]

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

    def test_a_directory_with_other_files_and_no_manifest_is_refused_and_keeps_them(self):
        (self.dir / "screenshot.png").write_bytes(b"x")
        with self.assertRaises(SystemExit):
            flipbook.prepare_out_dir(self.dir)
        self.assertTrue((self.dir / "screenshot.png").exists())

    def test_a_rerun_removes_the_files_the_manifest_lists_and_no_other_png(self):
        out = self.dir / "film.flipbook"
        flipbook.prepare_out_dir(out)
        (out / "01-a.png").write_bytes(b"x")
        flipbook.write_manifest(out, ["01-a.png"])
        (out / "screenshot.png").write_bytes(b"x")
        flipbook.prepare_out_dir(out)
        self.assertFalse((out / "01-a.png").exists())
        self.assertTrue((out / "screenshot.png").exists())

    def test_an_empty_or_missing_directory_is_fine(self):
        flipbook.prepare_out_dir(self.dir)
        flipbook.prepare_out_dir(self.dir / "new")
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
    IMAGES = [{"file": "01-a.png", "start_ms": 0, "end_ms": 100}]
    FRAME_MS = [0, 33, 66, 99]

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


if __name__ == "__main__":
    unittest.main()
