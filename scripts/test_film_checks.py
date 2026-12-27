import contextlib
import io
import json
import math
import subprocess
import tempfile
import unittest
from fractions import Fraction
from pathlib import Path
from unittest import mock

import device_under_test  # noqa: F401  sets the card the tests run on
import film_checks
import flipbook

FPS = Fraction(60)


MILLIS = 1000 / 60


def views(yaws, start=0.0):
    return [{"event": "view", "client_tick": 100 + frame // 3, "time_millis": int(start + frame * MILLIS), "yaw": yaw,
             "pitch": 0.0} for frame, yaw in enumerate(yaws)]


def clip(first, last, source):
    return {"stage": "ride", "startFrame": first, "endFrameExclusive": last, "sourceStartMillis": source}


def eased(degrees, ticks):
    """A turn as the game shows it: eased from tick to tick and blended evenly over the frames between."""
    at = [degrees * (tick / ticks) ** 2 * (3 - 2 * tick / ticks) for tick in range(ticks + 1)]
    return [at[tick] + (at[tick + 1] - at[tick]) * frame / 3 for tick in range(ticks) for frame in range(3)]


def failures(events, *clips):
    return film_checks.turn_failures(events, list(clips), FPS)


def motion_failures(changes, events, stages, fps, plain=()):
    return film_checks.motion_failures(changes, [frame in plain for frame in range(len(changes))], events, stages, fps)


