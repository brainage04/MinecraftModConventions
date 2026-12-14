from __future__ import annotations

import os
import stat
import tempfile
import unittest
from pathlib import Path
from unittest import mock

import showcase_pregen

FAKE_JAVA = """#!/usr/bin/env python3
import os, sys, time
print("Done (0.1s)! For help, type \\"help\\"", flush=True)
for line in sys.stdin:
    line = line.strip()
    if line == "chunky start":
        print("[Chunky] Task finished for minecraft:overworld", flush=True)
    if line == "stop":
        mode = os.environ["FAKE_STOP"]
        if mode == "hang":
            time.sleep(60)
        sys.exit(1 if mode == "fail" else 0)
"""
SPEC = {"seed": 7, "pregen": {"radius_chunks": 1, "center_x": 0, "center_z": 0}}


class ShowcasePregenTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        root = Path(self.tmp.name)
        bin_dir = root / "bin"
        bin_dir.mkdir()
        java = bin_dir / "java"
        java.write_text(FAKE_JAVA, encoding="utf-8")
        java.chmod(java.stat().st_mode | stat.S_IXUSR)
        self.mods = root / "mods"
        self.mods.mkdir()
        (self.mods / "chunky.jar").write_bytes(b"jar")
        self.out = root / "out"
        self.run_dir = self.out / "seed7-26.3-r1"
        patcher = mock.patch.dict(os.environ, {"PATH": f"{bin_dir}{os.pathsep}{os.environ['PATH']}"})
        patcher.start()
        self.addCleanup(patcher.stop)
        for name, value in (("STOP_TIMEOUT_S", 1), ("POLL_S", 0.05), ("COMMAND_GAP_S", 0.0)):
            patched = mock.patch.object(showcase_pregen, name, value)
            patched.start()
            self.addCleanup(patched.stop)

    def pregenerate(self) -> str:
        return showcase_pregen.pregenerate(
            SPEC, "26.3", "minecraft:overworld", str(self.mods), "server.jar", str(self.out), 25999)

    def test_a_server_that_stops_cleanly_marks_the_world_done_and_the_next_run_is_cached(self) -> None:
        os.environ["FAKE_STOP"] = "ok"

        self.assertTrue(self.pregenerate().startswith("generated"))
        self.assertTrue((self.run_dir / showcase_pregen.DONE_FILE).exists())
        self.assertTrue(self.pregenerate().startswith("cached"))

    def test_a_server_that_has_to_be_killed_does_not_mark_the_world_done(self) -> None:
        os.environ["FAKE_STOP"] = "hang"

        with self.assertRaisesRegex(RuntimeError, "did not stop cleanly"):
            self.pregenerate()
        self.assertFalse((self.run_dir / showcase_pregen.DONE_FILE).exists())

    def test_a_server_that_exits_with_an_error_does_not_mark_the_world_done(self) -> None:
        os.environ["FAKE_STOP"] = "fail"

        with self.assertRaisesRegex(RuntimeError, "did not stop cleanly"):
            self.pregenerate()
        self.assertFalse((self.run_dir / showcase_pregen.DONE_FILE).exists())

    def test_an_existing_world_folder_without_a_done_marker_is_refused_even_without_a_mods_folder(self) -> None:
        os.environ["FAKE_STOP"] = "ok"
        (self.run_dir / "world").mkdir(parents=True)

        with self.assertRaises(FileExistsError):
            self.pregenerate()


if __name__ == "__main__":
    unittest.main()
