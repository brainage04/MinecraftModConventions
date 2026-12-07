import unittest

import flipbook


class ServerTimingTest(unittest.TestCase):
    def events(self, gap_ms=50, duration_ms=2):
        starts = [950, 1000, 1000 + gap_ms, 1050 + gap_ms, 1100 + gap_ms]
        return [{"event": "stage_start", "stage_id": "demo", "time_millis": 1000}] + [
            {"event": "server_tick_timing", "server_tick": index + 1, "time_millis": start,
             "start_nanos": int(start * 1_000_000), "tick_rate": 20.0,
             "duration_nanos": int((duration_ms if index == 2 else 2) * 1_000_000)}
            for index, start in enumerate(starts)
        ] + [{"event": "stage_end", "stage_id": "demo", "time_millis": 1050 + gap_ms}]

    def test_normal_server_ticks_pass_despite_irregular_client_completion_times(self):
        events = self.events() + [
            {"event": "tick", "time_millis": 1010}, {"event": "tick", "time_millis": 1083}]
        self.assertEqual([], flipbook.tick_timing_failures(events))

    def test_single_gap_beyond_tolerance_fails(self):
        self.assertTrue(any("gap" in failure for failure in flipbook.tick_timing_failures(self.events(52.001))))

    def test_gap_at_tolerance_passes(self):
        self.assertEqual([], flipbook.tick_timing_failures(self.events(52)))

    def test_slow_tick_with_perfect_cadence_passes(self):
        self.assertEqual([], flipbook.tick_timing_failures(self.events(duration_ms=30)))

    def test_gap_limit_follows_the_recorded_tick_rate(self):
        events = self.events(100)
        for event in events:
            if event["event"] == "server_tick_timing":
                event["tick_rate"] = 10.0
        self.assertEqual([], flipbook.tick_timing_failures(events))
        events[3]["start_nanos"] += 3_000_000
        self.assertTrue(any("gap" in failure for failure in flipbook.tick_timing_failures(events)))

    def test_a_missing_tick_rate_is_invalid(self):
        events = self.events()
        del events[1]["tick_rate"]
        self.assertTrue(any("invalid" in failure for failure in flipbook.tick_timing_failures(events)))

    def test_a_log_without_the_timing_stream_is_not_judged(self):
        events = [{"event": "manifest", "time_millis": 900, "streams": ["ticks", "stage_start", "stage_end"]},
                  {"event": "stage_start", "stage_id": "demo", "time_millis": 1000},
                  {"event": "tick", "time_millis": 1010, "server_tick": 4},
                  {"event": "stage_end", "stage_id": "demo", "time_millis": 1200}]
        self.assertEqual([], flipbook.tick_timing_failures(events))

    def test_a_film_with_no_server_is_not_judged(self):
        events = [{"event": "manifest", "time_millis": 900, "streams": ["ticks", "stage_start", "stage_end", "server_tick_timing"]},
                  {"event": "stage_start", "stage_id": "demo", "time_millis": 1000},
                  {"event": "tick", "time_millis": 1010},
                  {"event": "stage_end", "stage_id": "demo", "time_millis": 1200}]
        self.assertEqual([], flipbook.tick_timing_failures(events))

    def test_a_server_film_with_no_timing_lines_fails(self):
        events = [{"event": "manifest", "time_millis": 900, "streams": ["ticks", "stage_start", "stage_end", "server_tick_timing"]},
                  {"event": "stage_start", "stage_id": "demo", "time_millis": 1000},
                  {"event": "tick", "time_millis": 1010, "server_tick": 4},
                  {"event": "stage_end", "stage_id": "demo", "time_millis": 1200}]
        self.assertTrue(flipbook.tick_timing_failures(events))

    def test_missing_server_measurements_fail(self):
        events = [event for event in self.events() if event["event"] != "server_tick_timing"]
        self.assertTrue(any("missing" in failure for failure in flipbook.tick_timing_failures(events)))

    def test_missing_tick_and_invalid_clock_fail(self):
        for field, value in (("server_tick", 3), ("start_nanos", 949_999_999), ("duration_nanos", -1)):
            with self.subTest(field=field):
                events = self.events()
                events[2][field] = value
                self.assertTrue(flipbook.tick_timing_failures(events))

    def test_declared_holds_do_not_exempt_tick_timing(self):
        events = self.events(73)
        events.extend([{"event": "hold_start", "time_millis": 1000},
                       {"event": "hold_end", "time_millis": 1200}])
        self.assertTrue(flipbook.tick_timing_failures(events))

    def window_events(self, starts):
        return [{"event": "stage_start", "stage_id": "edge", "time_millis": 1025}] + [
            {"event": "server_tick_timing", "server_tick": index + 1, "time_millis": start,
             "start_nanos": start * 1_000_000, "tick_rate": 20.0, "duration_nanos": 2_000_000}
            for index, start in enumerate(starts)
        ] + [{"event": "stage_end", "stage_id": "edge", "time_millis": 1225}]

    def test_slow_incoming_and_outgoing_gaps_fail(self):
        for starts in ([1000, 1053, 1103, 1153, 1203, 1253],
                       [1000, 1050, 1100, 1150, 1200, 1253]):
            with self.subTest(starts=starts):
                self.assertTrue(any("gap" in failure for failure in
                                    flipbook.tick_timing_failures(self.window_events(starts))))

    def test_missing_bracketing_sample_fails(self):
        for starts in ([1050, 1100, 1150, 1200, 1250], [1000, 1050, 1100, 1150, 1200]):
            with self.subTest(starts=starts):
                self.assertTrue(any("missing" in failure for failure in
                                    flipbook.tick_timing_failures(self.window_events(starts))))


if __name__ == "__main__":
    unittest.main()
