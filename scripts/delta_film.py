#!/usr/bin/env python3
"""Delta-review film pipeline for MinecraftModConventions showcase recordings.

Splits a showcase recording into per-scenario clips (`01_<slug>.mp4`, `02_<slug>.mp4`, ...),
compares each scenario against a per-mod approved-scenarios manifest using two layers
(source/overlay hash + ffmpeg SSIM perceptual similarity), concatenates ONLY the CHANGED
scenarios into `changed-only.mp4`, and records approvals via `--approve`.

usage:
  # Split, classify against manifest, and assemble changed-only.mp4:
  delta_film.py VIDEO.mp4 --manifest approved-scenarios.json --out OUT_DIR
                [--stages STAGES.json | --log CLIENT.log --meta META.json]
                [--mod NAME] [--overlay-version 2]
                [--source PATH ...] [--scenario-source STAGE=PATH[:METHOD] ...]

  # Approve a round's clips (from a previous delta-report.json or directly from VIDEO.mp4):
  delta_film.py --approve --manifest approved-scenarios.json --report OUT_DIR/delta-report.json
                [--round LABEL] [--scenarios STAGE1,STAGE2]
"""
from __future__ import annotations

import argparse
import hashlib
import json
import os
import re
import shutil
import subprocess
import sys
from datetime import datetime, timezone
from pathlib import Path
from typing import Any

import trim_stages

EXIT_OK = 0
EXIT_INPUT_ERROR = 2

MANIFEST_SCHEMA_VERSION = 1
OVERLAY_STANDARD_VERSION = "2"

SSIM_CHANGED_THRESHOLD = 0.98
SSIM_UNCHANGED_THRESHOLD = 0.99
MAX_FRAME_COUNT_DRIFT_RATIO = 0.05
MIN_FRAME_COUNT_DRIFT_FRAMES = 3

STATUS_CHANGED = "CHANGED"
STATUS_UNCHANGED = "UNCHANGED"

SKIPPED_DIRS = frozenset({".git", ".gradle", "build", "__pycache__", ".idea", ".vscode"})
SLUG_UNSAFE_RE = re.compile(r"[^a-z0-9]+")
SSIM_ALL_RE = re.compile(r"SSIM\s+Y:[0-9.]+\s+.*?\bAll:([0-9.]+)")


class DeltaFilmError(ValueError):
    """Raised when inputs, manifests, or media probes are missing or invalid."""


def slugify(stage_id: str) -> str:
    cleaned = SLUG_UNSAFE_RE.sub("_", stage_id.strip().lower()).strip("_")
    if not cleaned:
        raise DeltaFilmError(f"Stage id {stage_id!r} produces an empty slug")
    return cleaned


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()


