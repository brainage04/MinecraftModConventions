import json
from pathlib import Path
import subprocess
import tempfile
import unittest
from unittest.mock import patch

import flipbook
import review_film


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

    def test_clean_review_keeps_all_frame_evidence_and_b_sheets(self):
        status, command = self.run_review()
        self.assertEqual(status, 0)
        prompt = (self.review_dir / "prompt.txt").read_text()
        self.assertIn(self.events.read_text(), prompt)
        self.assertIn((self.out / "frames.tsv").read_text(), prompt)
        self.assertIn("dark, frame 1", prompt)
        self.assertIn("format B scene sheet", prompt)
        self.assertIn("@" + str(self.out / "01-scene.png"), command)
        self.assertIn("@" + str(self.out / "crops/f00001-frame.png"), command)
        verdict = json.loads((self.review_dir / "verdict.json").read_text())
        self.assertEqual(verdict["model"], "anthropic/claude-sonnet-5-5")
        self.assertEqual(verdict["issues"], [])

    def test_model_fault_fails_review(self):
        status, _ = self.run_review('{"issues":[{"first":1,"last":3,"description":"black flash"}]}')
        self.assertEqual(status, flipbook.RULE_FAILURE_STATUS)
        self.assertEqual(json.loads((self.review_dir / "verdict.json").read_text())["issues"][0]["first"], 1)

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


if __name__ == "__main__":
    unittest.main()
