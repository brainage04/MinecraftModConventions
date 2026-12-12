from __future__ import annotations

import contextlib
import io
import json
import subprocess
import tempfile
import unittest
from pathlib import Path

import verify_recording


def make_test_video(path: Path, width: int, height: int, source_fps: int, container_fps: int, duration_s: int = 2) -> None:
    command = [
        "ffmpeg", "-v", "error", "-y",
        "-f", "lavfi", "-i", f"testsrc2=s={width}x{height}:r={source_fps}:d={duration_s}",
    ]
    if container_fps != source_fps:
        command += ["-vf", f"fps={container_fps}"]
    command += ["-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-crf", "23", str(path)]
    subprocess.run(command, check=True)


class VerifyRecordingTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)

    def write_meta(self, name: str, payload: dict) -> Path:
        path = self.root / name
        path.write_text(json.dumps(payload, indent=2), encoding="utf-8")
        return path

    def valid_meta(self, **overrides) -> dict:
        meta = {
            "profile": "showcase",
            "glRenderer": "NVIDIA GeForce RTX 3080",
            "guiScale": 3,
            "overlayStandardVersion": verify_recording.OVERLAY_STANDARD_VERSION,
            "boundaries": {
                "perfRenderer": "NVIDIA GeForce RTX 3080",
                "perfSoftwareRenderer": "false",
                "perfGuiScale": "3",
                "perfFov": "70",
                "perfFovEffectScale": "0.00",
                "perfOverlayStandardVersion": verify_recording.OVERLAY_STANDARD_VERSION,
            },
        }
        meta.update(overrides)
        return meta

    def test_smooth_30fps_1080p_showcase_passes_all_gates(self) -> None:
        video = self.root / "magic_carpet.mp4"
        make_test_video(video, 1920, 1080, source_fps=30, container_fps=30, duration_s=2)
        meta = self.write_meta("magic_carpet.json", self.valid_meta())
        options = self.root / "options.txt"
        options.write_text("guiScale:3\noverrideWidth:1920\noverrideHeight:1080\n", encoding="utf-8")

        report = verify_recording.verify_recording(video, meta, options)
        self.assertTrue(report["passed"], report)
        self.assertGreaterEqual(report["effectiveFrameRate"]["effectiveUniqueFps"], 25.0)
        self.assertEqual(report["videoInfo"]["width"], 1920)
        self.assertEqual(report["videoInfo"]["height"], 1080)

    def test_software_crawl_4_8_fps_in_30fps_container_is_rejected(self) -> None:
        video = self.root / "iceskates_crawl.mp4"
        # 5 unique frames/sec duplicated into a 30fps container, matching a 4.8-fps software crawl.
        make_test_video(video, 1920, 1080, source_fps=5, container_fps=30, duration_s=2)
        meta = self.write_meta("iceskates_crawl.json", self.valid_meta())

        report = verify_recording.verify_recording(video, meta)
        self.assertFalse(report["passed"], report)
        self.assertLess(report["effectiveFrameRate"]["effectiveUniqueFps"], 7.0)
        failed = {c["check"]: c for c in report["checks"] if c["status"] == "FAIL"}
        self.assertIn("effective_unique_fps", failed)

    def test_gui_scale_mismatch_in_metadata_or_options_fails(self) -> None:
        video = self.root / "scale_drift.mp4"
        make_test_video(video, 320, 180, source_fps=30, container_fps=30, duration_s=1)
        meta_data = self.valid_meta(guiScale=2)
        meta_data["boundaries"]["perfGuiScale"] = "2"
        meta = self.write_meta("scale_drift.json", meta_data)
        options = self.root / "options.txt"
        options.write_text("guiScale:3\n", encoding="utf-8")

        report = verify_recording.verify_recording(
            video, meta, options, expected_width=320, expected_height=180
        )
        self.assertFalse(report["passed"], report)
        failed = {c["check"]: c for c in report["checks"] if c["status"] == "FAIL"}
        self.assertIn("gui_scale", failed)

    def test_software_renderer_fails_unless_explicitly_allowed(self) -> None:
        video = self.root / "llvmpipe.mp4"
        make_test_video(video, 320, 180, source_fps=30, container_fps=30, duration_s=1)
        meta_data = self.valid_meta(glRenderer="llvmpipe (LLVM 21.1.8, 256 bits)")
        meta_data["boundaries"]["perfRenderer"] = "llvmpipe (LLVM 21.1.8, 256 bits)"
        meta_data["boundaries"]["perfSoftwareRenderer"] = "true"
        meta = self.write_meta("llvmpipe.json", meta_data)

        rejected = verify_recording.verify_recording(
            video, meta, expected_width=320, expected_height=180
        )
        self.assertFalse(rejected["passed"])
        self.assertIn("renderer", {c["check"] for c in rejected["checks"] if c["status"] == "FAIL"})

        allowed = verify_recording.verify_recording(
            video, meta, expected_width=320, expected_height=180, allow_software_renderer=True
        )
        self.assertTrue(allowed["passed"], allowed)

    def test_resolution_fov_and_overlay_version_mismatches_fail(self) -> None:
        video = self.root / "wrong_res.mp4"
        make_test_video(video, 640, 360, source_fps=30, container_fps=30, duration_s=1)
        meta_data = self.valid_meta(overlayStandardVersion="1")
        meta_data["boundaries"]["perfFov"] = "90"
        meta_data["boundaries"]["perfFovEffectScale"] = "1.00"
        meta_data["boundaries"]["perfOverlayStandardVersion"] = "1"
        meta = self.write_meta("wrong_res.json", meta_data)

        report = verify_recording.verify_recording(video, meta)
        self.assertFalse(report["passed"])
        failed = {c["check"] for c in report["checks"] if c["status"] == "FAIL"}
        self.assertTrue({"resolution", "fov", "fov_effect_scale", "overlay_standard_version"} <= failed, failed)

    def test_cli_returns_exit_2_on_missing_video_and_json_output_on_pass(self) -> None:
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            status = verify_recording.main([str(self.root / "missing.mp4")])
        self.assertEqual(status, verify_recording.EXIT_INPUT_ERROR)

        video = self.root / "cli_ok.mp4"
        make_test_video(video, 320, 180, source_fps=30, container_fps=30, duration_s=1)
        self.write_meta("cli_ok.json", self.valid_meta())
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            status = verify_recording.main([
                str(video), "--width", "320", "--height", "180", "--json"
            ])
        self.assertEqual(status, verify_recording.EXIT_PASS, stdout.getvalue())
        parsed = json.loads(stdout.getvalue())
        self.assertTrue(parsed["passed"])


if __name__ == "__main__":
    unittest.main()
