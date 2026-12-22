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
        self.assertEqual(film_checks.camera_failures(changes, FPS, []),
                         ["R12 FAIL the picture moves 20 times a second from 1.02 s to 1.42 s, so the turn looks jagged"])

    def test_a_smooth_turn_a_still_picture_and_one_cut_pass(self):
        for changes in ([7.0, 7.5, 7.2] * 20, [0.1] * 60, [0.1] * 30 + [78.0] + [0.1] * 30):
            self.assertEqual(film_checks.camera_failures(changes, FPS, []), [])

    def test_a_turn_made_in_one_tick_names_its_stage(self):
        failures = film_checks.camera_failures([], FPS, stage([170.0, 170.0, -122.0, -122.0]))
        self.assertEqual(failures, ["R12 FAIL stage ride: the camera turns 68 degrees in client tick 3"])

    def test_an_eased_turn_and_a_new_view_at_a_stage_start_pass(self):
        eased = [0.0, 4.0, 12.0, 24.0, 38.0, 50.0, 58.0, 62.0, 63.0]
        self.assertEqual(film_checks.camera_failures([], FPS, stage(eased) + stage([180.0, 180.0])), [])

    def test_a_teleport_may_turn_the_view(self):
        events = stage([0.0, 180.0, 180.0])
        events[2]["moved"] = 40.0
        self.assertEqual(film_checks.camera_failures([], FPS, events), [])

    def test_a_frame_rate_that_cannot_show_it_is_an_error(self):
        for fps in (Fraction(20), Fraction(50)):
            with self.assertRaises(ValueError):
                film_checks.camera_failures([], fps, [])


if __name__ == "__main__":
    unittest.main()