class MotionTest(unittest.TestCase):
    def test_tick_motion_in_a_half_second_shot_with_a_still_camera(self):
        shots = [clip(0, 12, 0), clip(12, 42, 1000)]
        still = views([0] * 30, 1000)
        smooth = [1.8] * 12 + [80] + [1.7] * 29
        self.assertEqual([], motion_failures(smooth, still, shots, FPS))
        stepped = smooth[:12] + [0, 0.01, 0.02] + [4, 0.01, 0.02] * 9
        self.assertEqual(["R19 FAIL the picture moves every 3 frames at 0.200 s"],
                         motion_failures(stepped, still, shots, FPS))
        self.assertEqual([], motion_failures(stepped, still, shots[:1] + [clip(12, 27, 1000), clip(27, 42, 2000)], FPS))

    def test_tick_motion_between_two_rests_can_start_mid_window(self):
        changes = [0] * 65 + [4, 0.01, 0.02] * 15 + [0] * 70
        self.assertIn("every 3 frames", motion_failures(changes, views([0] * 180), [clip(0, 180, 0)], FPS)[0])

    def test_a_short_pan_must_not_freeze(self):
        pan, shot = views(range(30)), [clip(0, 30, 0)]
        self.assertEqual([], motion_failures([0] + [1.8] * 29, pan, shot, FPS))
        self.assertIn("repeated picture during motion at frame 1", motion_failures([0] * 30, pan, shot, FPS)[0])

    def test_motion_just_before_the_cut_checks_the_last_picture(self):
        shot = [clip(0, 2, 0)]
        turning = views([0, 1])
        turning[-1]["time_millis"] = 32
        self.assertEqual([], motion_failures([0, 4], turning, shot, FPS))
        self.assertIn("frame 1", motion_failures([0, 0], turning, shot, FPS)[0])
        cut = shot + [clip(2, 4, 1000)]
        self.assertEqual([], motion_failures([0, 4, 0, 4], turning, cut, FPS))
        self.assertIn("frame 1", motion_failures([0, 0, 4, 4], turning, cut, FPS)[0])

    def test_subpixel_turn_across_the_yaw_seam_allows_a_repeated_picture(self):
        shot = [clip(0, 2, 0)]
        for yaw in (-179.99, 180.01):
            self.assertEqual([], motion_failures([0, 0], views([179.99, yaw]), shot, FPS))
        self.assertIn("frame 1", motion_failures([0, 0], views([179, -179]), shot, FPS)[0])

    def test_per_tick_free_camera_and_an_intentionally_static_picture(self):
        def stepped(changes, moving=True):
            events = views([0] * len(changes))
            events[30]["travel"] = moving
            return motion_failures(changes, events, [clip(0, len(changes), 0)], FPS)

        per_tick = [1.94, 0.04, 0.13, 1.90, 0.02, 0.25] * 10
        self.assertIn("every 3 frames", stepped(per_tick)[0])
        self.assertEqual([], stepped(per_tick, moving=False), "fire in front of a still camera")
        self.assertEqual([], stepped([0.0] * 60, moving=False))
        water = [0.9, 0.01, 0.0, 0.02, 0.0, 0.01]
        self.assertEqual([], stepped(water * 10))
        self.assertEqual([], stepped([1.9, 1.7, 1.8] * 20))

    def test_the_camera_moves_when_it_turns_or_travels(self):
        shot = [clip(0, 4, 0)]
        self.assertEqual(film_checks.camera_moves(views([0, 0, 0, 0]), shot, FPS), set())
        self.assertEqual(film_checks.camera_moves(views([0, 0, 5, 5]), shot, FPS), {2})
        self.assertEqual(len(film_checks.camera_moves([dict(v, travel=True) for v in views([0, 0, 0, 0])], shot, FPS)), 3)
        turned = views([0, 0, 90, 90])
        teleport = dict(event="tick", time_millis=0, client_tick=turned[2]["client_tick"], moved=15.0)
        self.assertEqual(film_checks.camera_moves([*turned, teleport], shot, FPS), set())

    def test_a_stuttering_camera_and_a_walking_player_fail_but_a_still_shot_and_a_cut_do_not(self):
        changes = [0, 0.01, 0.02, 4, 0.01, 0.02, 4]
        still = views([0] * len(changes))
        shot = [clip(0, len(changes), 0)]
        self.assertEqual([], motion_failures(changes, still, shot, FPS))
        for events in (views([0, 0, 0, 1, 1, 1, 2]), [dict(v, travel=True) for v in still],
                       still + [dict(event="tick", time_millis=0, client_tick=99, moved=0.2)]):
            self.assertIn("repeated picture", motion_failures(changes, events, shot, FPS)[0])
            self.assertEqual([], motion_failures([0] + [4] * 6, events, shot, FPS))
        jump = dict(event="tick", time_millis=0, client_tick=still[0]["client_tick"], moved=15.0)
        for travelling, passes in (((3, 6), True), ((3, 5, 6), False)):
            seat = [dict(v, travel=i in travelling) for i, v in enumerate(still)] + [jump]
            self.assertEqual(passes, not motion_failures(changes, seat, shot, FPS))
        self.assertEqual([], motion_failures(changes, views([0, 0, 0, 0.01, 0.03, 0.06, 0.1]), shot, FPS))
        bob = dict(event="tick", time_millis=0, client_tick=99, moved=0.0006)
        self.assertEqual([], motion_failures(changes, still + [bob], shot, FPS))
        start = [dict(event="tick", time_millis=0, client_tick=100, moved=0.04)]
        for starting, passes in (([0, 0, 0, 0.03, 4, 4, 4], True), ([0, 0, 0, 0.03, 0.03, 4, 4], False)):
            for events in (still, [dict(v, travel=i >= 3) for i, v in enumerate(still)]):
                self.assertEqual(passes, not motion_failures(starting, events + start, shot, FPS))
        running = start + [dict(event="tick", time_millis=50, client_tick=101, moved=0.08)]
        self.assertIn("frame 6", motion_failures([0, 0, 0, 0.03, 4, 4, 0.03], still + running, shot, FPS)[0])
        turned_before = views([0, 0, 1, 1, 1, 1, 1]) + start
        self.assertEqual([], motion_failures([0, 0, 4, 0.03, 4, 4, 4], turned_before, shot, FPS))
        self.assertIn("frame 4", motion_failures([0, 0, 4, 0.03, 0.03, 4, 4], turned_before, shot, FPS)[0])
        turned_at_start = views([0, 0, 0, 1, 1, 1, 1]) + start
        self.assertIn("frame 3", motion_failures([0, 0, 0, 0.03, 4, 4, 4], turned_at_start, shot, FPS)[0])
        midway = still + [dict(event="tick", time_millis=0, client_tick=99, moved=0.2),
                          dict(event="tick", time_millis=50, client_tick=100, moved=0.2)]
        self.assertIn("frame 1", motion_failures([0, 0.03, 4, 4, 4], midway, [clip(0, 5, 100 / 3)], FPS)[0])
        cut = [clip(0, 3, 0), clip(3, 7, 1000)]
        self.assertEqual([], motion_failures([0, 4, 4, 0, 4, 4, 4],
                                                         views(range(3)) + views(range(4), 1000), cut, FPS))
        self.assertIn("full cut", motion_failures([], still, shot, FPS)[0])

    def test_a_turn_across_empty_sky_shows_no_movement(self):
        shot, turning = [clip(0, 7, 0)], views(range(7))
        changes = [0, 4, 4, 0.01, 0.01, 4, 4]
        self.assertEqual([], motion_failures(changes, turning, shot, FPS, plain=(2, 3, 4)))
        for plain in ((), (3,), (2, 3)):
            self.assertIn("repeated picture", motion_failures(changes, turning, shot, FPS, plain)[0])

    def test_only_a_picture_of_nothing_but_sky_is_plain(self):
        crosshair, panel = "drawbox=x=946:y=526:w=27:h=27:c=white:t=fill", "drawbox=x=0:y=0:w=566:h=360:c=0x202840:t=fill"
        for landmark, plain in (("", True), (",drawbox=x=1200:y=700:w=24:h=24:c=0x305020:t=fill", False),
                                (",drawbox=x=1200:y=340:w=24:h=24:c=0x305020:t=fill", False)):
            with tempfile.TemporaryDirectory() as folder:
                video = Path(folder, "sky.mp4")
                subprocess.run(["ffmpeg", "-v", "error", "-f", "lavfi", "-i", f"color=c=0x78a7ff:s=1920x1080:r=60,{crosshair},{panel}{landmark}",
                                "-frames:v", "3", *flipbook.CARD.encode, str(video)], check=True)
                self.assertEqual([plain] * 3, film_checks.read_pictures(video, (0, 0)).plain)


