from __future__ import annotations

import contextlib
import fcntl
import io
import json
import shutil
import struct
import subprocess
import tempfile
import threading
import unittest
from pathlib import Path
from unittest import mock

import delta_film
import trim_stages
from device_under_test import frame_count, spoil_last_packet

LOCK_WAIT_TIMEOUT_S = 5.0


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
        count = frame_count(part)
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
        self.assertEqual(frame_count(changed_only), 90)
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
        self.assertEqual(frame_count(Path(report2["changedOnlyVideo"])), 30)

        summary = delta_film.format_summary_table(report2)
        self.assertIn("1 changed, 2 unchanged", summary)
        self.assertIn("skipped", summary)
        self.assertIn("included", summary)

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

        delta_film.approve_scenarios(
            self.manifest, out_tamper / "delta-report.json", mod_name="MagicCarpet", round_label="r3"
        )
        out_repaired = self.root / "col_repaired"
        repaired_report = delta_film.run_delta(
            video,
            self.manifest,
            out_repaired,
            stages_json_path=stages,
            mod_name="MagicCarpet",
            shared_sources=[self.mod_logic],
        )
        self.assertEqual(repaired_report["changedCount"], 0, repaired_report)

        foreign_report_path = self.root / "foreign-report.json"
        foreign_report = json.loads((out1 / "delta-report.json").read_text(encoding="utf-8"))
        foreign_report["mod"] = "IceSkates"
        foreign_report_path.write_text(json.dumps(foreign_report, indent=2) + "\n", encoding="utf-8")
        with self.assertRaisesRegex(delta_film.DeltaFilmError, "Mod mismatch"):
            delta_film.approve_scenarios(self.manifest, foreign_report_path, mod_name="MagicCarpet")
        with self.assertRaisesRegex(delta_film.DeltaFilmError, "Mod mismatch"):
            delta_film.approve_scenarios(self.manifest, foreign_report_path)

        fresh_video = self.root / "round3_toctou.mp4"
        fresh_stages = make_multi_stage_video(
            fresh_video, [("magic.carpet", "color=c=purple", 1.0)], with_audio=False
        )
        out_toctou = self.root / "col_toctou"
        delta_film.run_delta(
            fresh_video,
            self.manifest,
            out_toctou,
            stages_json_path=fresh_stages,
            mod_name="MagicCarpet",
            shared_sources=[self.mod_logic],
        )
        before_toctou_manifest = self.manifest.read_bytes()
        real_copy2 = shutil.copy2

        def corrupting_copy2(src: Path, dst: Path, *args, **kwargs):
            result = real_copy2(src, dst, *args, **kwargs)
            Path(dst).write_bytes(Path(dst).read_bytes() + b"mutated-mid-copy")
            return result

        with mock.patch.object(delta_film.shutil, "copy2", side_effect=corrupting_copy2):
            with self.assertRaisesRegex(delta_film.DeltaFilmError, "changed during staging"):
                delta_film.approve_scenarios(
                    self.manifest, out_toctou / "delta-report.json", mod_name="MagicCarpet", round_label="r4"
                )
        self.assertEqual(self.manifest.read_bytes(), before_toctou_manifest)

    def test_missing_reference_clip_and_resolution_change_mark_scenario_changed(self) -> None:
        video1 = self.root / "sd.mp4"
        stages1 = make_multi_stage_video(
            video1, [("s.one", "color=c=red", 1.0)], width=320, height=180, with_audio=False
        )
        out1 = self.root / "out_sd"
        delta_film.run_delta(
            video1,
            self.manifest,
            out1,
            stages_json_path=stages1,
            mod_name="ResMod",
            shared_sources=[self.mod_logic],
        )
        delta_film.approve_scenarios(self.manifest, out1 / "delta-report.json", round_label="r1")

        ref_rel = delta_film.load_manifest(self.manifest)["scenarios"]["s.one"]["clipPath"]
        ref_clip = self.manifest.parent / ref_rel
        self.assertTrue(ref_clip.is_file())
        ref_clip.unlink()
        report_missing = delta_film.run_delta(
            video1,
            self.manifest,
            self.root / "out_missing",
            stages_json_path=stages1,
            mod_name="ResMod",
            shared_sources=[self.mod_logic],
        )
        self.assertEqual(report_missing["changedCount"], 1)
        self.assertIn("reference clip missing", report_missing["scenarios"][0]["reason"])

        delta_film.approve_scenarios(self.manifest, out1 / "delta-report.json", round_label="r1")
        video_hd = self.root / "hd.mp4"
        stages_hd = make_multi_stage_video(
            video_hd, [("s.one", "color=c=red", 1.0)], width=640, height=360, with_audio=False
        )
        report_hd = delta_film.run_delta(
            video_hd,
            self.manifest,
            self.root / "out_hd",
            stages_json_path=stages_hd,
            mod_name="ResMod",
            shared_sources=[self.mod_logic],
        )
        self.assertEqual(report_hd["changedCount"], 1)
        self.assertIn("resolution changed: 320x180 -> 640x360", report_hd["scenarios"][0]["reason"])

    def test_concurrent_approvals_preserve_all_scenarios_and_empty_source_dirs_fail(self) -> None:
        video = self.root / "concurrent.mp4"
        stages = make_multi_stage_video(
            video,
            [
                ("s.alpha", "color=c=red", 1.0),
                ("s.beta", "color=c=blue", 1.0),
            ],
            with_audio=False,
        )
        out = self.root / "conc_out"
        delta_film.run_delta(
            video,
            self.manifest,
            out,
            stages_json_path=stages,
            mod_name="ConcMod",
            shared_sources=[self.mod_logic],
        )
        report_path = out / "delta-report.json"
        errors: list[BaseException] = []
        first_in_critical = threading.Event()
        second_probed = threading.Event()
        release_first = threading.Event()
        second_observed_contention = False
        real_load_manifest = delta_film.load_manifest
        real_flock = fcntl.flock
        first_tid: list[int] = []

        def tracked_load(path: Path):
            data = real_load_manifest(path)
            if first_tid and threading.get_ident() == first_tid[0]:
                first_in_critical.set()
                release_first.wait(timeout=LOCK_WAIT_TIMEOUT_S)
            return data

        def probing_flock(fd: int, op: int) -> None:
            nonlocal second_observed_contention
            if op == fcntl.LOCK_EX and first_tid and threading.get_ident() != first_tid[0]:
                try:
                    real_flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
                except BlockingIOError:
                    second_observed_contention = True
                    second_probed.set()
                    real_flock(fd, fcntl.LOCK_EX)
                    return
                second_observed_contention = False
                second_probed.set()
                return
            real_flock(fd, op)

        def worker(stage_id: str, is_first: bool) -> None:
            if is_first:
                first_tid.append(threading.get_ident())
            try:
                delta_film.approve_scenarios(
                    self.manifest, report_path, mod_name="ConcMod", selected_stages={stage_id}
                )
            except BaseException as error:
                errors.append(error)

        with (
            mock.patch.object(delta_film, "load_manifest", side_effect=tracked_load),
            mock.patch.object(delta_film.fcntl, "flock", side_effect=probing_flock),
        ):
            t1 = threading.Thread(target=worker, args=("s.alpha", True))
            t2 = threading.Thread(target=worker, args=("s.beta", False))
            try:
                t1.start()
                self.assertTrue(first_in_critical.wait(timeout=LOCK_WAIT_TIMEOUT_S))
                t2.start()
                self.assertTrue(second_probed.wait(timeout=LOCK_WAIT_TIMEOUT_S))
            finally:
                release_first.set()
                if t1.is_alive():
                    t1.join(timeout=LOCK_WAIT_TIMEOUT_S)
                if t2.is_alive():
                    t2.join(timeout=LOCK_WAIT_TIMEOUT_S)
            self.assertFalse(t1.is_alive())
            self.assertFalse(t2.is_alive())
            self.assertTrue(second_observed_contention)
        self.assertEqual(errors, [])

        final_manifest = delta_film.load_manifest(self.manifest)
        self.assertEqual(set(final_manifest["scenarios"]), {"s.alpha", "s.beta"})
        for entry in final_manifest["scenarios"].values():
            clip = self.manifest.parent / entry["clipPath"]
            self.assertEqual(delta_film.sha256_file(clip), entry["clipSha256"])

        sibling_dir = self.root / "siblings"
        sibling_dir.mkdir()
        manifest_a = sibling_dir / "mod-a.json"
        manifest_b = sibling_dir / "mod-b.json"
        report_a_path = sibling_dir / "report-a.json"
        report_b_path = sibling_dir / "report-b.json"
        base_report = json.loads(report_path.read_text(encoding="utf-8"))
        for target_path, mod_label in [(report_a_path, "ModA"), (report_b_path, "ModB")]:
            cloned = dict(base_report)
            cloned["mod"] = mod_label
            target_path.write_text(json.dumps(cloned, indent=2) + "\n", encoding="utf-8")

        a_at_commit = threading.Event()
        b_probed = threading.Event()
        release_a = threading.Event()
        b_observed_contention = False
        real_atomic_write = delta_film.atomic_write_json
        a_errors: list[BaseException] = []
        b_errors: list[BaseException] = []
        a_tid: list[int] = []

        def failing_commit_for_a(path: Path, payload: dict):
            if path == manifest_a:
                a_at_commit.set()
                release_a.wait(timeout=LOCK_WAIT_TIMEOUT_S)
                raise OSError("simulated disk full")
            return real_atomic_write(path, payload)

        def probing_sibling_flock(fd: int, op: int) -> None:
            nonlocal b_observed_contention
            if op == fcntl.LOCK_EX and a_tid and threading.get_ident() != a_tid[0]:
                try:
                    real_flock(fd, fcntl.LOCK_EX | fcntl.LOCK_NB)
                except BlockingIOError:
                    b_observed_contention = True
                    b_probed.set()
                    real_flock(fd, fcntl.LOCK_EX)
                    return
                b_observed_contention = False
                b_probed.set()
                return
            real_flock(fd, op)

        def run_a() -> None:
            a_tid.append(threading.get_ident())
            try:
                delta_film.approve_scenarios(
                    manifest_a, report_a_path, mod_name="ModA", selected_stages={"s.alpha"}
                )
            except BaseException as error:
                a_errors.append(error)

        def run_b() -> None:
            try:
                delta_film.approve_scenarios(
                    manifest_b, report_b_path, mod_name="ModB", selected_stages={"s.alpha"}
                )
            except BaseException as error:
                b_errors.append(error)

        with (
            mock.patch.object(delta_film, "atomic_write_json", side_effect=failing_commit_for_a),
            mock.patch.object(delta_film.fcntl, "flock", side_effect=probing_sibling_flock),
        ):
            ta = threading.Thread(target=run_a)
            tb = threading.Thread(target=run_b)
            try:
                ta.start()
                self.assertTrue(a_at_commit.wait(timeout=LOCK_WAIT_TIMEOUT_S))
                tb.start()
                self.assertTrue(b_probed.wait(timeout=LOCK_WAIT_TIMEOUT_S))
            finally:
                release_a.set()
                if ta.is_alive():
                    ta.join(timeout=LOCK_WAIT_TIMEOUT_S)
                if tb.is_alive():
                    tb.join(timeout=LOCK_WAIT_TIMEOUT_S)
            self.assertFalse(ta.is_alive())
            self.assertFalse(tb.is_alive())
            self.assertTrue(b_observed_contention)

        self.assertEqual(len(a_errors), 1)
        self.assertIsInstance(a_errors[0], delta_film.DeltaFilmError)
        self.assertEqual(b_errors, [])
        loaded_b = delta_film.load_manifest(manifest_b)
        entry_b = loaded_b["scenarios"]["s.alpha"]
        clip_b = sibling_dir / entry_b["clipPath"]
        self.assertTrue(clip_b.is_file())
        self.assertEqual(delta_film.sha256_file(clip_b), entry_b["clipSha256"])

        empty_dir = self.root / "empty_src"
        empty_dir.mkdir()
        with self.assertRaisesRegex(delta_film.DeltaFilmError, "no hashable files"):
            delta_film.compute_source_hash("s.alpha", "2", [empty_dir])

        ignored_only_dir = self.root / "ignored_only"
        (ignored_only_dir / "build").mkdir(parents=True)
        (ignored_only_dir / "build" / "Generated.java").write_text("class Generated {}", encoding="utf-8")
        with self.assertRaisesRegex(delta_film.DeltaFilmError, "no hashable files"):
            delta_film.compute_source_hash("s.alpha", "2", [ignored_only_dir])

    def test_malformed_report_scenario_values_are_rejected_without_touching_state(self) -> None:
        video = self.root / "schema.mp4"
        stages = make_multi_stage_video(video, [("s.one", "color=c=red", 0.5)], with_audio=False)
        out = self.root / "schema_out"
        delta_film.run_delta(
            video,
            self.manifest,
            out,
            stages_json_path=stages,
            mod_name="SchemaMod",
            shared_sources=[self.mod_logic],
        )
        valid_report = json.loads((out / "delta-report.json").read_text(encoding="utf-8"))
        mutations: list[tuple[str, dict]] = [
            ("missing_field", {"__delete__": "sourceHash"}),
            ("blank_stage_id", {"stageId": "   "}),
            ("wrong_slug", {"slug": "../escape"}),
            ("blank_clip_path", {"clipPath": ""}),
            ("bad_clip_sha", {"clipSha256": "not-a-sha"}),
            ("bad_source_hash", {"sourceHash": None}),
            ("bad_overlay", {"overlayVersion": []}),
            ("bad_width", {"width": "invalid"}),
            ("negative_height", {"height": -1}),
            ("bool_frame_count", {"frameCount": False}),
            ("zero_duration", {"durationSeconds": 0}),
            ("null_duration", {"durationSeconds": None}),
            ("overflow_duration", {"durationSeconds": 10**400}),
        ]
        for label, patch in mutations:
            with self.subTest(case=label):
                mutated = json.loads(json.dumps(valid_report))
                scenario = mutated["scenarios"][0]
                if "__delete__" in patch:
                    del scenario[patch["__delete__"]]
                else:
                    scenario.update(patch)
                bad_report_path = self.root / f"bad-report-{label}.json"
                bad_report_path.write_text(json.dumps(mutated, indent=2) + "\n", encoding="utf-8")
                with self.assertRaises(delta_film.DeltaFilmError):
                    delta_film.approve_scenarios(self.manifest, bad_report_path, mod_name="SchemaMod")
                self.assertFalse(self.manifest.exists())
                self.assertFalse((self.manifest.parent / "approved-clips").exists())

        blocked_dir = self.root / "blocked_staging"
        blocked_dir.mkdir()
        blocked_manifest = blocked_dir / "approved-scenarios.json"
        (blocked_dir / "approved-clips").write_text("not a directory", encoding="utf-8")
        with self.assertRaises(delta_film.DeltaFilmError):
            delta_film.approve_scenarios(blocked_manifest, out / "delta-report.json", mod_name="SchemaMod")
        self.assertFalse(blocked_manifest.exists())

        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            code = delta_film.main([
                "--approve",
                "--manifest", str(blocked_manifest),
                "--report", str(out / "delta-report.json"),
                "--mod", "SchemaMod",
            ])
        self.assertEqual(code, delta_film.EXIT_INPUT_ERROR)
        self.assertIn("error:", stderr.getvalue())
        self.assertFalse(blocked_manifest.exists())

        file_as_parent = self.root / "regular_parent_file"
        file_as_parent.write_text("not a directory", encoding="utf-8")
        uncreatable_manifest = file_as_parent / "approved-scenarios.json"
        with self.assertRaisesRegex(delta_film.DeltaFilmError, "Failed to open approval lock"):
            delta_film.approve_scenarios(uncreatable_manifest, out / "delta-report.json", mod_name="SchemaMod")

        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            code = delta_film.main([
                "--approve",
                "--manifest", str(uncreatable_manifest),
                "--report", str(out / "delta-report.json"),
                "--mod", "SchemaMod",
            ])
        self.assertEqual(code, delta_film.EXIT_INPUT_ERROR)
        self.assertIn("Failed to open approval lock", stderr.getvalue())

        rollback_dir = self.root / "rollback_err"
        rollback_dir.mkdir()
        rollback_manifest = rollback_dir / "approved-scenarios.json"
        real_unlink = Path.unlink

        def fail_clip_unlink(path_self: Path, *args, **kwargs):
            if path_self.parent == rollback_dir / "approved-clips" and not path_self.name.startswith("."):
                raise OSError("cannot unlink reference clip")
            return real_unlink(path_self, *args, **kwargs)

        with (
            mock.patch.object(delta_film, "atomic_write_json", side_effect=OSError("simulated disk full")),
            mock.patch.object(Path, "unlink", autospec=True, side_effect=fail_clip_unlink),
        ):
            with self.assertRaisesRegex(delta_film.DeltaFilmError, r"simulated disk full.*rollback errors"):
                delta_film.approve_scenarios(rollback_manifest, out / "delta-report.json", mod_name="SchemaMod")
        self.assertFalse(rollback_manifest.exists())

    def test_trim_stages_system_exit_and_non_object_raw_events_become_delta_errors(self) -> None:
        video = self.root / "raw_err.mp4"
        make_multi_stage_video(video, [("a", "color=c=red", 1.0)], with_audio=False)
        count = frame_count(video)
        start_ms = 1_000_000

        empty_log = self.root / "empty.log"
        empty_log.write_text("no stage markers here\n", encoding="utf-8")
        events = self.root / "raw_err.events.jsonl"
        captions = self.root / "raw_err.captions.bin"
        meta = self.root / "raw_err.json"
        captions.write_bytes(b"MMCFCAP1" + struct.pack("<I", count) + struct.pack(f"<{count}I", *([1] * count)))
        meta.write_text(json.dumps({
            "events": str(events),
            "frameCaptions": str(captions),
            "boundaries": {"selectedStartEpochSeconds": start_ms / 1000.0},
        }), encoding="utf-8")
        events.write_text(
            json.dumps({"event": "manifest", "time_millis": start_ms, "streams": ["ticks", "caption"]}) + "\n"
            + json.dumps({"event": "tick", "time_millis": start_ms}) + "\n",
            encoding="utf-8",
        )
        with self.assertRaises(delta_film.DeltaFilmError):
            delta_film.run_delta(
                video,
                self.manifest,
                self.root / "no_stage_out",
                log_path=empty_log,
                meta_path=meta,
                shared_sources=[self.mod_logic],
            )

        valid_log = self.root / "valid.log"
        valid_log.write_text(f"STAGE_START {start_ms + 100} a\nSTAGE_END {start_ms + 500} a\n", encoding="utf-8")
        for bad_line in ("null", "[]"):
            with self.subTest(bad_line=bad_line):
                events.write_text(
                    json.dumps({"event": "manifest", "time_millis": start_ms, "streams": ["ticks", "caption"]}) + "\n"
                    + f"{bad_line}\n"
                    + json.dumps({"event": "tick", "time_millis": start_ms}) + "\n",
                    encoding="utf-8",
                )
                stderr = io.StringIO()
                with contextlib.redirect_stderr(stderr):
                    code = delta_film.main([
                        str(video),
                        "--manifest", str(self.manifest),
                        "--out", str(self.root / f"non_obj_{bad_line}"),
                        "--log", str(valid_log),
                        "--meta", str(meta),
                        "--source", str(self.mod_logic),
                    ])
                self.assertEqual(code, delta_film.EXIT_INPUT_ERROR)
                self.assertIn(str(events), stderr.getvalue())
                self.assertIn("line 2", stderr.getvalue())

    def test_raw_mode_cuts_the_planned_frames_and_names_a_caption_that_is_not_in_the_picture(self) -> None:
        video = self.root / "raw.mp4"
        make_multi_stage_video(video, [("a", "color=c=red", 2.0)], with_audio=False)
        count, start_ms = frame_count(video), 1_000_000
        log = self.root / "raw.log"
        log.write_text(f"STAGE_START {start_ms + 500} a\nSTAGE_END {start_ms + 1500} a\n", encoding="utf-8")
        events = self.root / "raw.events.jsonl"
        lines = [{"event": "manifest", "time_millis": start_ms},
                 {"event": "caption", "time_millis": start_ms, "caption_id": 1, "text": "a"},
                 {"event": "tick", "time_millis": start_ms}, {"event": "tick", "time_millis": start_ms + 1900}]
        events.write_text("".join(json.dumps(line) + "\n" for line in lines), encoding="utf-8")
        captions = self.root / "raw.captions.bin"
        meta = self.root / "raw.json"
        meta.write_text(json.dumps({"events": str(events), "frameCaptions": str(captions),
                                    "boundaries": {"selectedStartEpochSeconds": start_ms / 1000.0}}), encoding="utf-8")

        def split(ids):
            captions.write_bytes(b"MMCFCAP1" + struct.pack("<I", count) + struct.pack(f"<{count}I", *ids))
            return delta_film.split_scenarios(video, self.root / "raw_clips", log_path=log, meta_path=meta)

        (clip,) = split([1] * count)
        # Frames 15 to 48 at 30 fps: 0.5 s to the 0.12 s after 1.5 s.
        self.assertEqual(frame_count(Path(clip["clipPath"])), 34)
        with self.assertRaisesRegex(delta_film.DeltaFilmError, "R5 FAIL stage a: .*no caption"):
            split([1] * 48 + [0] * (count - 48))
        spoil_last_packet(video)
        with self.assertRaisesRegex(delta_film.DeltaFilmError, f"has {count - 1} frames but ffprobe lists {count} packets"):
            split([1] * count)

    def test_corrupt_video_malformed_stages_and_missing_ffmpeg_return_input_error(self) -> None:
        corrupt_mp4 = self.root / "corrupt.mp4"
        corrupt_mp4.write_bytes(b"not a valid mp4 file")
        stages = self.root / "corrupt.stages.json"
        stages.write_text(
            json.dumps([{"stage": "s.one", "startFrame": 0, "endFrameExclusive": 10}]) + "\n",
            encoding="utf-8",
        )
        stderr = io.StringIO()
        with contextlib.redirect_stderr(stderr):
            code = delta_film.main([
                str(corrupt_mp4),
                "--manifest", str(self.manifest),
                "--out", str(self.root / "corrupt_out"),
                "--stages", str(stages),
                "--source", str(self.mod_logic),
            ])
        self.assertEqual(code, delta_film.EXIT_INPUT_ERROR)
        self.assertIn("error:", stderr.getvalue())

        valid_mp4 = self.root / "valid.mp4"
        make_multi_stage_video(valid_mp4, [("s.one", "color=c=red", 0.5)], with_audio=False)
        for bad_start in (None, True, "0"):
            bad_stages = self.root / f"bad_stages_{bad_start}.json"
            bad_stages.write_text(
                json.dumps([{"stage": "s.one", "startFrame": bad_start, "endFrameExclusive": 5}]) + "\n",
                encoding="utf-8",
            )
            stderr = io.StringIO()
            with contextlib.redirect_stderr(stderr):
                code = delta_film.main([
                    str(valid_mp4),
                    "--manifest", str(self.manifest),
                    "--out", str(self.root / f"bad_out_{bad_start}"),
                    "--stages", str(bad_stages),
                    "--source", str(self.mod_logic),
                ])
            self.assertEqual(code, delta_film.EXIT_INPUT_ERROR)
            self.assertIn("must be an integer", stderr.getvalue())

        stderr = io.StringIO()
        with mock.patch("subprocess.run", side_effect=FileNotFoundError("ffmpeg")):
            with contextlib.redirect_stderr(stderr):
                code = delta_film.main([
                    str(valid_mp4),
                    "--manifest", str(self.manifest),
                    "--out", str(self.root / "missing_tool_out"),
                    "--stages", str(valid_mp4.with_suffix(".stages.json")),
                    "--source", str(self.mod_logic),
                ])
        self.assertEqual(code, delta_film.EXIT_INPUT_ERROR)
        self.assertIn("error:", stderr.getvalue())

    def test_raw_mode_rejects_truncated_tail_and_ambiguous_flags(self) -> None:
        video = self.root / "raw.mp4"
        stages = make_multi_stage_video(video, [("a", "color=c=red", 1.0)], with_audio=False)
        log = self.root / "raw.log"
        meta = self.root / "raw.json"
        events = self.root / "raw.events.jsonl"
        captions = self.root / "raw.captions.bin"
        count = frame_count(video)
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
            "    static final String FAKE = \"\"\"\n"
            "        private static boolean flight(int fakeFromTextBlock) {\n"
            "            return false;\n"
            "        }\n"
            "        \"\"\";\n"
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
            "    private static boolean flight(final int x) { return x > 0; } private static boolean flight() { return true; }\n"
            "}\n",
            encoding="utf-8",
        )
        body = delta_film.extract_java_method(java_file.read_text(encoding="utf-8"), "flight", java_file)
        self.assertNotIn("int old", body)
        self.assertNotIn("fakeFromTextBlock", body)
        self.assertNotIn("void caller()", body)
        self.assertIn("return a + b > 0", body)
        self.assertIn("return x > 0;", body)
        self.assertIn("return true;", body)

        bad_manifest = self.root / "bad-manifest.json"
        bad_manifest.write_text('{"schemaVersion": 999, "scenarios": {}}', encoding="utf-8")
        with self.assertRaises(delta_film.DeltaFilmError):
            delta_film.load_manifest(bad_manifest)


if __name__ == "__main__":
    unittest.main()
