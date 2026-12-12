from __future__ import annotations

import contextlib
import io
import json
import subprocess
import tempfile
import unittest
from pathlib import Path

import delta_film
import trim_stages


def make_multi_stage_video(
    path: Path,
    segments: list[tuple[str, str, float]],
    fps: int = 30,
    width: int = 320,
    height: int = 180,
    with_audio: bool = True,
) -> Path:
    """Creates an MP4 with distinct visual segments and matching .stages.json."""
    part_files: list[Path] = []
    stages: list[dict] = []
    frame_cursor = 0
    for index, (stage_id, vf_source, duration_s) in enumerate(segments):
        part = path.with_name(f".seg-{index}.mp4")
        sep = ":" if "=" in vf_source else "="
        command = [
            "ffmpeg", "-v", "error", "-y",
            "-f", "lavfi", "-i", f"{vf_source}{sep}s={width}x{height}:r={fps}:d={duration_s}",
        ]
        if with_audio:
            freq = 440 + index * 220
            command += ["-f", "lavfi", "-i", f"sine=frequency={freq}:sample_rate=48000:duration={duration_s}"]
        command += ["-c:v", "libx264", "-preset", "ultrafast", "-pix_fmt", "yuv420p", "-crf", "18"]
        if with_audio:
            command += ["-c:a", "aac", "-b:a", "128k"]
        command.append(str(part))
        subprocess.run(command, check=True)
        count = trim_stages.frame_count(part)
        stages.append({
            "stage": stage_id,
            "startFrame": frame_cursor,
            "endFrameExclusive": frame_cursor + count,
        })
        frame_cursor += count
        part_files.append(part)

    delta_film.concatenate_clips(part_files, path)
    for part in part_files:
        part.unlink()
    stages_path = path.with_suffix(".stages.json")
    stages_path.write_text(json.dumps(stages, indent=2) + "\n", encoding="utf-8")
    return stages_path


class DeltaFilmTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.root = Path(self.tmp.name)

        self.src_dir = self.root / "mod_src"
        self.src_dir.mkdir()
        self.mod_logic = self.src_dir / "CarpetMotion.java"
        self.mod_logic.write_text("class CarpetMotion { double speed() { return 0.6; } }\n", encoding="utf-8")
        self.showcase_java = self.src_dir / "MagicCarpetShowcase.java"
        self.showcase_java.write_text(
            "class MagicCarpetShowcase {\n"
            "    void tiers() {\n"
            "        int count = 3;\n"
            "    }\n"
            "    void basicFlight() {\n"
            "        double speed = 0.6;\n"
            "    }\n"
            "    void legendaryFlight() {\n"
            "        double speed = 2.4;\n"
            "    }\n"
            "}\n",
            encoding="utf-8",
        )
        self.manifest = self.root / "approved-scenarios.json"
        self.scenario_sources = {
            "magic_carpet.tiers": f"{self.showcase_java}:tiers",
            "magic_carpet.basic": f"{self.showcase_java}:basicFlight",
            "magic_carpet.legendary": f"{self.showcase_java}:legendaryFlight",
        }

    def test_first_run_splits_clips_marks_all_changed_and_builds_changed_only(self) -> None:
        video = self.root / "round1.mp4"
        stages = make_multi_stage_video(
            video,
            [
                ("magic_carpet.tiers", "color=c=red", 1.0),
                ("magic_carpet.basic", "color=c=green", 1.0),
                ("magic_carpet.legendary", "color=c=blue", 1.0),
            ],
        )
        out1 = self.root / "out1"
        report = delta_film.run_delta(
            video,
            self.manifest,
            out1,
            stages_json_path=stages,
            mod_name="MagicCarpet",
            shared_sources=[self.mod_logic],
            scenario_sources=self.scenario_sources,
        )

        self.assertEqual(report["changedCount"], 3)
        self.assertEqual(report["unchangedCount"], 0)
        self.assertTrue((out1 / "clips" / "01_magic_carpet_tiers.mp4").is_file())
        self.assertTrue((out1 / "clips" / "02_magic_carpet_basic.mp4").is_file())
        self.assertTrue((out1 / "clips" / "03_magic_carpet_legendary.mp4").is_file())
        changed_only = Path(report["changedOnlyVideo"])
        self.assertTrue(changed_only.is_file())
        self.assertEqual(trim_stages.frame_count(changed_only), 90)
        self.assertIsNotNone(trim_stages.audio_stream_info(changed_only))

    def test_approve_then_identical_rerun_classifies_all_unchanged_and_skips_changed_only(self) -> None:
        video1 = self.root / "round1.mp4"
        stages1 = make_multi_stage_video(
            video1,
            [
                ("magic_carpet.tiers", "testsrc2", 1.0),
                ("magic_carpet.basic", "color=c=green", 1.0),
            ],
        )
        out1 = self.root / "out1"
        delta_film.run_delta(
            video1,
            self.manifest,
            out1,
            stages_json_path=stages1,
            mod_name="MagicCarpet",
            shared_sources=[self.mod_logic],
            scenario_sources=self.scenario_sources,
        )
        approval = delta_film.approve_scenarios(
            self.manifest, out1 / "delta-report.json", round_label="round-1"
        )
        self.assertEqual(approval["approvedCount"], 2)
        self.assertTrue(self.manifest.is_file())

        # Second identical recording with no source or visual change.
        video2 = self.root / "round2.mp4"
        stages2 = make_multi_stage_video(
            video2,
            [
                ("magic_carpet.tiers", "testsrc2", 1.0),
                ("magic_carpet.basic", "color=c=green", 1.0),
            ],
        )
        out2 = self.root / "out2"
        report2 = delta_film.run_delta(
            video2,
            self.manifest,
            out2,
            stages_json_path=stages2,
            mod_name="MagicCarpet",
            shared_sources=[self.mod_logic],
            scenario_sources=self.scenario_sources,
        )
        self.assertEqual(report2["changedCount"], 0, report2)
        self.assertEqual(report2["unchangedCount"], 2, report2)
        self.assertIsNone(report2["changedOnlyVideo"])
        self.assertFalse((out2 / "changed-only.mp4").exists())
        for item in report2["scenarios"]:
            self.assertEqual(item["status"], delta_film.STATUS_UNCHANGED)
            self.assertGreaterEqual(item["ssim"], delta_film.SSIM_UNCHANGED_THRESHOLD)

    def test_visual_ssim_detects_modified_scenario_while_skipping_unchanged_ones(self) -> None:
        video1 = self.root / "round1.mp4"
        stages1 = make_multi_stage_video(
            video1,
            [
                ("magic_carpet.tiers", "color=c=red", 1.0),
                ("magic_carpet.basic", "color=c=green", 1.0),
                ("magic_carpet.legendary", "color=c=blue", 1.0),
            ],
        )
        out1 = self.root / "out1"
        delta_film.run_delta(
            video1,
            self.manifest,
            out1,
            stages_json_path=stages1,
            mod_name="MagicCarpet",
            shared_sources=[self.mod_logic],
            scenario_sources=self.scenario_sources,
        )
        delta_film.approve_scenarios(self.manifest, out1 / "delta-report.json", round_label="round-1")

        # Round 2: tiers & legendary visually identical, basic changed from green to yellow.
        video2 = self.root / "round2.mp4"
        stages2 = make_multi_stage_video(
            video2,
            [
                ("magic_carpet.tiers", "color=c=red", 1.0),
                ("magic_carpet.basic", "color=c=yellow", 1.0),
                ("magic_carpet.legendary", "color=c=blue", 1.0),
            ],
        )
        out2 = self.root / "out2"
        report2 = delta_film.run_delta(
            video2,
            self.manifest,
            out2,
            stages_json_path=stages2,
            mod_name="MagicCarpet",
            shared_sources=[self.mod_logic],
            scenario_sources=self.scenario_sources,
        )

        by_id = {item["stageId"]: item for item in report2["scenarios"]}
        self.assertEqual(by_id["magic_carpet.tiers"]["status"], delta_film.STATUS_UNCHANGED)
        self.assertEqual(by_id["magic_carpet.basic"]["status"], delta_film.STATUS_CHANGED)
        self.assertLess(by_id["magic_carpet.basic"]["ssim"], delta_film.SSIM_CHANGED_THRESHOLD)
        self.assertEqual(by_id["magic_carpet.legendary"]["status"], delta_film.STATUS_UNCHANGED)

        # changed-only.mp4 contains ONLY the 1 changed scenario (30 frames, not 90).
        self.assertEqual(report2["changedCount"], 1)
        self.assertEqual(report2["unchangedCount"], 2)
        changed_only = Path(report2["changedOnlyVideo"])
        self.assertEqual(trim_stages.frame_count(changed_only), 30)

        table = delta_film.format_summary_table(report2)
        self.assertIn("1 changed, 2 unchanged", table)
        self.assertIn("magic_carpet.basic", table)
        self.assertIn("skipped", table)
        self.assertIn("included", table)

    def test_per_scenario_method_hash_and_overlay_version_change_detection(self) -> None:
        video = self.root / "round1.mp4"
        stages = make_multi_stage_video(
            video,
            [
                ("magic_carpet.tiers", "color=c=red", 1.0),
                ("magic_carpet.basic", "color=c=green", 1.0),
            ],
            with_audio=False,
        )
        out1 = self.root / "out1"
        delta_film.run_delta(
            video,
            self.manifest,
            out1,
            stages_json_path=stages,
            mod_name="MagicCarpet",
            overlay_version="2",
            shared_sources=[self.mod_logic],
            scenario_sources=self.scenario_sources,
        )
        delta_film.approve_scenarios(self.manifest, out1 / "delta-report.json", round_label="round-1")

        # Edit ONLY basicFlight() method body; tiers() stays untouched.
        self.showcase_java.write_text(
            self.showcase_java.read_text(encoding="utf-8").replace("double speed = 0.6;", "double speed = 0.7;"),
            encoding="utf-8",
        )
        out2 = self.root / "out2"
        report2 = delta_film.run_delta(
            video,
            self.manifest,
            out2,
            stages_json_path=stages,
            mod_name="MagicCarpet",
            overlay_version="2",
            shared_sources=[self.mod_logic],
            scenario_sources=self.scenario_sources,
        )
        by_id = {item["stageId"]: item for item in report2["scenarios"]}
        self.assertEqual(by_id["magic_carpet.tiers"]["status"], delta_film.STATUS_UNCHANGED)
        self.assertEqual(by_id["magic_carpet.basic"]["status"], delta_film.STATUS_CHANGED)
        self.assertIn("source hash changed", by_id["magic_carpet.basic"]["reason"])

        # Bump overlay version -> ALL scenarios become CHANGED even with identical video.
        out3 = self.root / "out3"
        report3 = delta_film.run_delta(
            video,
            self.manifest,
            out3,
            stages_json_path=stages,
            mod_name="MagicCarpet",
            overlay_version="3",
            shared_sources=[self.mod_logic],
            scenario_sources=self.scenario_sources,
        )
        self.assertEqual(report3["changedCount"], 2)
        for item in report3["scenarios"]:
            self.assertIn("overlay version changed", item["reason"])

    def test_cli_diff_and_approve_round_trip(self) -> None:
        video = self.root / "cli.mp4"
        stages = make_multi_stage_video(
            video,
            [
                ("s.one", "color=c=red", 1.0),
                ("s.two", "color=c=blue", 1.0),
            ],
        )
        out1 = self.root / "cli_out1"
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            status = delta_film.main([
                str(video),
                "--manifest", str(self.manifest),
                "--out", str(out1),
                "--stages", str(stages),
                "--mod", "DemoMod",
            ])
        self.assertEqual(status, delta_film.EXIT_OK, stdout.getvalue())
        self.assertIn("2 changed, 0 unchanged", stdout.getvalue())

        # Approve ONLY s.one via --approve --scenarios s.one
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            status = delta_film.main([
                "--approve",
                "--manifest", str(self.manifest),
                "--report", str(out1 / "delta-report.json"),
                "--round", "r1",
                "--scenarios", "s.one",
            ])
        self.assertEqual(status, delta_film.EXIT_OK, stdout.getvalue())
        self.assertIn("Approved 1 scenario(s)", stdout.getvalue())

        # Next run: s.one is UNCHANGED, s.two is still CHANGED!
        out2 = self.root / "cli_out2"
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            status = delta_film.main([
                str(video),
                "--manifest", str(self.manifest),
                "--out", str(out2),
                "--stages", str(stages),
                "--json",
            ])
        self.assertEqual(status, delta_film.EXIT_OK)
        parsed = json.loads(stdout.getvalue())
        self.assertEqual(parsed["changedCount"], 1)
        self.assertEqual(parsed["unchangedCount"], 1)

    def test_multiline_java_method_extraction_ignores_calls_and_handles_edge_failures(self) -> None:
        java_file = self.root / "SampleShowcase.java"
        java_file.write_text(
            "class SampleShowcase {\n"
            "    void caller() {\n"
            "        if (flight(1, 2)) {\n"
            "            return;\n"
            "        }\n"
            "    }\n"
            "    private static boolean flight(\n"
            "            final int a,\n"
            "            final int b) {\n"
            "        return a + b > 0;\n"
            "    }\n"
            "}\n",
            encoding="utf-8",
        )
        body = delta_film.extract_java_method(java_file.read_text(encoding="utf-8"), "flight", java_file)
        self.assertIn("private static boolean flight(", body)
        self.assertIn("return a + b > 0;", body)
        self.assertNotIn("void caller()", body)

        bad_manifest = self.root / "bad-manifest.json"
        bad_manifest.write_text('{"schemaVersion": 999, "scenarios": {}}', encoding="utf-8")
        with self.assertRaises(delta_film.DeltaFilmError):
            delta_film.load_manifest(bad_manifest)

    def test_missing_reference_clip_and_resolution_change_mark_scenario_changed(self) -> None:
        video1 = self.root / "res1.mp4"
        stages1 = make_multi_stage_video(video1, [("s.one", "color=c=red", 1.0)], width=320, height=180, with_audio=False)
        out1 = self.root / "res_out1"
        delta_film.run_delta(video1, self.manifest, out1, stages_json_path=stages1)
        delta_film.approve_scenarios(self.manifest, out1 / "delta-report.json", round_label="r1")

        # Resolution changed -> CHANGED
        video2 = self.root / "res2.mp4"
        stages2 = make_multi_stage_video(video2, [("s.one", "color=c=red", 1.0)], width=640, height=360, with_audio=False)
        out2 = self.root / "res_out2"
        report2 = delta_film.run_delta(video2, self.manifest, out2, stages_json_path=stages2)
        self.assertEqual(report2["scenarios"][0]["status"], delta_film.STATUS_CHANGED)
        self.assertIn("resolution changed", report2["scenarios"][0]["reason"])

        # Reference clip deleted -> CHANGED (fail-safe)
        (self.root / "approved-clips" / "s_one.mp4").unlink()
        out3 = self.root / "res_out3"
        report3 = delta_film.run_delta(video1, self.manifest, out3, stages_json_path=stages1)
        self.assertEqual(report3["scenarios"][0]["status"], delta_film.STATUS_CHANGED)
        self.assertIn("reference clip missing", report3["scenarios"][0]["reason"])


if __name__ == "__main__":
    unittest.main()
