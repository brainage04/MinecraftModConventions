import unittest
from fractions import Fraction

import film_checks

FPS = Fraction(60)


def stage(yaws):
    ticks = [{"event": "tick", "client_tick": tick, "yaw": yaw, "pitch": 0.0} for tick, yaw in enumerate(yaws, 1)]
    return [{"event": "stage_start", "stage_id": "ride"}, *ticks, {"event": "stage_end", "stage_id": "ride"}]


class CameraTest(unittest.TestCase):
    def test_a_picture_that_moves_once_a_tick_fails_with_its_film_time(self):
        changes = [0.1] * 60 + [22.0, 0.1, 0.1] * 8 + [0.1] * 60
        self.assertEqual(film_checks.picture_failures(changes, FPS),
                         ["R12 FAIL the picture moves 20 times a second from 1.02 s to 1.42 s, so the turn looks jagged"])

    def test_a_smooth_turn_a_still_picture_and_one_cut_pass(self):
        for changes in ([7.0, 7.5, 7.2] * 20, [0.1] * 60, [0.1] * 30 + [78.0] + [0.1] * 30):
            self.assertEqual(film_checks.picture_failures(changes, FPS), [])

    def test_a_turn_made_in_one_tick_names_its_stage(self):
        failures = film_checks.turn_failures(stage([170.0, 170.0, -122.0, -122.0]))
        self.assertEqual(failures, ["R12 FAIL stage ride: the camera turns 68 degrees in client tick 3"])

    def test_an_eased_turn_and_a_new_view_at_a_stage_start_pass(self):
        eased = [0.0, 4.0, 12.0, 24.0, 38.0, 50.0, 58.0, 62.0, 63.0]
        self.assertEqual(film_checks.turn_failures(stage(eased) + stage([180.0, 180.0])), [])

    def test_a_teleport_may_turn_the_view(self):
        events = stage([0.0, 180.0, 180.0])
        events[2]["moved"] = 40.0
        self.assertEqual(film_checks.turn_failures(events), [])

    def test_only_a_rate_with_whole_frames_per_tick_can_show_steps(self):
        self.assertEqual([film_checks.shows_steps(Fraction(fps)) for fps in (20, 30, 40, 50, 60)],
                         [False, False, True, False, True])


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


if __name__ == "__main__":
    unittest.main()