def atomic_write_json(path: Path, payload: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    tmp = path.with_name(f".{path.name}.tmp.{os.getpid()}")
    tmp.write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    os.replace(tmp, path)


def probe_clip(path: Path) -> dict[str, Any]:
    if not path.is_file():
        raise DeltaFilmError(f"Clip does not exist: {path}")
    result = subprocess.run(
        [
            "ffprobe", "-v", "error", "-count_frames", "-select_streams", "v:0",
            "-show_entries", "stream=width,height,nb_read_frames,duration:format=duration",
            "-of", "json", str(path),
        ],
        capture_output=True,
        text=True,
    )
    if result.returncode != 0:
        raise DeltaFilmError(f"ffprobe failed on {path}: {result.stderr.strip()}")
    payload = json.loads(result.stdout)
    streams = payload.get("streams") or []
    if not streams:
        raise DeltaFilmError(f"Clip has no video stream: {path}")
    stream = streams[0]
    raw_duration = stream.get("duration")
    if raw_duration in (None, "", "N/A"):
        raw_duration = (payload.get("format") or {}).get("duration")
    return {
        "width": int(stream["width"]),
        "height": int(stream["height"]),
        "frameCount": int(stream["nb_read_frames"]),
        "durationSeconds": round(float(raw_duration), 3),
    }


def extract_java_method(source_text: str, method_name: str, source_path: Path) -> str:
    """Extracts a brace-balanced Java method declaration by name for per-scenario source hashing."""
    header_pattern = re.compile(
        rf"(?m)^[ \t]*(?:@\w+(?:\([^)]*\))?[ \t\n]*)*"
        rf"(?:(?:public|private|protected|static|final|synchronized|abstract|default|strictfp)\s+)*"
        rf"(?:<[^;{{}}]+>\s+)?[\w$.<>\[\], ?]+\s+{re.escape(method_name)}\s*\("
    )
    length = len(source_text)
    for match in header_pattern.finditer(source_text):
        start = match.start()
        paren_depth = 1
        index = match.end()
        in_string = False
        in_char = False
        in_line_comment = False
        in_block_comment = False
        escaped = False
        while index < length and paren_depth > 0:
            ch = source_text[index]
            nxt = source_text[index + 1] if index + 1 < length else ""
            if in_line_comment:
                if ch == "\n":
                    in_line_comment = False
            elif in_block_comment:
                if ch == "*" and nxt == "/":
                    in_block_comment = False
                    index += 1
            elif in_string:
                if escaped:
                    escaped = False
                elif ch == "\\":
                    escaped = True
                elif ch == '"':
                    in_string = False
            elif in_char:
                if escaped:
                    escaped = False
                elif ch == "\\":
                    escaped = True
                elif ch == "'":
                    in_char = False
            else:
                if ch == "/" and nxt == "/":
                    in_line_comment = True
                    index += 1
                elif ch == "/" and nxt == "*":
                    in_block_comment = True
                    index += 1
                elif ch == '"':
                    in_string = True
                elif ch == "'":
                    in_char = True
                elif ch == "(":
                    paren_depth += 1
                elif ch == ")":
                    paren_depth -= 1
            index += 1
        if paren_depth != 0:
            continue
        tail_match = re.match(r"\s*(?:throws\s+[^{};]+)?\{", source_text[index:])
        if not tail_match:
            continue
        brace_start = index + tail_match.end() - 1
        depth = 0
        in_string = False
        in_char = False
        in_line_comment = False
        in_block_comment = False
        escaped = False
        pos = brace_start
        while pos < length:
            ch = source_text[pos]
            nxt = source_text[pos + 1] if pos + 1 < length else ""
            if in_line_comment:
                if ch == "\n":
                    in_line_comment = False
            elif in_block_comment:
                if ch == "*" and nxt == "/":
                    in_block_comment = False
                    pos += 1
            elif in_string:
                if escaped:
                    escaped = False
                elif ch == "\\":
                    escaped = True
                elif ch == '"':
                    in_string = False
            elif in_char:
                if escaped:
                    escaped = False
                elif ch == "\\":
                    escaped = True
                elif ch == "'":
                    in_char = False
            else:
                if ch == "/" and nxt == "/":
                    in_line_comment = True
                    pos += 1
                elif ch == "/" and nxt == "*":
                    in_block_comment = True
                    pos += 1
                elif ch == '"':
                    in_string = True
                elif ch == "'":
                    in_char = True
                elif ch == "{":
                    depth += 1
                elif ch == "}":
                    depth -= 1
                    if depth == 0:
                        return source_text[start:pos + 1]
            pos += 1
        raise DeltaFilmError(f"Unbalanced braces while reading method {method_name!r} in {source_path}")
    raise DeltaFilmError(f"Method {method_name!r} not found in {source_path}")


def collect_files(paths: list[Path]) -> list[tuple[str, Path]]:
    collected: list[tuple[str, Path]] = []
    for raw_path in paths:
        if not raw_path.exists():
            raise DeltaFilmError(f"Source path does not exist: {raw_path}")
        if raw_path.is_file():
            collected.append((raw_path.as_posix(), raw_path))
        else:
            base = raw_path.resolve()
            for dirpath, dirnames, filenames in os.walk(base):
                dirnames[:] = sorted(d for d in dirnames if d not in SKIPPED_DIRS)
                for filename in sorted(filenames):
                    file_path = Path(dirpath) / filename
                    rel = file_path.relative_to(base).as_posix()
                    collected.append((f"{raw_path.as_posix()}/{rel}", file_path))
    collected.sort(key=lambda item: (item[0], str(item[1])))
    return collected


def compute_source_hash(
    stage_id: str,
    overlay_version: str,
    shared_sources: list[Path],
    scenario_spec: str | None = None,
) -> str:
    digest = hashlib.sha256()
    digest.update(f"overlay_version={overlay_version}\n".encode("utf-8"))
    digest.update(f"stage_id={stage_id}\n".encode("utf-8"))

    for label, file_path in collect_files(shared_sources):
        digest.update(f"shared:{label}\n".encode("utf-8"))
        digest.update(file_path.read_bytes())
        digest.update(b"\n")

    if scenario_spec:
        if ":" in scenario_spec and not Path(scenario_spec).exists():
            path_part, method_name = scenario_spec.rsplit(":", 1)
            source_path = Path(path_part)
            if not source_path.is_file():
                raise DeltaFilmError(f"Scenario source file does not exist: {source_path}")
            body = extract_java_method(source_path.read_text(encoding="utf-8"), method_name, source_path)
            digest.update(f"scenario_method:{source_path.name}:{method_name}\n".encode("utf-8"))
            digest.update(body.encode("utf-8"))
            digest.update(b"\n")
        else:
            for label, file_path in collect_files([Path(scenario_spec)]):
                digest.update(f"scenario:{label}\n".encode("utf-8"))
                digest.update(file_path.read_bytes())
                digest.update(b"\n")

    return digest.hexdigest()


def load_manifest(manifest_path: Path) -> dict[str, Any]:
    if not manifest_path.exists():
        return {
            "schemaVersion": MANIFEST_SCHEMA_VERSION,
            "mod": "",
            "overlayStandardVersion": OVERLAY_STANDARD_VERSION,
            "scenarios": {},
        }
    try:
        data = json.loads(manifest_path.read_text(encoding="utf-8"))
    except ValueError as error:
        raise DeltaFilmError(f"Approved-scenarios manifest {manifest_path} is not valid JSON: {error}") from error
    if not isinstance(data, dict):
        raise DeltaFilmError(f"Approved-scenarios manifest {manifest_path} must be a JSON object")
    version = data.get("schemaVersion")
    if version != MANIFEST_SCHEMA_VERSION:
        raise DeltaFilmError(
            f"Unsupported manifest schemaVersion {version!r} in {manifest_path} "
            f"(expected {MANIFEST_SCHEMA_VERSION})"
        )
    scenarios = data.get("scenarios")
    if not isinstance(scenarios, dict):
        raise DeltaFilmError(f"Manifest {manifest_path} missing 'scenarios' object")
    return data


def compute_ssim(new_clip: Path, ref_clip: Path) -> float:
    command = [
        "ffmpeg", "-v", "info",
        "-i", str(new_clip),
        "-i", str(ref_clip),
        "-lavfi", "[0:v][1:v]ssim",
        "-f", "null", "-",
    ]
    result = subprocess.run(command, capture_output=True, text=True)
    if result.returncode != 0:
        raise DeltaFilmError(f"ffmpeg ssim failed comparing {new_clip} and {ref_clip}: {result.stderr.strip()}")
    combined = result.stdout + "\n" + result.stderr
    matches = SSIM_ALL_RE.findall(combined)
    if not matches:
        raise DeltaFilmError(f"ffmpeg ssim produced no All score for {new_clip} vs {ref_clip}")
    return float(matches[-1])


def cut_scenario_clip(
    source_video: Path,
    v_start_s: float,
    v_end_s: float,
    out_clip: Path,
    audio_info: tuple[str, str] | None,
    audio_spans: list[tuple[float, float]],
    min_audio_overlap_s: float,
) -> None:
    """Cuts one self-contained scenario clip with synchronized audio (or video-only if source has no audio)."""
    out_clip.parent.mkdir(parents=True, exist_ok=True)
    temp_video = out_clip.with_name(f".{out_clip.stem}-v.mp4")
    try:
        trim_stages.cut_clip(source_video, v_start_s, v_end_s, temp_video)
        part_times = trim_stages.frame_times(temp_video)
        part_end = trim_stages.video_end_seconds(temp_video)
        if not part_times:
            raise DeltaFilmError(f"Cut clip {out_clip.name} holds zero frames for window [{v_start_s:.3f}, {v_end_s:.3f}]")
        if part_end <= part_times[-1]:
            interval = trim_stages.frame_interval(part_times) or (1.0 / 30.0)
            part_end = part_times[-1] + interval
        v_start = float(f"{part_times[0]:.6f}")
        v_end = float(f"{part_end:.6f}")
        v_dur = max(0.0, v_end - v_start)

        if audio_info is not None:
            rate, layout = audio_info
            command = ["ffmpeg", "-v", "error", "-y", "-copyts", "-i", str(temp_video)]
            filters = ["[0:v]setpts=PTS-STARTPTS[v0]"]
            if trim_stages.audio_overlaps(audio_spans, v_start, v_end, min_audio_overlap_s):
                seek_start = max(0.0, v_start - trim_stages.AUDIO_SEEK_MARGIN_S)
                seek_end = v_end + trim_stages.AUDIO_SEEK_MARGIN_S
                command += ["-vn"]
                if seek_start > 0.0:
                    command += ["-ss", f"{seek_start:.6f}"]
                command += ["-to", f"{seek_end:.6f}", "-i", str(source_video)]
                filters.append(
                    f"[1:a]atrim=start={v_start:.6f}:end={v_end:.6f},"
                    f"asetpts=PTS-{v_start:.6f}/TB,aresample=first_pts=0,"
                    f"apad=whole_dur={v_dur:.6f}[a0]"
                )
            else:
                filters.append(f"anullsrc=r={rate}:cl={layout},atrim=duration={v_dur:.6f}[a0]")
            command += [
                "-filter_complex", ";".join(filters),
                "-map", "[v0]", "-map", "[a0]",
                *trim_stages.VIDEO_CODEC_ARGS, *trim_stages.AUDIO_CODEC_ARGS,
                "-movflags", "+faststart", str(out_clip),
            ]
            subprocess.run(command, check=True)
        else:
            subprocess.run(
                [
                    "ffmpeg", "-v", "error", "-y", "-i", str(temp_video),
                    "-vf", "setpts=PTS-STARTPTS",
                    "-an", *trim_stages.VIDEO_CODEC_ARGS,
                    "-movflags", "+faststart", str(out_clip),
                ],
                check=True,
            )
    finally:
        temp_video.unlink(missing_ok=True)


def scenario_windows_from_stages_json(video_path: Path, stages_json_path: Path) -> list[tuple[str, float, float]]:
    if not stages_json_path.is_file():
        raise DeltaFilmError(f"Stages manifest does not exist: {stages_json_path}")
    try:
        stages = json.loads(stages_json_path.read_text(encoding="utf-8"))
    except ValueError as error:
        raise DeltaFilmError(f"Invalid JSON in {stages_json_path}: {error}") from error
    if not isinstance(stages, list) or not stages:
        raise DeltaFilmError(f"Stages manifest {stages_json_path} must be a non-empty list")

    pts = trim_stages.frame_times(video_path)
    if not pts:
        raise DeltaFilmError(f"Video {video_path} contains no frames")
    interval = trim_stages.frame_interval(pts) or (1.0 / 30.0)
    margin = trim_stages.CUT_MARGIN_FRAMES * interval
    video_end = trim_stages.video_end_seconds(video_path)

    windows: list[tuple[str, float, float]] = []
    for entry in stages:
        stage_id = str(entry["stage"])
        start_frame = int(entry["startFrame"])
        end_exclusive = int(entry["endFrameExclusive"])
        if start_frame < 0 or end_exclusive <= start_frame or end_exclusive > len(pts):
            raise DeltaFilmError(
                f"Stage {stage_id!r} frame range [{start_frame}, {end_exclusive}) out of bounds for {len(pts)} frames"
            )
        begin_s = max(0.0, pts[start_frame] - margin)
        last_frame = end_exclusive - 1
        end_s = min(video_end + margin, pts[last_frame] + margin)
        windows.append((stage_id, begin_s, end_s))
    return windows


def scenario_windows_from_raw(
    video_path: Path,
    log_path: Path,
    meta_path: Path,
) -> list[tuple[str, float, float]]:
    if not log_path.is_file():
        raise DeltaFilmError(f"Client log does not exist: {log_path}")
    if not meta_path.is_file():
        raise DeltaFilmError(f"Recording metadata does not exist: {meta_path}")
    meta = json.loads(meta_path.read_text(encoding="utf-8"))
    video_start_ms = float(meta["boundaries"]["selectedStartEpochSeconds"]) * trim_stages.MILLIS_PER_SECOND
    spans = trim_stages.stage_spans(log_path.read_text(errors="replace"))
    events = trim_stages.read_event_log(trim_stages.events_path_for(meta, meta_path))
    trim_stages.check_coverage(events, spans)
    pushes = trim_stages.caption_pushes(events)
    pts = trim_stages.frame_times(video_path)
    frames = trim_stages.frame_count(video_path)
    if len(pts) != frames:
        raise DeltaFilmError(f"{video_path} has {frames} frames but ffprobe lists {len(pts)} packets")
    record = trim_stages.read_caption_record(trim_stages.record_path_for(meta, meta_path), frames)
    trim_stages.check_record_ids(record, pushes)
    frame_ms = [video_start_ms + p * trim_stages.MILLIS_PER_SECOND for p in pts]
    interval = trim_stages.frame_interval(pts)
    margin = trim_stages.CUT_MARGIN_FRAMES * interval
    lives = [trim_stages.live_caption(events, start_ms, stage) for start_ms, _, stage in spans]
    windows, failures = trim_stages.windows_from(spans, lives, pushes, record, frame_ms, video_start_ms)
    if failures:
        raise DeltaFilmError("Stage windowing failed: " + "; ".join(failures))
    result: list[tuple[str, float, float]] = []
    for begin, finish, stage, _, last, *_ in windows:
        end = pts[last] + margin if 0 <= last < len(pts) else finish
        result.append((stage, begin, end))
    return result


def split_scenarios(
    video_path: Path,
    clips_dir: Path,
    *,
    stages_json_path: Path | None = None,
    log_path: Path | None = None,
    meta_path: Path | None = None,
) -> list[dict[str, Any]]:
    if stages_json_path is not None:
        windows = scenario_windows_from_stages_json(video_path, stages_json_path)
    elif log_path is not None and meta_path is not None:
        windows = scenario_windows_from_raw(video_path, log_path, meta_path)
    else:
        default_stages = video_path.with_suffix(".stages.json")
        if default_stages.is_file():
            windows = scenario_windows_from_stages_json(video_path, default_stages)
        else:
            raise DeltaFilmError(
                "Provide --stages STAGES.json (or place <video>.stages.json beside the video), "
                "or provide both --log and --meta."
            )

    audio_info = trim_stages.audio_stream_info(video_path)
    if audio_info is not None:
        rate, _ = audio_info
        audio_spans = trim_stages.audio_frame_spans(video_path, int(rate))
        min_overlap = trim_stages.MIN_AUDIO_OVERLAP_SAMPLES / int(rate)
    else:
        audio_spans = []
        min_overlap = 0.0

    clips_dir.mkdir(parents=True, exist_ok=True)
    clips: list[dict[str, Any]] = []
    for index, (stage_id, begin_s, end_s) in enumerate(windows, start=1):
        slug = slugify(stage_id)
        clip_path = clips_dir / f"{index:02d}_{slug}.mp4"
        cut_scenario_clip(video_path, begin_s, end_s, clip_path, audio_info, audio_spans, min_overlap)
        info = probe_clip(clip_path)
        clips.append({
            "index": index,
            "stageId": stage_id,
            "slug": slug,
            "clipPath": str(clip_path),
            "clipSha256": sha256_file(clip_path),
            **info,
        })
    return clips


def classify_scenario(
    clip_entry: dict[str, Any],
    source_hash: str,
    overlay_version: str,
    approved_entry: dict[str, Any] | None,
    manifest_dir: Path,
) -> dict[str, Any]:
    base = {
        "index": clip_entry["index"],
        "stageId": clip_entry["stageId"],
        "slug": clip_entry["slug"],
        "clipPath": clip_entry["clipPath"],
        "clipSha256": clip_entry["clipSha256"],
        "width": clip_entry["width"],
        "height": clip_entry["height"],
        "frameCount": clip_entry["frameCount"],
        "durationSeconds": clip_entry["durationSeconds"],
        "sourceHash": source_hash,
        "overlayVersion": overlay_version,
        "ssim": None,
        "sourceChanged": True,
    }
    if approved_entry is None:
        return {
            **base,
            "status": STATUS_CHANGED,
            "action": "included",
            "reason": "new scenario (not yet approved)",
        }

    prev_overlay = str(approved_entry.get("overlayVersion", ""))
    prev_source = str(approved_entry.get("sourceHash", ""))
    overlay_changed = prev_overlay != overlay_version
    source_changed = overlay_changed or (prev_source != source_hash)
    base["sourceChanged"] = source_changed

    ref_raw = approved_entry.get("clipPath")
    ref_path: Path | None = None
    if ref_raw:
        candidate = Path(str(ref_raw))
        ref_path = candidate if candidate.is_absolute() else (manifest_dir / candidate)

    ssim_score: float | None = None
    visual_reason: str | None = None
    if ref_path is None or not ref_path.is_file():
        visual_reason = "reference clip missing"
    else:
        ref_info = probe_clip(ref_path)
        if ref_info["width"] != clip_entry["width"] or ref_info["height"] != clip_entry["height"]:
            visual_reason = (
                f"resolution changed: {ref_info['width']}x{ref_info['height']} -> "
                f"{clip_entry['width']}x{clip_entry['height']}"
            )
        else:
            ref_frames = ref_info["frameCount"]
            new_frames = clip_entry["frameCount"]
            allowed_drift = max(MIN_FRAME_COUNT_DRIFT_FRAMES, round(ref_frames * MAX_FRAME_COUNT_DRIFT_RATIO))
            if abs(new_frames - ref_frames) > allowed_drift:
                visual_reason = f"frame count changed: {ref_frames} -> {new_frames}"
            else:
                ssim_score = round(compute_ssim(Path(clip_entry["clipPath"]), ref_path), 4)
                base["ssim"] = ssim_score
                if ssim_score < SSIM_CHANGED_THRESHOLD:
                    visual_reason = f"visual SSIM {ssim_score:.4f} < {SSIM_CHANGED_THRESHOLD:.2f}"
                elif ssim_score < SSIM_UNCHANGED_THRESHOLD:
                    visual_reason = (
                        f"visual SSIM {ssim_score:.4f} below {SSIM_UNCHANGED_THRESHOLD:.2f} unchanged threshold"
                    )

    reasons: list[str] = []
    if overlay_changed:
        reasons.append(f"overlay version changed ({prev_overlay or 'none'} -> {overlay_version})")
    elif prev_source != source_hash:
        reasons.append("source hash changed")
    if visual_reason is not None:
        reasons.append(visual_reason)

    if reasons:
        return {
            **base,
            "status": STATUS_CHANGED,
            "action": "included",
            "reason": "; ".join(reasons),
        }
    return {
        **base,
        "status": STATUS_UNCHANGED,
        "action": "skipped",
        "reason": f"source unchanged, SSIM {ssim_score:.4f} >= {SSIM_UNCHANGED_THRESHOLD:.2f}",
    }


def concatenate_clips(clip_paths: list[Path], out_path: Path) -> None:
    if not clip_paths:
        out_path.unlink(missing_ok=True)
        return
    out_path.parent.mkdir(parents=True, exist_ok=True)
    audio_infos = [trim_stages.audio_stream_info(path) for path in clip_paths]
    any_audio = any(info is not None for info in audio_infos)
    sample_rate = next((info[0] for info in audio_infos if info is not None), "48000")
    channel_layout = next((info[1] for info in audio_infos if info is not None), "stereo")

    command = ["ffmpeg", "-v", "error", "-y"]
    for path in clip_paths:
        command += ["-i", str(path)]

    filters: list[str] = []
    concat_inputs: list[str] = []
    for index, (path, info) in enumerate(zip(clip_paths, audio_infos)):
        filters.append(f"[{index}:v]setpts=PTS-STARTPTS[v{index}]")
        if any_audio:
            if info is not None:
                filters.append(f"[{index}:a]asetpts=PTS-STARTPTS,aresample={sample_rate}[a{index}]")
            else:
                dur = probe_clip(path)["durationSeconds"]
                filters.append(f"anullsrc=r={sample_rate}:cl={channel_layout},atrim=duration={dur:.6f}[a{index}]")
            concat_inputs.append(f"[v{index}][a{index}]")
        else:
            concat_inputs.append(f"[v{index}]")

    if any_audio:
        filters.append(f"{''.join(concat_inputs)}concat=n={len(clip_paths)}:v=1:a=1[v][a]")
        command += [
            "-filter_complex", ";".join(filters),
            "-map", "[v]", "-map", "[a]",
            *trim_stages.VIDEO_CODEC_ARGS, *trim_stages.AUDIO_CODEC_ARGS,
            "-movflags", "+faststart", str(out_path),
        ]
    else:
        filters.append(f"{''.join(concat_inputs)}concat=n={len(clip_paths)}:v=1:a=0[v]")
        command += [
            "-filter_complex", ";".join(filters),
            "-map", "[v]",
            *trim_stages.VIDEO_CODEC_ARGS,
            "-movflags", "+faststart", str(out_path),
        ]
    subprocess.run(command, check=True)


def run_delta(
    video_path: Path,
    manifest_path: Path,
    out_dir: Path,
    *,
    stages_json_path: Path | None = None,
    log_path: Path | None = None,
    meta_path: Path | None = None,
    mod_name: str = "",
    overlay_version: str = OVERLAY_STANDARD_VERSION,
    shared_sources: list[Path] | None = None,
    scenario_sources: dict[str, str] | None = None,
) -> dict[str, Any]:
    manifest = load_manifest(manifest_path)
    out_dir.mkdir(parents=True, exist_ok=True)
    clips_dir = out_dir / "clips"
    clips = split_scenarios(
        video_path,
        clips_dir,
        stages_json_path=stages_json_path,
        log_path=log_path,
        meta_path=meta_path,
    )

    shared = shared_sources or []
    per_scenario = scenario_sources or {}
    approved_map = manifest.get("scenarios", {})
    manifest_dir = manifest_path.resolve().parent

    results: list[dict[str, Any]] = []
    for clip in clips:
        stage_id = clip["stageId"]
        source_hash = compute_source_hash(
            stage_id,
            overlay_version,
            shared,
            per_scenario.get(stage_id),
        )
        results.append(
            classify_scenario(
                clip,
                source_hash,
                overlay_version,
                approved_map.get(stage_id),
                manifest_dir,
            )
        )

    changed_clips = [Path(item["clipPath"]) for item in results if item["status"] == STATUS_CHANGED]
    changed_video = out_dir / "changed-only.mp4"
    concatenate_clips(changed_clips, changed_video)

    report = {
        "schemaVersion": MANIFEST_SCHEMA_VERSION,
        "mod": mod_name or manifest.get("mod", ""),
        "video": str(video_path),
        "manifest": str(manifest_path),
        "overlayStandardVersion": overlay_version,
        "changedCount": len(changed_clips),
        "unchangedCount": len(results) - len(changed_clips),
        "changedOnlyVideo": str(changed_video) if changed_clips else None,
        "scenarios": results,
    }
    atomic_write_json(out_dir / "delta-report.json", report)
    return report


def approve_scenarios(
    manifest_path: Path,
    report_path: Path,
    *,
    mod_name: str = "",
    round_label: str = "",
    selected_stages: set[str] | None = None,
) -> dict[str, Any]:
    if not report_path.is_file():
        raise DeltaFilmError(f"Delta report does not exist: {report_path}")
    report = json.loads(report_path.read_text(encoding="utf-8"))
    scenarios = report.get("scenarios")
    if not isinstance(scenarios, list) or not scenarios:
        raise DeltaFilmError(f"Delta report {report_path} contains no scenarios")

    known_ids = {item["stageId"] for item in scenarios}
    if selected_stages is not None:
        unknown = sorted(selected_stages - known_ids)
        if unknown:
            raise DeltaFilmError(f"Unknown scenario(s) in --scenarios: {', '.join(unknown)}")

    manifest = load_manifest(manifest_path)
    manifest_dir = manifest_path.resolve().parent
    ref_dir = manifest_dir / "approved-clips"
    ref_dir.mkdir(parents=True, exist_ok=True)

    now_iso = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
    approved_count = 0
    for item in scenarios:
        stage_id = item["stageId"]
        if selected_stages is not None and stage_id not in selected_stages:
            continue
        src_clip = Path(item["clipPath"])
        if not src_clip.is_file():
            raise DeltaFilmError(f"Cannot approve {stage_id!r}: clip file missing at {src_clip}")
        dest_name = f"{item['slug']}.mp4"
        dest_clip = ref_dir / dest_name
        shutil.copy2(src_clip, dest_clip)
        manifest["scenarios"][stage_id] = {
            "stageId": stage_id,
            "slug": item["slug"],
            "sourceHash": item["sourceHash"],
            "overlayVersion": item["overlayVersion"],
            "clipPath": f"approved-clips/{dest_name}",
            "clipSha256": sha256_file(dest_clip),
            "width": item["width"],
            "height": item["height"],
            "frameCount": item["frameCount"],
            "durationSeconds": item["durationSeconds"],
            "approvedAt": now_iso,
            "round": round_label,
        }
        approved_count += 1

    if mod_name:
        manifest["mod"] = mod_name
    elif report.get("mod"):
        manifest["mod"] = report["mod"]
    manifest["overlayStandardVersion"] = report.get("overlayStandardVersion", OVERLAY_STANDARD_VERSION)
    atomic_write_json(manifest_path, manifest)
    return {
        "manifest": str(manifest_path),
        "approvedCount": approved_count,
        "totalApprovedScenarios": len(manifest["scenarios"]),
        "round": round_label,
    }


def format_summary_table(report: dict[str, Any]) -> str:
    changed = report["changedCount"]
    unchanged = report["unchangedCount"]
    target = report["changedOnlyVideo"] or "(none; all scenarios unchanged)"
    lines = [f"Delta review summary ({changed} changed, {unchanged} unchanged -> {target}):"]
    scenarios = report["scenarios"]
    if not scenarios:
        return "\n".join(lines)

    name_w = max(len("Scenario"), max(len(item["stageId"]) for item in scenarios))
    header = f"{'#':<3} {'Scenario':<{name_w}}  {'Status':<9}  {'SSIM':<6}  {'Source':<9}  {'Action':<8}  Reason"
    lines.append(header)
    for item in scenarios:
        ssim_str = "-" if item["ssim"] is None else f"{item['ssim']:.4f}"
        src_str = "changed" if item["sourceChanged"] else "unchanged"
        lines.append(
            f"{item['index']:02d}  {item['stageId']:<{name_w}}  {item['status']:<9}  "
            f"{ssim_str:<6}  {src_str:<9}  {item['action']:<8}  {item['reason']}"
        )
    return "\n".join(lines)


def parse_scenario_sources(entries: list[str]) -> dict[str, str]:
    mapping: dict[str, str] = {}
    for entry in entries:
        if "=" not in entry:
            raise DeltaFilmError(f"--scenario-source must be STAGE=PATH[:METHOD], not {entry!r}")
        stage_id, spec = entry.split("=", 1)
        stage_id = stage_id.strip()
        spec = spec.strip()
        if not stage_id or not spec:
            raise DeltaFilmError(f"--scenario-source must be STAGE=PATH[:METHOD], not {entry!r}")
        mapping[stage_id] = spec
    return mapping


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Split showcase recordings into per-scenario clips, classify changed scenarios, and build changed-only.mp4."
    )
    parser.add_argument("video", nargs="?", type=Path, default=None, help="Showcase recording MP4 (for diff mode).")
    parser.add_argument("--manifest", type=Path, required=True, help="Per-mod approved-scenarios.json manifest path.")
    parser.add_argument("--out", type=Path, default=None, help="Output directory for clips, changed-only.mp4, and delta-report.json.")
    parser.add_argument("--stages", type=Path, default=None, help="Path to .stages.json from trim_stages.py.")
    parser.add_argument("--log", type=Path, default=None, help="Client log containing STAGE_START/STAGE_END markers (raw mode).")
    parser.add_argument("--meta", type=Path, default=None, help="Recording metadata JSON (raw mode).")
    parser.add_argument("--mod", default="", help="Mod name stored in manifest/report.")
    parser.add_argument(
        "--overlay-version",
        default=OVERLAY_STANDARD_VERSION,
        help=f"MMC overlay standard version (default {OVERLAY_STANDARD_VERSION}).",
    )
    parser.add_argument("--source", action="append", default=[], type=Path, help="Shared mod source file or directory to hash (repeatable).")
    parser.add_argument(
        "--scenario-source",
        action="append",
        default=[],
        metavar="STAGE=PATH[:METHOD]",
        help="Per-scenario source file or Java method (repeatable).",
    )
    parser.add_argument(
        "--approve",
        action="store_true",
        help="Record approval of scenario clips into the manifest (from --report or directly from VIDEO).",
    )
    parser.add_argument("--report", type=Path, default=None, help="Path to delta-report.json when running --approve.")
    parser.add_argument("--round", default="", help="Optional review round label stored with approval.")
    parser.add_argument(
        "--scenarios",
        default="",
        help="Optional comma-separated list of stage IDs to approve (defaults to all scenarios in the report).",
    )
    parser.add_argument("--json", action="store_true", help="Print structured JSON output.")
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        if args.approve:
            report_path = args.report
            if report_path is None:
                if args.video is None or args.out is None:
                    raise DeltaFilmError("--approve requires --report delta-report.json, or VIDEO with --out.")
                run_delta(
                    args.video,
                    args.manifest,
                    args.out,
                    stages_json_path=args.stages,
                    log_path=args.log,
                    meta_path=args.meta,
                    mod_name=args.mod,
                    overlay_version=args.overlay_version,
                    shared_sources=args.source,
                    scenario_sources=parse_scenario_sources(args.scenario_source),
                )
                report_path = args.out / "delta-report.json"
            selected = (
                {item.strip() for item in args.scenarios.split(",") if item.strip()}
                if args.scenarios.strip()
                else None
            )
            result = approve_scenarios(
                args.manifest,
                report_path,
                mod_name=args.mod,
                round_label=args.round,
                selected_stages=selected,
            )
            if args.json:
                print(json.dumps(result, indent=2))
            else:
                print(
                    f"Approved {result['approvedCount']} scenario(s) into {result['manifest']} "
                    f"(total approved: {result['totalApprovedScenarios']})"
                )
            return EXIT_OK

        if args.video is None or args.out is None:
            raise DeltaFilmError("Diff mode requires VIDEO and --out OUT_DIR.")

        report = run_delta(
            args.video,
            args.manifest,
            args.out,
            stages_json_path=args.stages,
            log_path=args.log,
            meta_path=args.meta,
            mod_name=args.mod,
            overlay_version=args.overlay_version,
            shared_sources=args.source,
            scenario_sources=parse_scenario_sources(args.scenario_source),
        )
        if args.json:
            print(json.dumps(report, indent=2))
        else:
            print(format_summary_table(report))
        return EXIT_OK
    except (DeltaFilmError, SystemExit) as error:
        if isinstance(error, SystemExit) and error.code == 0:
            return EXIT_OK
        print(f"error: {error}", file=sys.stderr)
        return EXIT_INPUT_ERROR


if __name__ == "__main__":
    sys.exit(main())
