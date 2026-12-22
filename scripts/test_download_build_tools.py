from __future__ import annotations

import os
import subprocess
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("download_build_tools.sh")
REFUSED = "Received status code 429 from server: Too Many Requests"


class DownloadBuildToolsTest(unittest.TestCase):
    def run_with(self, *failures: str) -> tuple[int, int, str]:
        """Runs the script against a gradlew that prints one failure per call, then succeeds."""
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            for number, failure in enumerate(failures, 1):
                (root / f"failure{number}").write_text(failure, encoding="utf-8")
            gradlew = root / "gradlew"
            gradlew.write_text('#!/usr/bin/env bash\necho x >> calls\nn=$(wc -l < calls)\n'
                               '[ ! -f "failure$((n))" ] || { cat "failure$((n))"; exit 1; }\n', encoding="utf-8")
            gradlew.chmod(0o755)
            result = subprocess.run([SCRIPT], cwd=root, env={**os.environ, "RETRY_WAITS": "0 0"},
                                    capture_output=True, text=True)
            return result.returncode, len((root / "calls").read_text().splitlines()), result.stdout

    def test_a_refused_download_is_tried_again(self) -> None:
        self.assertEqual(self.run_with(REFUSED)[:2], (0, 2))

    def test_repeated_refusals_end_with_a_clear_error(self) -> None:
        code, calls, output = self.run_with(REFUSED, REFUSED, REFUSED, REFUSED)
        self.assertEqual((code, calls), (1, 3))
        self.assertIn("::error::Maven still refuses downloads", output)

    def test_any_other_failure_is_not_retried(self) -> None:
        self.assertEqual(self.run_with("Compilation failed")[:2], (1, 1))


if __name__ == "__main__":
    unittest.main()
