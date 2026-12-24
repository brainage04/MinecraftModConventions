from __future__ import annotations

import contextlib
import io
import json
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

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

    def valid_meta(self, width: int = 1920, height: int = 1080, **overrides) -> dict:
        meta = {
            "profile": "showcase",
            "glRenderer": "NVIDIA GeForce RTX 3080",
            "gpu": {"active": True},
            "videoEncoder": "h264_nvenc",
            "guiScale": 3,
            "overlayStandardVersion": verify_recording.OVERLAY_STANDARD_VERSION,
            "boundaries": {
                "perfRenderer": "NVIDIA GeForce RTX 3080",
                "perfSoftwareRenderer": "false",
                "perfGuiScale": "3",
                "perfWindowWidth": str(width),
                "perfWindowHeight": str(height),
                "perfFov": "70",
                "perfFovEffectScale": "0.00",
                "perfSettingsConsistent": "true",
                "perfOverlayStandardVersion": verify_recording.OVERLAY_STANDARD_VERSION,
            },
        }
        meta.update(overrides)
        return meta

    def test_smooth_60fps_1080p_showcase_passes_all_gates(self) -> None:
        video = self.root / "magic_carpet.mp4"
        make_test_video(video, 1920, 1080, source_fps=60, container_fps=60, duration_s=2)
        meta = self.write_meta("magic_carpet.json", self.valid_meta())
        options = self.root / "options.txt"
        options.write_text("guiScale:3\noverrideWidth:1920\noverrideHeight:1080\n", encoding="utf-8")

        report = verify_recording.verify_recording(video, meta, options)
        self.assertTrue(report["passed"], report)
        self.assertGreaterEqual(report["effectiveFrameRate"]["effectiveUniqueFps"], 25.0)
        self.assertEqual(report["videoInfo"]["width"], 1920)
        self.assertEqual(report["videoInfo"]["height"], 1080)

    def test_explicit_30fps_showcase_passes_when_requested(self) -> None:
        video = self.root / "explicit_30fps.mp4"
        make_test_video(video, 1920, 1080, source_fps=30, container_fps=30, duration_s=2)
        meta = self.write_meta("explicit_30fps.json", self.valid_meta())

        report = verify_recording.verify_recording(video, meta, expected_fps=30)

        self.assertTrue(report["passed"], report)

    def test_software_crawl_4_8_fps_in_60fps_container_is_rejected(self) -> None:
        video = self.root / "iceskates_crawl.mp4"
        make_test_video(video, 1920, 1080, source_fps=5, container_fps=60, duration_s=2)
        meta = self.write_meta("iceskates_crawl.json", self.valid_meta())

        report = verify_recording.verify_recording(video, meta)
        self.assertFalse(report["passed"], report)
        self.assertLess(report["effectiveFrameRate"]["effectiveUniqueFps"], 7.0)
        failed = {c["check"]: c for c in report["checks"] if c["status"] == "FAIL"}
        self.assertIn("effective_unique_fps", failed)

    def test_missing_or_empty_metadata_fails_closed_unless_video_only(self) -> None:
        video = self.root / "no_meta.mp4"
        make_test_video(video, 320, 180, source_fps=60, container_fps=60, duration_s=1)

        with self.assertRaises(verify_recording.InputError):
            verify_recording.verify_recording(video, expected_width=320, expected_height=180)

        video_only = verify_recording.verify_recording(
            video, expected_width=320, expected_height=180, video_only=True
        )
        self.assertTrue(video_only["passed"], video_only)
        not_checked = {c["check"] for c in video_only["checks"] if c["status"] == "NOT CHECKED"}
        self.assertIn("renderer", not_checked)
        self.assertIn("gui_scale", not_checked)

        empty_meta = self.write_meta("empty.json", {})
        empty_report = verify_recording.verify_recording(
            video, empty_meta, expected_width=320, expected_height=180
        )
        self.assertFalse(empty_report["passed"])
        failed = {c["check"] for c in empty_report["checks"] if c["status"] == "FAIL"}
        self.assertTrue(
            {"graphics_card", "renderer", "profile", "gui_scale", "window_dimensions", "fov",
             "fov_effect_scale", "settings_consistency", "overlay_standard_version"} <= failed,
            failed,
        )

        bad_boundaries = self.write_meta("bad_boundaries.json", {"boundaries": "not-a-dict"})
        with self.assertRaises(verify_recording.InputError):
            verify_recording.verify_recording(
                video, bad_boundaries, expected_width=320, expected_height=180
            )

    def test_gui_scale_and_mid_take_drift_fail(self) -> None:
        video = self.root / "scale_drift.mp4"
        make_test_video(video, 320, 180, source_fps=60, container_fps=60, duration_s=1)
        meta_data = self.valid_meta(width=320, height=180, guiScale=2)
        meta_data["boundaries"]["perfGuiScale"] = "2"
        meta_data["boundaries"]["perfSettingsConsistent"] = "false"
        meta_data["boundaries"]["perfSettingsDrift"] = "guiScale:3->2"
        meta = self.write_meta("scale_drift.json", meta_data)
        options = self.root / "options.txt"
        options.write_text("guiScale:3\n", encoding="utf-8")

        report = verify_recording.verify_recording(
            video, meta, options, expected_width=320, expected_height=180
        )
        self.assertFalse(report["passed"], report)
        failed = {c["check"] for c in report["checks"] if c["status"] == "FAIL"}
        self.assertIn("gui_scale", failed)
        self.assertIn("settings_consistency", failed)

    def test_software_renderer_fails(self) -> None:
        video = self.root / "llvmpipe.mp4"
        make_test_video(video, 320, 180, source_fps=60, container_fps=60, duration_s=1)
        cases = [
            # Exercise SOFTWARE_RENDERER_RE directly rather than short-circuiting on perfSoftwareRenderer.
            ("Mesa Offscreen", "false"),
            ("NVIDIA GeForce RTX 3080", "true"),
        ]
        for renderer_name, sw_flag in cases:
            with self.subTest(renderer_name=renderer_name, sw_flag=sw_flag):
                meta_data = self.valid_meta(width=320, height=180, glRenderer=renderer_name)
                meta_data["boundaries"]["perfRenderer"] = renderer_name
                meta_data["boundaries"]["perfSoftwareRenderer"] = sw_flag
                meta = self.write_meta("llvmpipe.json", meta_data)

                rejected = verify_recording.verify_recording(
                    video, meta, expected_width=320, expected_height=180
                )
                self.assertFalse(rejected["passed"], rejected)
                self.assertIn("renderer", {c["check"] for c in rejected["checks"] if c["status"] == "FAIL"})

    def test_a_take_without_the_card_or_its_encoder_fails(self) -> None:
        video = self.root / "software.mp4"
        make_test_video(video, 320, 180, source_fps=60, container_fps=60, duration_s=1)
        for overrides in ({"gpu": {"active": False}}, {"gpu": None}, {"videoEncoder": "libx264"}, {"videoEncoder": None}):
            with self.subTest(overrides=overrides):
                meta = self.write_meta("software.json", self.valid_meta(width=320, height=180, **overrides))
                report = verify_recording.verify_recording(video, meta, expected_width=320, expected_height=180)
                failed = {c["check"] for c in report["checks"] if c["status"] == "FAIL"}
                self.assertEqual(failed, {"graphics_card"}, report)

    def test_missing_or_whitespace_renderer_fails(self) -> None:
        video = self.root / "blank_renderer.mp4"
        make_test_video(video, 320, 180, source_fps=60, container_fps=60, duration_s=1)
        for gl_value, perf_value in [(None, None), ("   ", "  "), ("", None)]:
            for sw_flag in ("false", "true"):
                with self.subTest(gl_value=gl_value, perf_value=perf_value, sw_flag=sw_flag):
                    meta_data = self.valid_meta(width=320, height=180, glRenderer=gl_value)
                    meta_data["boundaries"]["perfRenderer"] = perf_value
                    meta_data["boundaries"]["perfSoftwareRenderer"] = sw_flag
                    meta = self.write_meta("blank_renderer.json", meta_data)
                    report = verify_recording.verify_recording(video, meta, expected_width=320, expected_height=180)
                    self.assertFalse(report["passed"], (gl_value, sw_flag, report))
                    self.assertIn("renderer", {c["check"] for c in report["checks"] if c["status"] == "FAIL"})

    def test_unrounded_unique_fps_boundary_rejects_11_996_against_12_0(self) -> None:
        video = self.root / "boundary.mp4"
        video.write_bytes(b"stub")
        meta = self.write_meta("boundary.json", self.valid_meta())
        fake_video = {
            "width": 1920,
            "height": 1080,
            "totalFrames": 15000,
            "rawDurationSeconds": 250.0,
            "durationSeconds": 250.0,
            "rawNominalFps": 60.0,
            "nominalFps": 60.0,
        }
        fake_fps = {
            "totalFrames": 15000,
            "uniqueFrames": 2999,
            "droppedDuplicateFrames": 12001,
            "durationSeconds": 250.0,
            "nominalFps": 60.0,
            "rawEffectiveUniqueFps": 2999 / 250.0,
            "effectiveUniqueFps": 12.0,
            "uniqueFrameRatio": round(2999 / 15000, 4),
        }
        with mock.patch.object(verify_recording, "probe_video_stream", return_value=fake_video), \
             mock.patch.object(verify_recording, "measure_unique_fps", return_value=fake_fps):
            report = verify_recording.verify_recording(video, meta, min_unique_fps=12.0)
        self.assertFalse(report["passed"], report)
        self.assertIn("effective_unique_fps", {c["check"] for c in report["checks"] if c["status"] == "FAIL"})

    def test_resolution_window_fov_and_overlay_version_mismatches_fail(self) -> None:
        video = self.root / "wrong_res.mp4"
        make_test_video(video, 640, 360, source_fps=60, container_fps=60, duration_s=1)
        meta_data = self.valid_meta(width=1280, height=720, overlayStandardVersion="1")
        meta_data["boundaries"]["perfFov"] = "90"
        meta_data["boundaries"]["perfFovEffectScale"] = "1.00"
        meta_data["boundaries"]["perfOverlayStandardVersion"] = "1"
        meta = self.write_meta("wrong_res.json", meta_data)

        report = verify_recording.verify_recording(video, meta)
        self.assertFalse(report["passed"])
        failed = {c["check"] for c in report["checks"] if c["status"] == "FAIL"}
        self.assertTrue(
            {"resolution", "window_dimensions", "fov", "fov_effect_scale", "overlay_standard_version"} <= failed,
            failed,
        )

    def test_cli_returns_exit_2_on_missing_video_and_json_output_on_pass(self) -> None:
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            status = verify_recording.main([str(self.root / "missing.mp4")])
        self.assertEqual(status, verify_recording.EXIT_INPUT_ERROR)

        video = self.root / "cli_ok.mp4"
        make_test_video(video, 320, 180, source_fps=60, container_fps=60, duration_s=1)
        self.write_meta("cli_ok.json", self.valid_meta(width=320, height=180))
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