class CameraTest(unittest.TestCase):
    def test_a_turn_made_at_once_fails_with_its_film_time(self):
        self.assertEqual(failures(views([0.0] * 60 + [68.0] * 60), clip(120, 240, 0.0)),
                         ["R12 FAIL the camera jumps at 3.00 s: its turn changes by 68 degrees from one frame to the next"])

    def test_a_turn_blended_over_one_tick_or_stepped_once_a_tick_fails(self):
        blended = [0.0] * 30 + [22.7, 45.3] + [68.0] * 30
        stepped = [0.0] * 30 + [7.0 * (frame // 3) for frame in range(30)]
        for yaws in (blended, stepped):
            self.assertEqual(len(failures(views(yaws), clip(0, len(yaws), 0.0))), 1)

    def test_eased_turns_of_the_shared_length_pass(self):
        for degrees in (5.0, 30.0, 68.0, 120.0, 180.0):
            ticks = math.ceil(math.sqrt(6 * degrees / 2.5))
            yaws = [0.0] * 30 + eased(degrees, ticks) + [degrees] * 30
            self.assertEqual(failures(views(yaws), clip(0, len(yaws), 0.0)), [], degrees)

    def test_eased_turns_of_the_shared_length_pass_at_every_recording_rate(self):
        for fps in (20, 30, 60):
            for degrees in (5.0, 30.0, 68.0, 120.0, 180.0):
                ticks = math.ceil(math.sqrt(6 * degrees / 2.5))
                at = [0.0, *(degrees * (tick / ticks) ** 2 * (3 - 2 * tick / ticks) for tick in range(ticks + 1)),
                      degrees, degrees]
                for offset in (0.0, 0.3, 0.7):
                    ticked = [offset + frame * 20 / fps for frame in range(int((len(at) - 2) * fps / 20))]
                    yaws = [at[int(t)] + (at[int(t) + 1] - at[int(t)]) * (t % 1) for t in ticked]
                    log = [{"event": "view", "client_tick": 100, "time_millis": int(frame * 1000 / fps), "yaw": yaw,
                            "pitch": 0.0} for frame, yaw in enumerate(yaws)]
                    self.assertEqual(film_checks.turn_failures(log, [clip(0, len(yaws), 0.0)], Fraction(fps)), [],
                                     (fps, degrees, offset))

    def test_a_clip_that_starts_between_milliseconds_is_judged_on_its_own_frames(self):
        # Shows frames 1 to 10 of the log. The first is logged at 16 ms and shown at 16.67.
        for jump, count in ((1, 0), (2, 1), (10, 1), (11, 0)):
            events = views([68.0 * (frame >= jump) for frame in range(30)])
            self.assertEqual(len(failures(events, clip(0, 10, MILLIS))), count, jump)

    def test_a_new_view_after_a_cut_passes_and_the_same_one_in_running_footage_fails(self):
        events = views([0.0] * 60 + [90.0] * 60)
        first = clip(0, 60, 0.0)
        self.assertEqual(len(failures(events, first, clip(60, 120, 1000.0))), 1)
        late = views([90.0] * 60, start=5000.0)
        self.assertEqual(failures(events[:60] + late, first, clip(60, 120, 5000.0)), [])

    def test_a_teleport_may_turn_the_view(self):
        events = views([0.0] * 60 + [180.0] * 60)
        teleport = {"event": "tick", "client_tick": 119, "moved": 40.0}
        self.assertEqual(failures([*events, teleport], clip(0, 120, 0.0)), [])
        self.assertEqual(len(failures([*events, {**teleport, "moved": 2.4}], clip(0, 120, 0.0))), 1)

    def test_a_log_without_views_fails(self):
        self.assertEqual(failures([], clip(0, 60, 0.0)),
                         ["R12 FAIL the event log has no view for the footage at 0.00 s"])


def smoothstep(share):
    return share * share * (3 - 2 * share)


def cursor_log(points):
    return [{"event": "cursor", "time_millis": int(frame * MILLIS), "x": x, "y": y}
            for frame, (x, y) in enumerate([points[0]] * 5 + points + [points[-1]] * 5)]


def jerks(points):
    return film_checks.cursor_failures(cursor_log(points), [clip(0, 600, 0.0)], FPS)


class CursorTest(unittest.TestCase):
    def test_a_glide_eased_on_every_frame_passes_wherever_in_a_frame_it_starts(self):
        for length, ticks in ((54, 8), (216, 8), (324, 8), (480, 10)):
            for early in (0.0, 0.07, 0.4, 0.7):
                shares = [min(1.0, max(0.0, (frame - early) / (3 * ticks))) for frame in range(3 * ticks + 2)]
                self.assertEqual(jerks([(length * smoothstep(share), 0.0) for share in shares]), [], (length, early))

    def test_an_eased_glide_passes_and_equal_jumps_fail_at_every_recording_rate(self):
        for fps in (20, 30, 60):
            for length, ticks in ((54, 5), (54, 8), (150, 7), (324, 8)):
                for early in (0.0, 0.25, 0.7):
                    self.assertEqual(len(self.moved(fps, length, ticks, early, smoothstep)), 0, (fps, length, early))
                self.assertEqual(len(self.moved(fps, length, ticks, 0.0, lambda share: int(share * ticks + 1e-6) / ticks)),
                                 1, (fps, length))

    def test_a_hurried_glide_fails_at_30_fps_too(self):
        for length in (54, 150, 324):
            for early in (0.0, 0.3, 0.7):
                self.assertEqual(len(self.moved(30, length, 3, early, smoothstep)), 1, (length, early))

    def test_a_cursor_that_follows_the_ease_only_on_ticks_fails_at_30_fps(self):
        for length, ticks in ((54, 8), (108, 14), (324, 8)):
            on_ticks = lambda share: smoothstep(int(share * ticks + 1e-6) / ticks)
            self.assertEqual(len(self.moved(30, length, ticks, 0.0, on_ticks)), 1, (length, ticks))

    def test_a_stop_of_one_frame_halfway_fails_at_every_recording_rate(self):
        for fps in (20, 30, 60):
            x = 0.0
            cursors = [{"time_millis": 0.0, "x": x, "y": 0.0}]
            for frame, step in enumerate((3, 6, 9, 6, 0, 6, 9, 6, 3, 0, 0, 0), 1):
                x += step
                cursors.append({"time_millis": frame * 1000 / fps, "x": x, "y": 0.0})
            self.assertEqual(len(film_checks.cursor_jerks(cursors, 1000 / fps)), 1, fps)

    def test_a_stop_halfway_fails_even_when_the_move_is_faster_later(self):
        x = 0.0
        cursors = [{"time_millis": 0.0, "x": x, "y": 0.0}]
        for frame, step in enumerate((3, 6, 0, 6, 9, 12, 9, 6, 3, 0), 1):
            x += step
            cursors.append({"time_millis": frame * 100 / 3, "x": x, "y": 0.0})
        self.assertEqual(film_checks.cursor_jerks(cursors, 100 / 3), [(100.0, 6.0)])

    @staticmethod
    def moved(fps, length, ticks, early, ease):
        frames = ticks * fps / 20
        return film_checks.cursor_jerks(
            [{"time_millis": frame * 1000 / fps, "x": length * ease(min(1.0, max(0.0, (frame - early) / frames))),
              "y": 0.0} for frame in range(int(frames) + 3)], 1000 / fps)

    def test_the_hurried_glides_of_the_first_cut_fail(self):
        for length, ticks in ((54, 3), (150, 3), (324, 4), (480, 5)):
            points = [(length * smoothstep(frame / (3 * ticks)), 0.0) for frame in range(3 * ticks + 1)]
            self.assertEqual(len(jerks(points)), 1, length)

    def test_a_glide_drawn_in_straight_lines_between_ticks_fails(self):
        for length, ticks in ((54, 2), (216, 2), (324, 3), (480, 3)):
            at = [length * smoothstep(tick / ticks) for tick in range(ticks + 1)]
            points = [(at[tick] + (at[tick + 1] - at[tick]) * frame / 3, 0.0)
                      for tick in range(ticks) for frame in range(3)] + [(at[-1], 0.0)]
            self.assertEqual(len(jerks(points)), 1, length)

    def test_a_drag_that_starts_at_full_speed_fails(self):
        self.assertEqual(jerks([(9.0 * frame, 0.0) for frame in range(13)]),
                         ["R14 FAIL the cursor jerks at 0.10 s: its speed changes by 9 pixels a frame"])

    def test_a_cursor_that_jumps_once_a_tick_fails(self):
        for ticks in (1, 2, 3, 8):
            points = [(54.0 * (frame // 3), 0.0) for frame in range(3 * ticks + 1)]
            self.assertEqual(len(jerks(points)), 1, ticks)

    def test_two_eased_moves_with_a_click_between_are_two_moves(self):
        glide = [54 * smoothstep(frame / 24) for frame in range(25)]
        points = [(x, 0.0) for x in glide] + [(54.0, 0.0)] * 6 + [(54.0 + x, 0.0) for x in glide]
        self.assertEqual(jerks(points), [])

    def test_a_new_menu_may_start_the_cursor_elsewhere(self):
        later = [{**event, "time_millis": event["time_millis"] + 4000, "x": 900.0} for event in cursor_log([(0.0, 0.0)])]
        self.assertEqual(film_checks.cursor_failures(cursor_log([(0.0, 0.0)]) + later, [clip(0, 600, 0.0)], FPS), [])


class StopwatchTest(unittest.TestCase):
    def shown(self, times):
        return [film_checks.drawn_clock(frame, FPS) for frame in times]

    def test_the_films_own_time_passes_and_one_frame_late_does_too(self):
        self.assertEqual(film_checks.clock_failures(self.shown(range(400)), FPS), [])
        self.assertEqual(film_checks.clock_failures(self.shown(range(1, 401)), FPS), [])

    def test_a_clock_that_keeps_the_source_time_after_a_cut_fails_from_the_cut(self):
        shown = self.shown([*range(120), *range(300, 420)])
        self.assertEqual(film_checks.clock_failures(shown, FPS),
                         ["R11 FAIL the stopwatch is missing or wrong on 120 of 240 frames, first at 00:02.00"])

    def test_two_frames_late_fails(self):
        self.assertEqual(len(film_checks.clock_failures(self.shown(range(2, 402)), FPS)), 1)

    def test_a_film_with_no_clock_fails_on_a_dark_and_a_bright_picture(self):
        for mask in (0, (1 << 800) - 1):
            self.assertEqual(film_checks.clock_failures([mask] * 10, FPS),
                             ["R11 FAIL the stopwatch is missing or wrong on 10 of 10 frames, first at 00:00.00"])


class SceneEvidenceTest(unittest.TestCase):
    def test_ice_skates_must_earn_each_advancement_in_the_cut(self):
        stages = [clip(0, 60, 1000)]
        events = [{"event": "advancements", "text": "ice_skates:root,ice_skates:skate_by_shooting"},
                  {"event": "advancement_shown", "time_millis": 1300, "text": "ice_skates:root"},
                  {"event": "advancement_shown", "time_millis": 1500, "text": "ice_skates:skate_by_shooting"},
                  {"event": "earned", "time_millis": 1200, "text": "ice_skates:root"},
                  {"event": "earned", "time_millis": 2000, "text": "ice_skates:skate_by_shooting"}]
        self.assertIn("ice_skates:skate_by_shooting", film_checks.advancement_failures(events, stages, FPS)[0])
        events[-1]["time_millis"] = 1999
        self.assertEqual(film_checks.advancement_failures(events, stages, FPS), [])
        self.assertTrue(film_checks.advancement_failures(events[1:], stages, FPS))

    def test_silent_awards_must_be_earned_in_the_cut_and_are_named_without_chat(self):
        stages = [clip(0, 60, 1000)]
        events = [{"event": "advancements", "text": "!mod:root,!mod:trigger,mod:visible"},
                  {"event": "award", "time_millis": 1200, "text": "mod:root"},
                  {"event": "award", "time_millis": 2000, "text": "mod:trigger"},
                  {"event": "award", "time_millis": 1300, "text": "mod:visible"}]
        with contextlib.redirect_stdout(io.StringIO()) as report:
            failures = film_checks.advancement_failures(events, stages, FPS)
            self.assertEqual(len(failures), 3)
            self.assertIn("mod:visible", failures[0])
            self.assertIn("never rests the cursor on mod:visible", failures[1])
            self.assertIn("mod:trigger", failures[2])
            events[2]["time_millis"] = 1999
            events.append({"event": "earned", "time_millis": 1400, "text": "mod:visible"})
            events.append({"event": "advancement_shown", "time_millis": 1500, "text": "mod:visible"})
            self.assertEqual(film_checks.advancement_failures(events, stages, FPS), [])
        self.assertIn("mod:root, mod:trigger", report.getvalue())

    def edges(self, action, frames):
        """The pacing failures of one scene whose only action comes at that time."""
        return film_checks.pacing_failures([{"event": "chat", "time_millis": action}], [clip(0, frames, 0)], FPS)

    def test_a_scene_has_one_second_before_its_first_and_after_its_last_action(self):
        self.assertEqual(self.edges(1000, 120), [])
        self.assertEqual(self.edges(950, 117), [])
        self.assertIn("only 949 ms without input at the start", self.edges(949, 120)[0])
        self.assertIn("at the end", self.edges(1000, 116)[0])

    def test_more_than_a_second_and_a_half_without_action_is_dead_time(self):
        self.assertEqual(self.edges(1500, 180), [])
        self.assertIn("at the start", self.edges(1501, 180)[0])
        self.assertIn("at the end", self.edges(1000, 151)[0])

    def test_a_scene_may_start_and_end_in_full_motion_but_not_with_an_input(self):
        skating = [{"event": "tick", "time_millis": tick * 50, "client_tick": tick, "moved": 0.4} for tick in range(60)]
        self.assertEqual(film_checks.pacing_failures(skating, [clip(0, 180, 0)], FPS), [])
        skating[2]["press"] = "key.jump"
        self.assertIn("only 100 ms without input at the start",
                      film_checks.pacing_failures(skating, [clip(0, 180, 0)], FPS)[0])

    def test_a_typed_character_is_an_input(self):
        events = [{"event": "typed", "time_millis": tick * 50, "text": "a"} for tick in range(20, 61)]
        self.assertEqual(film_checks.pacing_failures(events, [clip(0, 240, 0)], FPS), [])
        self.assertIn("only 500 ms without input at the end",
                      film_checks.pacing_failures(events, [clip(0, 210, 0)], FPS)[0])

    def test_reading_is_not_an_action(self):
        events = [{"event": "chat", "time_millis": 1000}, {"event": "hold_end", "time_millis": 2000}]
        self.assertIn("at the end", film_checks.pacing_failures(events, [clip(0, 180, 0)], FPS)[0])

    def test_a_scene_that_waits_for_something_is_not_dead_until_it_has_happened(self):
        for outcome in ("the TNT explodes", "the mob stops burning", "the drop lies on the ground"):
            events = [{"event": "chat", "time_millis": 1000}, {"event": "outcome", "time_millis": 5000, "text": outcome}]
            with self.subTest(outcome):
                self.assertEqual(film_checks.pacing_failures(events, [clip(0, 360, 0)], FPS), [])
                self.assertIn("1600 ms idle at the end",
                              film_checks.pacing_failures(events, [clip(0, 396, 0)], FPS)[0])

    def test_a_scene_in_which_nothing_happens_after_the_input_is_dead(self):
        events = [{"event": "chat", "time_millis": 1000}]
        self.assertIn("5000 ms idle at the end", film_checks.pacing_failures(events, [clip(0, 360, 0)], FPS)[0])

    def test_merged_scenes_each_keep_their_own_edges(self):
        events = [{"event": "chat", "time_millis": 1000},
                  {"event": "stage_start", "stage_id": "status", "time_millis": 2000},
                  {"event": "chat", "time_millis": 3000}]
        self.assertEqual(film_checks.pacing_failures(events, [clip(0, 240, 0)], FPS), [])
        events[0]["time_millis"], events[2]["time_millis"] = 10, 3990
        self.assertEqual(len(film_checks.pacing_failures(events, [clip(0, 240, 0)], FPS)), 4)


class MoveTest(unittest.TestCase):
    """R24 and R25 read the event log alone."""

    @staticmethod
    def stage(name, *ticks, allowed=()):
        return [{"event": "stage_start", "stage_id": name},
                *({"event": "setting_opt_out", "setting": setting} for setting in allowed),
                *({"event": "tick", "x": 0.0, "y": 0.0, "z": 0.0, "yaw": 0.0, "pitch": 0.0, "moved": 0.0, "down": [], **tick}
                  for tick in ticks),
                {"event": "stage_end", "stage_id": name}]

    def test_a_walk_needs_a_reason(self):
        walk = [{}, {"moved": 0.2, "press": ["key.keyboard.s"]}, {"moved": 0.2, "down": ["key.keyboard.s"]}]
        self.assertIn("walks 0.4 blocks", film_checks.move_failures(self.stage("chest", *walk))[0])
        self.assertEqual(film_checks.move_failures(self.stage("chest", *walk, allowed=["R24 walk"])), [])
        self.assertEqual(len(film_checks.move_failures(self.stage("chest", *walk, allowed=["R24 turn"]))), 1)

    def test_a_turn_needs_a_reason(self):
        turn = [{"yaw": 179.0}, {"yaw": -179.0}, {"yaw": -179.0, "pitch": 3.0}]
        self.assertIn("turns 5.0 degrees", film_checks.move_failures(self.stage("tree", *turn))[0])
        self.assertEqual(film_checks.move_failures(self.stage("tree", *turn, allowed=["R24 turn"])), [])

    def test_what_the_player_does_not_do_is_no_move(self):
        for name, ticks in {
            "a teleport": [{}, {"moved": 5.0, "yaw": 90.0, "down": ["key.keyboard.w"]}],
            "a push": [{}, {"moved": 0.4}],
            "a step against a wall": [{}, {"down": ["key.keyboard.w"]}],
            "a loading screen": [{}, dict.fromkeys(("x", "y", "z", "yaw", "pitch", "moved")), {"moved": None, "yaw": 90.0}],
        }.items():
            with self.subTest(name):
                events = self.stage("scene", *ticks)
                self.assertEqual(film_checks.move_failures(events) + film_checks.start_failures(events + self.stage("next", {})), [])

    def test_a_move_between_scenes_is_set_up(self):
        between = [{"event": "tick", "moved": 0.2, "down": ["key.keyboard.w"], "yaw": 50.0, "pitch": 0.0}]
        self.assertEqual(film_checks.move_failures(self.stage("a", {}) + between + self.stage("b", {})), [])

    def test_a_scene_starts_where_the_one_before_it_started(self):
        lava = self.stage("lava", {}, {"x": 9.0, "yaw": 40.0})
        self.assertEqual(film_checks.start_failures(lava + self.stage("anyway", {})), [])
        for start, message in (({"x": 3.0, "z": 4.0}, "5.0 blocks and 0.0 degrees"), ({"yaw": -30.0}, "0.0 blocks and 30.0 degrees")):
            with self.subTest(message):
                self.assertIn(message, film_checks.start_failures(lava + self.stage("anyway", start))[0])
                self.assertEqual(film_checks.start_failures(lava + self.stage("anyway", start, allowed=["R25 start"])), [])


class ServerTest(unittest.TestCase):
    STAGES = [clip(0, 180, 0.0)]

    @staticmethod
    def readings(tps, tick_rate=20.0, start=0.0):
        return [{"event": "server", "time_millis": int(start + frame * MILLIS), "tps": value, "tick_rate": tick_rate}
                for frame, value in enumerate(tps)]

    def failures(self, events):
        return film_checks.server_failures(events, self.STAGES, FPS)

    def test_a_server_that_falls_behind_fails_once_for_each_dip(self):
        tps = [20.0] * 30 + [19.4] * 30 + [13.8] * 30 + [17.0] * 10 + [20.0] * 80
        self.assertEqual(self.failures(self.readings(tps)),
                         ["R16 FAIL the server falls to 13.80 of 20 ticks per second at 1.00 s"])

    def test_the_limit_is_19_5_of_20(self):
        self.assertEqual(self.failures(self.readings([19.5] * 180)), [])
        self.assertEqual(len(self.failures(self.readings([19.4] * 180))), 1)

    def test_a_planned_tick_rate_passes(self):
        self.assertEqual(self.failures(self.readings([12.0] * 180, tick_rate=12.0)), [])
        self.assertEqual(len(self.failures(self.readings([20.0] * 180, tick_rate=40.0))), 1)

    def test_a_dip_that_was_cut_out_passes(self):
        self.assertEqual(self.failures(self.readings([20.0] * 180) + self.readings([5.0] * 60, start=4000.0)), [])

    def test_a_paused_server_has_no_reading_to_judge(self):
        paused = self.readings([None] * 180)
        self.assertEqual(self.failures(paused), [])
        self.assertIsNone(film_checks.server_note(paused, self.STAGES, FPS))

    def test_a_server_that_cannot_be_measured_is_named_and_does_not_fail(self):
        remote = self.readings([None] * 180, tick_rate=None)
        self.assertEqual(self.failures(remote), [])
        self.assertIn("not evaluated", film_checks.server_note(remote, self.STAGES, FPS))
        cut_out = self.readings([20.0] * 180) + self.readings([None] * 60, tick_rate=None, start=4000.0)
        self.assertIsNone(film_checks.server_note(cut_out, self.STAGES, FPS))

    def test_a_take_needs_a_card_and_60_frames_a_second_or_more(self):
        take = {"gpu": {"active": True}, "videoEncoder": "h264_nvenc"}
        for fps, faults in (("60", 0), ("120", 0), ("59", 1), ("30", 1), ("", 1), (None, 1)):
            self.assertEqual(len(film_checks.card_failures({**take, "fps": fps})), faults, fps)
        self.assertEqual(len(film_checks.card_failures({"fps": "60"})), 2)
        software = {**take, "fps": "60", "boundaries": {"perfSoftwareRenderer": "true"}}
        self.assertEqual(len(film_checks.card_failures(software)), 1)

    def test_the_summary_leaves_out_a_rule_that_was_not_judged(self):
        with tempfile.TemporaryDirectory() as folder:
            video = Path(folder) / "film.mp4"
            video.with_suffix(".stages.json").write_text(json.dumps(self.STAGES))
            metadata = video.with_suffix(".json")
            metadata.write_text(json.dumps({"gpu": {"active": True}, "videoEncoder": "h264_nvenc", "fps": "60"}))
            for tick_rate, summary in ((20.0, "R11, R12, R14, R16, R17, R18, R19 and R23 to R25 pass."),
                                       (None, "R11, R12, R14, R17, R18, R19 and R23 to R25 pass.")):
                log = Path(folder) / "film.events.jsonl"
                log.write_text("\n".join(map(json.dumps, self.readings([tick_rate] * 180, tick_rate=tick_rate))))
                with mock.patch.object(film_checks, "video_height_and_rate", return_value=(1080, FPS)), \
                        mock.patch.object(film_checks, "read_pictures"), \
                        mock.patch.object(film_checks, "clock_place"), \
                        mock.patch.object(film_checks, "film_failures", return_value=[]), \
                        contextlib.redirect_stdout(io.StringIO()) as printed:
                    self.assertEqual(film_checks.main([str(video), "--events", str(log), "--metadata", str(metadata)]), 0)
                self.assertEqual(printed.getvalue().splitlines()[-1], summary)

    def test_footage_without_readings_does_not_pass(self):
        for elsewhere in ([], self.readings([20.0] * 60, start=4000.0)):
            self.assertEqual(self.failures(elsewhere),
                             ["R16 FAIL the event log has no server line for the footage at 0.00 s"])


if __name__ == "__main__":
    unittest.main()
