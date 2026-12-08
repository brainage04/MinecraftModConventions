import unittest

from frame_progress import FrameProgress, frame_progress


class FrameProgressTest(unittest.TestCase):
    def test_a_client_tick_inside_the_pair_is_progress_without_a_stall(self):
        events = [
            {"event": "tick", "client_tick": 10, "time_millis": 1000},
            {"event": "tick", "client_tick": 11, "time_millis": 1033},
        ]

        self.assertEqual(
            FrameProgress(True, False, "the log shows a client or server tick inside the pair"),
            frame_progress(events, 1000.333, 1033.667),
        )

    def test_a_tick_at_the_pair_boundary_counts_within_one_millisecond(self):
        events = [{"event": "tick", "client_tick": 10, "time_millis": 1000}]

        self.assertTrue(frame_progress(events, 1000.333, 1033.667).advanced)

    def test_a_client_completion_gap_over_two_tick_periods_is_a_stall(self):
        events = [
            {"event": "tick", "client_tick": 10, "time_millis": 950},
            {"event": "tick", "client_tick": 11, "time_millis": 1051},
        ]

        progress = frame_progress(events, 1000, 1033)

        self.assertTrue(progress.stalled)
        self.assertIn("client tick completion gap 101.000 ms exceeds 100 ms", progress.evidence)

    def test_a_missing_server_tick_is_a_stall(self):
        events = [
            {"event": "server_tick_timing", "server_tick": 4, "time_millis": 990,
             "start_nanos": 990_000_000, "tick_rate": 20.0},
            {"event": "server_tick_timing", "server_tick": 6, "time_millis": 1040,
             "start_nanos": 1_040_000_000, "tick_rate": 20.0},
        ]

        progress = frame_progress(events, 1000, 1033)

        self.assertTrue(progress.stalled)
        self.assertIn("server tick 6 follows 4", progress.evidence)

    def test_a_render_frame_gap_is_a_stall_but_a_render_frame_alone_is_not_progress(self):
        events = [
            {"event": "frame", "time_millis": 960},
            {"event": "frame", "time_millis": 1050},
        ]

        progress = frame_progress(events, 1000, 1033)

        self.assertFalse(progress.advanced)
        self.assertTrue(progress.stalled)
        self.assertIn("render frame gap 90.000 ms", progress.evidence)


if __name__ == "__main__":
    unittest.main()
