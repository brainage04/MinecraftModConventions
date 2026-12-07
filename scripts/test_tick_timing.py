import unittest

import flipbook


class ServerTimingTest(unittest.TestCase):
    def events(self, gap_ms=50, duration_ms=2):
        return [
            {"event": "stage_start", "stage_id": "demo", "time_millis": 1000},
            {"event": "server_tick_timing", "server_tick": 1, "time_millis": 1000,
             "start_nanos": 1_000_000_000, "duration_nanos": 2_000_000},
            {"event": "server_tick_timing", "server_tick": 2, "time_millis": 1000 + gap_ms,
             "start_nanos": 1_000_000_000 + int(gap_ms * 1_000_000),
             "duration_nanos": int(duration_ms * 1_000_000)},
            {"event": "stage_end", "stage_id": "demo", "time_millis": 1050 + gap_ms},
        ]

    def test_normal_server_ticks_pass_despite_irregular_client_completion_times(self):
        events = self.events() + [
            {"event": "tick", "time_millis": 1010}, {"event": "tick", "time_millis": 1083}]
        self.assertEqual([], flipbook.tick_timing_failures(events))

    def test_single_gap_beyond_tolerance_fails(self):
        self.assertTrue(any("gap" in failure for failure in flipbook.tick_timing_failures(self.events(52.001))))

    def test_gap_at_tolerance_passes(self):
        self.assertEqual([], flipbook.tick_timing_failures(self.events(52)))

    def test_single_slow_tick_fails(self):
        self.assertTrue(any("duration" in failure for failure in flipbook.tick_timing_failures(self.events(duration_ms=5.001))))

    def test_duration_at_limit_passes(self):
        self.assertEqual([], flipbook.tick_timing_failures(self.events(duration_ms=5)))

    def test_missing_server_measurements_fail(self):
        events = [event for event in self.events() if event["event"] != "server_tick_timing"]
        self.assertTrue(any("missing" in failure for failure in flipbook.tick_timing_failures(events)))

    def test_missing_tick_and_invalid_clock_fail(self):
        for field, value in (("server_tick", 3), ("start_nanos", 999_999_999), ("duration_nanos", -1)):
            with self.subTest(field=field):
                events = self.events()
                events[2][field] = value
                self.assertTrue(flipbook.tick_timing_failures(events))

    def test_declared_holds_do_not_exempt_tick_timing(self):
        events = self.events(73)
        events.extend([{"event": "hold_start", "time_millis": 1000},
                       {"event": "hold_end", "time_millis": 1200}])
        self.assertTrue(flipbook.tick_timing_failures(events))


if __name__ == "__main__":
    unittest.main()
