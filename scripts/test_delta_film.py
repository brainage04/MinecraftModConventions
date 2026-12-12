from __future__ import annotations

import contextlib
import io
import json
import struct
import subprocess
import tempfile
import unittest
from pathlib import Path
from unittest import mock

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
            scenario_sources={
                "magic_carpet.tiers": self.scenario_sources["magic_carpet.tiers"],
                "magic_carpet.basic": self.scenario_sources["magic_carpet.basic"],
            },
        )
        approval = delta_film.approve_scenarios(
            self.manifest, out1 / "delta-report.json", round_label="round-1"
        )
        self.assertEqual(approval["approvedCount"], 2)
        self.assertTrue(self.manifest.is_file())

        # Second identical recording from a separate directory path with identical source bytes.
        other_src = self.root / "other_checkout"
        other_src.mkdir()
        other_logic = other_src / "CarpetMotion.java"
        other_logic.write_text(self.mod_logic.read_text(encoding="utf-8"), encoding="utf-8")
        other_showcase = other_src / "MagicCarpetShowcase.java"
        other_showcase.write_text(self.showcase_java.read_text(encoding="utf-8"), encoding="utf-8")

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
            shared_sources=[other_logic],
            scenario_sources={
                "magic_carpet.tiers": f"{other_showcase}:tiers",
                "magic_carpet.basic": f"{other_showcase}:basicFlight",
            },
        )
        self.assertEqual(report2["changedCount"], 0, report2)
        self.assertEqual(report2["unchangedCount"], 2, report2)
        self.assertIsNone(report2["changedOnlyVideo"])
        self.assertFalse((out2 / "changed-only.mp4").exists())
        for item in report2["scenarios"]:
            self.assertEqual(item["status"], delta_film.STATUS_UNCHANGED)
            self.assertGreaterEqual(item["ssim"], delta_film.SSIM_UNCHANGED_THRESHOLD)

    def test_visual_ssim_detects_modified_scenario_and_exact_unrounded_boundaries(self) -> None:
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

        # Round 2: basic visually modified (green -> yellow).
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
        self.assertEqual(trim_stages.frame_count(Path(report2["changedOnlyVideo"])), 30)

        # Unrounded SSIM boundary: 0.98996 must NOT round up to 0.9900 and skip; 0.97996 < 0.98.
        manifest_data = delta_film.load_manifest(self.manifest)
        approved_tiers = manifest_data["scenarios"]["magic_carpet.tiers"]
        tier_clip = by_id["magic_carpet.tiers"]
        for raw_ssim, expected_status, expected_substr in [
            (0.97996, delta_film.STATUS_CHANGED, "< 0.98"),
            (0.98000, delta_film.STATUS_CHANGED, "below 0.99"),
            (0.98996, delta_film.STATUS_CHANGED, "below 0.99"),
            (0.99000, delta_film.STATUS_UNCHANGED, ">= 0.99"),
        ]:
            with mock.patch.object(delta_film, "compute_ssim", return_value=raw_ssim):
                classified = delta_film.classify_scenario(
                    tier_clip,
                    approved_tiers["sourceHash"],
                    approved_tiers["overlayVersion"],
                    approved_tiers,
                    self.manifest.parent,
                )
            self.assertEqual(classified["status"], expected_status, (raw_ssim, classified))
            self.assertIn(expected_substr, classified["reason"])

    def test_per_scenario_method_hash_overlay_version_and_source_coverage_guards(self) -> None:
        video = self.root / "round1.mp4"
        stages = make_multi_stage_video(
            video,
            [
                ("magic_carpet.tiers", "color=c=red", 1.0),
                ("magic_carpet.basic", "color=c=green", 1.0),
            ],
            with_audio=False,
        )
        # Missing source coverage must fail loudly.
        with self.assertRaisesRegex(delta_film.DeltaFilmError, "Missing source coverage"):
            delta_film.run_delta(video, self.manifest, self.root / "no_src", stages_json_path=stages)

        # Misspelled --scenario-source stage must fail loudly.
        with self.assertRaisesRegex(delta_film.DeltaFilmError, "Unknown stage"):
            delta_film.run_delta(
                video,
                self.manifest,
                self.root / "typo_src",
                stages_json_path=stages,
                shared_sources=[self.mod_logic],
                scenario_sources={"magic_carpet.typoo": f"{self.showcase_java}:tiers"},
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
            scenario_sources={
                "magic_carpet.tiers": self.scenario_sources["magic_carpet.tiers"],
                "magic_carpet.basic": self.scenario_sources["magic_carpet.basic"],
            },
        )
        delta_film.approve_scenarios(self.manifest, out1 / "delta-report.json", round_label="round-1")

        # Edit ONLY basicFlight(); tiers() stays untouched.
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
            scenario_sources={
                "magic_carpet.tiers": self.scenario_sources["magic_carpet.tiers"],
                "magic_carpet.basic": self.scenario_sources["magic_carpet.basic"],
            },
        )
        by_id = {item["stageId"]: item for item in report2["scenarios"]}
        self.assertEqual(by_id["magic_carpet.tiers"]["status"], delta_film.STATUS_UNCHANGED)
        self.assertEqual(by_id["magic_carpet.basic"]["status"], delta_film.STATUS_CHANGED)
        self.assertIn("source hash changed", by_id["magic_carpet.basic"]["reason"])

        # Bump overlay version -> ALL scenarios become CHANGED.
        out3 = self.root / "out3"
        report3 = delta_film.run_delta(
            video,
            self.manifest,
            out3,
            stages_json_path=stages,
            mod_name="MagicCarpet",
            overlay_version="3",
            shared_sources=[self.mod_logic],
            scenario_sources={
                "magic_carpet.tiers": self.scenario_sources["magic_carpet.tiers"],
                "magic_carpet.basic": self.scenario_sources["magic_carpet.basic"],
            },
        )
        self.assertEqual(report3["changedCount"], 2)
        for item in report3["scenarios"]:
            self.assertIn("overlay version changed", item["reason"])

    def test_approval_integrity_slug_collision_hash_mismatch_and_mod_mismatch(self) -> None:
        # Two distinct stage IDs that share the same slug: magic.carpet vs magic_carpet.
        video = self.root / "collide.mp4"
        stages = make_multi_stage_video(
            video,
            [
                ("magic.carpet", "color=c=red", 1.0),
                ("magic_carpet", "color=c=blue", 1.0),
            ],
            with_audio=False,
        )
        out1 = self.root / "col_out1"
        delta_film.run_delta(
            video,
            self.manifest,
            out1,
            stages_json_path=stages,
            mod_name="MagicCarpet",
            shared_sources=[self.mod_logic],
        )
        delta_film.approve_scenarios(self.manifest, out1 / "delta-report.json", round_label="r1")
        manifest1 = delta_film.load_manifest(self.manifest)
        ref_dot = manifest1["scenarios"]["magic.carpet"]["clipPath"]
        ref_under = manifest1["scenarios"]["magic_carpet"]["clipPath"]
        self.assertNotEqual(ref_dot, ref_under)

        # Verify distinct baselines stay intact (no cross-overwrite).
        out_check = self.root / "col_check"
        check_report = delta_film.run_delta(
            video,
            self.manifest,
            out_check,
            stages_json_path=stages,
            mod_name="MagicCarpet",
            shared_sources=[self.mod_logic],
        )
        self.assertEqual(check_report["changedCount"], 0, check_report)

        # Mod mismatch rejected without touching manifest.
        with self.assertRaisesRegex(delta_film.DeltaFilmError, "Mod mismatch"):
            delta_film.run_delta(
                video,
                self.manifest,
                self.root / "wrong_mod",
                stages_json_path=stages,
                mod_name="IceSkates",
                shared_sources=[self.mod_logic],
            )
        with self.assertRaisesRegex(delta_film.DeltaFilmError, "Mod mismatch"):
            delta_film.approve_scenarios(
                self.manifest, out1 / "delta-report.json", mod_name="IceSkates"
            )

        # Tamper with clip 2 before approval -> approval fails atomically and leaves baseline intact.
        video2 = self.root / "round2_tamper.mp4"
        stages2 = make_multi_stage_video(
            video2,
            [
                ("magic.carpet", "color=c=yellow", 1.0),
                ("magic_carpet", "color=c=green", 1.0),
            ],
            with_audio=False,
        )
        out2 = self.root / "col_out2"
        delta_film.run_delta(
            video2,
            self.manifest,
            out2,
            stages_json_path=stages2,
            mod_name="MagicCarpet",
            shared_sources=[self.mod_logic],
        )
        clip2 = out2 / "clips" / "02_magic_carpet.mp4"
        clip2.write_bytes(clip2.read_bytes() + b"tampered")
        before_manifest_bytes = self.manifest.read_bytes()
        with self.assertRaisesRegex(delta_film.DeltaFilmError, "changed after report generation"):
            delta_film.approve_scenarios(self.manifest, out2 / "delta-report.json", round_label="r2")
        self.assertEqual(self.manifest.read_bytes(), before_manifest_bytes)

        # Tamper with an approved reference clip on disk -> classify detects hash mismatch -> CHANGED.
        ref_file = self.manifest.parent / ref_dot
        ref_file.write_bytes(ref_file.read_bytes() + b"corrupt")
        out_tamper = self.root / "col_tamper"
        tamper_report = delta_film.run_delta(
            video,
            self.manifest,
            out_tamper,
            stages_json_path=stages,
            mod_name="MagicCarpet",
            shared_sources=[self.mod_logic],
        )
        by_id = {item["stageId"]: item for item in tamper_report["scenarios"]}
        self.assertEqual(by_id["magic.carpet"]["status"], delta_film.STATUS_CHANGED)
        self.assertIn("reference clip hash mismatch", by_id["magic.carpet"]["reason"])

    def test_raw_mode_rejects_truncated_tail_and_ambiguous_flags(self) -> None:
        video = self.root / "raw.mp4"
        stages = make_multi_stage_video(video, [("a", "color=c=red", 1.0)], with_audio=False)
        log = self.root / "raw.log"
        meta = self.root / "raw.json"
        events = self.root / "raw.events.jsonl"
        captions = self.root / "raw.captions.bin"
        count = trim_stages.frame_count(video)
        start_ms = 1_000_000
        # Stage ends at 0.98s, so end + TRAIL (0.12s) = 1.10s > 1.0s video length -> R2 failure!
        log.write_text(f"STAGE_START {start_ms + 100} a\nSTAGE_END {start_ms + 980} a\n", encoding="utf-8")
        events.write_text(
            json.dumps({"event": "manifest", "time_millis": start_ms, "streams": ["ticks", "caption"]}) + "\n"
            + json.dumps({"event": "tick", "time_millis": start_ms}) + "\n"
            + json.dumps({"event": "stage_start", "time_millis": start_ms + 100, "stage_id": "a"}) + "\n"
            + json.dumps({"event": "caption", "time_millis": start_ms + 100, "caption_id": 1, "stage_id": "a", "text": "A"}) + "\n"
            + json.dumps({"event": "stage_end", "time_millis": start_ms + 980, "stage_id": "a"}) + "\n"
            + json.dumps({"event": "tick", "time_millis": start_ms + 1000}) + "\n",
            encoding="utf-8",
        )
        captions.write_bytes(b"MMCFCAP1" + struct.pack("<I", count) + struct.pack(f"<{count}I", *([1] * count)))
        meta.write_text(json.dumps({
            "events": str(events),
            "frameCaptions": str(captions),
            "boundaries": {"selectedStartEpochSeconds": start_ms / 1000.0},
        }), encoding="utf-8")

        with self.assertRaisesRegex(delta_film.DeltaFilmError, "R2 FAIL stage a"):
            delta_film.run_delta(
                video,
                self.manifest,
                self.root / "raw_out",
                log_path=log,
                meta_path=meta,
                shared_sources=[self.mod_logic],
            )

        # Partial --log without --meta must fail instead of falling back to .stages.json.
        with self.assertRaisesRegex(delta_film.DeltaFilmError, "both --log and --meta"):
            delta_film.run_delta(
                video,
                self.manifest,
                self.root / "partial_raw",
                log_path=log,
                shared_sources=[self.mod_logic],
            )
        # Combining --stages and --log/--meta must fail.
        with self.assertRaisesRegex(delta_film.DeltaFilmError, "not both"):
            delta_film.run_delta(
                video,
                self.manifest,
                self.root / "both_modes",
                stages_json_path=stages,
                log_path=log,
                meta_path=meta,
                shared_sources=[self.mod_logic],
            )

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
                "--source", str(self.mod_logic),
            ])
        self.assertEqual(status, delta_film.EXIT_OK, stdout.getvalue())
        self.assertIn("2 changed, 0 unchanged", stdout.getvalue())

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

        out2 = self.root / "cli_out2"
        stdout = io.StringIO()
        with contextlib.redirect_stdout(stdout):
            status = delta_film.main([
                str(video),
                "--manifest", str(self.manifest),
                "--out", str(out2),
                "--stages", str(stages),
                "--mod", "DemoMod",
                "--source", str(self.mod_logic),
                "--json",
            ])
        self.assertEqual(status, delta_film.EXIT_OK)
        parsed = json.loads(stdout.getvalue())
        self.assertEqual(parsed["changedCount"], 1)
        self.assertEqual(parsed["unchangedCount"], 1)

    def test_java_method_extraction_ignores_comments_and_handles_text_blocks_and_overloads(self) -> None:
        java_file = self.root / "SampleShowcase.java"
        java_file.write_text(
            "class SampleShowcase {\n"
            "    /* private static boolean flight(int old) { return false; } */\n"
            "    void caller() {\n"
            "        if (flight(1, 2)) {\n"
            "            return;\n"
            "        }\n"
            "    }\n"
            "    private static boolean flight(\n"
            "            final int a,\n"
            "            final int b) {\n"
            "        String msg = \"\"\"\n"
            "            quote \" inside text block }\n"
            "            \"\"\";\n"
            "        return a + b > 0 && !msg.isEmpty();\n"
            "    }\n"
            "    private static boolean flight(final int x) {\n"
            "        return x > 0;\n"
            "    }\n"
            "}\n",
            encoding="utf-8",
        )
        body = delta_film.extract_java_method(java_file.read_text(encoding="utf-8"), "flight", java_file)
        self.assertNotIn("int old", body)
        self.assertNotIn("void caller()", body)
        self.assertIn("return a + b > 0", body)
        self.assertIn("return x > 0;", body)

        bad_manifest = self.root / "bad-manifest.json"
        bad_manifest.write_text('{"schemaVersion": 999, "scenarios": {}}', encoding="utf-8")
        with self.assertRaises(delta_film.DeltaFilmError):
            delta_film.load_manifest(bad_manifest)


if __name__ == "__main__":
    unittest.main()
