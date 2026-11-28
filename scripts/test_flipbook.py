from __future__ import annotations

import contextlib
import io
import json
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
        data = bytearray(100)
        for pixels, value in changes.items():
            first, count = (int(part) for part in pixels[1:].split("_"))
            data[first:first + count] = bytes([value]) * count
        return bytes(data)

    def run_classify(self, frames, segment_of=None):
        return flipbook.classify(frames, segment_of or [0] * len(frames), self.DELTA, self.MIN_CHANGED)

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

    def test_a_pulse_in_the_last_pixels_of_a_cell_stays_inside_the_cell(self):
        bars, marks = flipbook.input_timeline([tick(99, 1, press=[KEY], release=[KEY])])
        strip = flipbook.strip_layout([CELL], bars, marks, [KEY])
        for box in strip.boxes:
            if box.kind != flipbook.GRID:
                self.assertLessEqual(box.x + box.w, flipbook.TILE_WIDTH)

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
        self.assertEqual([label.text for label in strip.labels], ["no input in this stretch"])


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


if __name__ == "__main__":
    unittest.main()
