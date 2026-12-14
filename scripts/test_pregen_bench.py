from __future__ import annotations

import os
import shutil
import stat
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path

FAKE_JAVA = """#!/usr/bin/env python3
import sys
if %s:
    print("[main/INFO] Loading 2 mods:\\n\\t- c2me 0.3", flush=True)
else:
    print("[main/WARN] Found unexpected jar c2me-neoforge.jar in mods", flush=True)
print("Done (0.1s)!", flush=True)
for line in sys.stdin:
    if line.strip() == "chunky start":
        print("[Chunky] Task finished", flush=True)
    if line.strip() == "stop":
        break
"""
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
            [sys.executable, str(self.base / SCRIPT.name), label, flavour, "1"], capture_output=True, text=True,
            check=False, env={**os.environ, "PATH": f"{self.base / 'bin'}{os.pathsep}{os.environ['PATH']}"})

    def fake_server(self, loads_c2me: bool) -> None:
        (self.base / "bin").mkdir()
        java = self.base / "bin" / "java"
        java.write_text(FAKE_JAVA % ("True" if loads_c2me else "False"), encoding="utf-8")
        java.chmod(java.stat().st_mode | stat.S_IXUSR)

    def test_the_c2me_arm_without_a_c2me_jar_is_refused_before_anything_starts(self) -> None:
        result = self.bench("a", "c2me")

        self.assertEqual(2, result.returncode)
        self.assertIn("needs a c2me* jar", result.stderr)
        self.assertFalse((self.base / "run-a").exists())

    def test_a_disabled_c2me_jar_does_not_count_as_the_c2me_arm(self) -> None:
        (self.base / "mods" / "c2me-fabric.jar.disabled").write_bytes(b"jar")

        result = self.bench("c", "c2me")

        self.assertEqual(2, result.returncode)

    def test_the_c2me_arm_fails_when_the_server_does_not_load_c2me(self) -> None:
        (self.base / "mods" / "c2me-fabric.jar").write_bytes(b"jar")
        self.fake_server(loads_c2me=False)

        result = self.bench("d", "c2me")

        self.assertEqual(1, result.returncode)
        self.assertIn("C2ME missing", result.stderr)

    def test_the_vanilla_arm_fails_when_c2me_is_loaded_and_the_c2me_arm_reports_a_result(self) -> None:
        (self.base / "mods" / "c2me-fabric.jar").write_bytes(b"jar")
        self.fake_server(loads_c2me=True)

        self.assertEqual(1, self.bench("e", "vanilla").returncode)
        result = self.bench("f", "c2me")

        self.assertEqual(0, result.returncode, result.stderr)
        self.assertIn("RESULT label=f flavour=c2me", result.stdout)

    def test_an_existing_run_folder_is_refused(self) -> None:
        (self.base / "run-b").mkdir()

        result = self.bench("b", "vanilla")

        self.assertNotEqual(0, result.returncode)
        self.assertIn("FileExistsError", result.stderr)


if __name__ == "__main__":
    unittest.main()
