import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import flipbook
import review_film

REAL_SONNET_RESPONSE = '''```json
{"issues": [
  {"first": 10, "last": 11, "description": "The LMB cap is lit (about 127 levels) for two frames, but the event log has no mouse.left press there. The only logged LMB press is at frame 30, which is lit at 30-31 as expected. This is an unlogged press or double press."},
  {"first": 20, "last": 20, "description": "A caption box appears for a single frame. It is absent at frame 19, white at frame 20 (cap change 461, luma 132) and gone again at frame 21 (cap change 461). This is a one-frame caption blink."},
  {"first": 40, "last": 42, "description": "The picture goes almost entirely black for three frames (luma 0). Frames 41 and 42 are identical, and frame 43 returns to normal luma 129. The crop of frame 40 is fully black. This is a black flash, not an intentional transition."},
  {"first": 50, "last": 54, "description": "The picture freezes: frames 50-54 are identical to frame 49 (chg 0, five frames). Every other frame outside the black flash shows a small change (about 2), so the content is normally moving. Motion resumes at frame 55 with a larger jump (chg 12), consistent with a stall followed by a catch-up."}
]}
```'''


class ReviewTest(unittest.TestCase):
    def setUp(self):
        self.temp = tempfile.TemporaryDirectory()
        self.addCleanup(self.temp.cleanup)
        self.root = Path(self.temp.name)
        self.out = self.root / "film.flipbook"
        self.out.mkdir()
        self.events = self.root / "events.jsonl"
        self.events.write_text('{"event":"tick","time_millis":50}\n')
        for name, text in (("frames.tsv", "f\tluma\n0\t100\n1\t0\n"), ("flags.md", "dark, frame 1"),
                           ("index.md", "format B scene sheet")):
            (self.out / name).write_text(text)
        (self.out / flipbook.MANIFEST).write_text(json.dumps({"files": ["01-scene.png", "crops/f00001-frame.png"]}))
        self.review_dir = self.root / "review"

    def run_review(self, answer='{"issues":[]}', stop="stop", code=0):
        event = {"type": "message_end", "message": {"role": "assistant", "stopReason": stop,
                 "content": [{"type": "text", "text": answer}], "usage": {"input": 123, "output": 12}}}
        with patch.object(subprocess, "run", return_value=subprocess.CompletedProcess([], code, json.dumps(event),
                          "provider unavailable" if code else "")) as boundary:
            status = review_film.review(self.out, self.events, self.review_dir)
        return status, boundary.call_args.args[0]

    def test_clean_review_keeps_g_input_and_b_sheets_on_disk(self):
        status, command = self.run_review()
        self.assertEqual(status, 0)
        prompt = (self.review_dir / "prompt.txt").read_text()
        self.assertIn(self.events.read_text(), prompt)
        self.assertIn((self.out / "frames.tsv").read_text(), prompt)
        self.assertIn("dark, frame 1", prompt)
        self.assertNotIn("format B scene sheet", prompt)
        self.assertTrue((self.out / "index.md").exists())
        self.assertNotIn("@" + str(self.out / "01-scene.png"), command)
        self.assertIn("@" + str(self.out / "crops/f00001-frame.png"), command)
        verdict = json.loads((self.review_dir / "verdict.json").read_text())
        self.assertEqual(verdict["model"], "anthropic/claude-sonnet-5-5")
        self.assertEqual(verdict["issues"], [])

    def test_model_fault_fails_review(self):
        status, _ = self.run_review('{"issues":[{"first":1,"last":3,"description":"black flash"}]}')
        self.assertEqual(status, flipbook.RULE_FAILURE_STATUS)
        self.assertEqual(json.loads((self.review_dir / "verdict.json").read_text())["issues"][0]["first"], 1)

    def test_each_issue_is_printed_for_the_recorder_to_report(self):
        import contextlib, io
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            self.run_review('{"issues":[{"first":1,"last":3,"description":"black flash"}]}')
        lines = out.getvalue().splitlines()
        self.assertIn("film review issue frames 1-3: black flash", lines)
        self.assertTrue(lines[-1].startswith("film review: ") and "1 issues" in lines[-1])

    def test_non_json_stdout_line_and_missing_omp_fail_with_a_pointer(self):
        event = {"type": "message_end", "message": {"role": "assistant", "stopReason": "stop",
                 "content": [{"type": "text", "text": '{"issues":[]}'}]}}
        with patch.object(subprocess, "run", return_value=subprocess.CompletedProcess(
                [], 0, "warning: slow provider\n" + json.dumps(event), "")):
            self.assertEqual(0, review_film.review(self.out, self.events, self.review_dir))
        with patch.object(subprocess, "run", side_effect=FileNotFoundError("omp")):
            with self.assertRaises(SystemExit) as raised:
                review_film.review(self.out, self.events, self.review_dir)
        self.assertIn("omp", str(raised.exception))
        with patch.object(subprocess, "run", side_effect=subprocess.TimeoutExpired("omp", 1)):
            with self.assertRaises(SystemExit) as raised:
                review_film.review(self.out, self.events, self.review_dir)
        self.assertIn("timed out", str(raised.exception))

    def test_real_sonnet_json_fence_keeps_all_four_reported_faults(self):
        status, _ = self.run_review(REAL_SONNET_RESPONSE)
        self.assertEqual(status, flipbook.RULE_FAILURE_STATUS)
        verdict = json.loads((self.review_dir / "verdict.json").read_text())
        self.assertEqual([(issue["first"], issue["last"]) for issue in verdict["issues"]],
                         [(10, 11), (20, 20), (40, 42), (50, 54)])

    def test_extra_prose_or_multiple_fences_never_pass(self):
        for answer in ("Explanation\n" + REAL_SONNET_RESPONSE,
                       REAL_SONNET_RESPONSE + "\nExplanation",
                       REAL_SONNET_RESPONSE + "\n" + REAL_SONNET_RESPONSE,
                       "```\n" + REAL_SONNET_RESPONSE + "\n```"):
            with self.subTest(answer=answer), self.assertRaises(SystemExit):
                self.run_review(answer)
            self.assertFalse((self.review_dir / "verdict.json").exists())

    def test_incomplete_or_invalid_model_answer_never_passes(self):
        for answer, stop in (('{"issues":[]}', "length"), ("not JSON", "stop"), ('{"issues":null}', "stop"),
                             ('{"issues":[{"first":3,"last":1,"description":"bad range"}]}', "stop")):
            with self.subTest(answer=answer, stop=stop), self.assertRaises(SystemExit):
                self.run_review(answer, stop)
            self.assertFalse((self.review_dir / "verdict.json").exists())

    def test_provider_failure_removes_previous_passing_verdict(self):
        self.run_review()
        with self.assertRaisesRegex(SystemExit, "exited 1"):
            self.run_review(code=1)
        self.assertFalse((self.review_dir / "verdict.json").exists())
        self.assertIn("provider unavailable", (self.review_dir / "stderr.txt").read_text())

    def test_offline_failure_invalidates_previous_passing_model_verdict(self):
        offline_out = self.root / "offline.flipbook"
        self.review_dir = Path(str(offline_out) + ".review")
        self.run_review()
        video = self.root / "offline.mp4"
        subprocess.run(["ffmpeg", "-v", "error", "-y", "-f", "lavfi", "-i",
                        "color=c=gray:s=320x180:r=30:d=0.5", "-c:v", "libx264", str(video)], check=True)
        events = [{"event": "manifest", "time_millis": 0, "streams": ["ticks", "server_tick_timing"]},
                  {"event": "stage_start", "stage_id": "demo", "time_millis": 0},
                  {"event": "tick", "tick": 1, "client_tick": 1, "time_millis": 50, "down": [], "server_tick": 1},
                  {"event": "stage_end", "stage_id": "demo", "time_millis": 200}]
        self.events.write_text("".join(json.dumps(event) + "\n" for event in events))
        meta = self.root / "offline.json"
        meta.write_text(json.dumps({"boundaries": {"selectedStartEpochSeconds": 0}}))
        self.assertEqual(review_film.main([str(video), str(self.events), str(meta),
                                          "--out", str(offline_out)]), flipbook.RULE_FAILURE_STATUS)
        self.assertFalse((self.review_dir / "verdict.json").exists())


if __name__ == "__main__":
    unittest.main()
