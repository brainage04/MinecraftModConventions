from __future__ import annotations

import shutil
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

SCRIPT = Path(__file__).with_name("pregen_bench.py")


class PregenBenchTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.base = Path(self.tmp.name)
        shutil.copy(SCRIPT, self.base / SCRIPT.name)
        (self.base / "mods").mkdir()
        (self.base / "mods" / "chunky.jar").write_bytes(b"jar")

    def bench(self, label: str, flavour: str) -> subprocess.CompletedProcess[str]:
        return subprocess.run(
            [sys.executable, str(self.base / SCRIPT.name), label, flavour, "1"], capture_output=True, text=True, check=False)

    def test_the_c2me_arm_without_a_c2me_jar_is_refused_before_anything_starts(self) -> None:
        result = self.bench("a", "c2me")

        self.assertEqual(2, result.returncode)
        self.assertIn("needs a c2me* jar", result.stderr)
        self.assertFalse((self.base / "run-a").exists())

    def test_an_existing_run_folder_is_refused(self) -> None:
        (self.base / "run-b").mkdir()

        result = self.bench("b", "vanilla")

        self.assertNotEqual(0, result.returncode)
        self.assertIn("FileExistsError", result.stderr)


if __name__ == "__main__":
    unittest.main()
