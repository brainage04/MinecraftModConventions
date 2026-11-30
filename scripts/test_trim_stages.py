from __future__ import annotations

import unittest

import trim_stages

VIDEO_START_MS = 1_000_000.0
LOG = """STAGE_START 1010000 first
STAGE_END 1020000 first
STAGE_START 1030000 last
STAGE_END 1040000 last
"""


def windows():
    return trim_stages.windows_from(LOG, VIDEO_START_MS)


class WindowsTest(unittest.TestCase):
    def test_a_stage_is_kept_from_a_lead_before_its_start_to_a_tail_after_its_end(self):
        first, last = windows()
        self.assertEqual(first, [10.0 - trim_stages.LEAD, 20.0 + trim_stages.TRAIL, "first"])
        self.assertEqual(last, [30.0 - trim_stages.LEAD, 40.0 + trim_stages.TRAIL, "last"])

    def test_a_start_with_no_end_is_refused(self):
        with self.assertRaises(SystemExit):
            trim_stages.windows_from("STAGE_START 1010000 a\n", VIDEO_START_MS)


class CutKeepsEveryStageTest(unittest.TestCase):
    def failures(self, source_seconds, cut_seconds):
        return trim_stages.cut_failures(windows(), source_seconds, cut_seconds)

    def expected_cut(self):
        return sum(finish - begin for begin, finish, _ in trim_stages.merge(windows()))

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
        log = "STAGE_START 1010000 a\nSTAGE_START 1015000 b\nSTAGE_END 1020000 a\nSTAGE_END 1030000 b\n"
        raw = trim_stages.windows_from(log, VIDEO_START_MS)
        self.assertEqual(len(trim_stages.merge(raw)), 1)
        failures = trim_stages.cut_failures(raw, 30.0, 25.0)
        self.assertTrue(any(f.startswith("R2 FAIL stage b:") for f in failures), failures)


if __name__ == "__main__":
    unittest.main()
