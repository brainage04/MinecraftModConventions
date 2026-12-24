#!/usr/bin/env python3
"""Delta-review film pipeline for MinecraftModConventions showcase recordings.

Splits a showcase recording into per-scenario clips (`01_<slug>.mp4`, `02_<slug>.mp4`, ...),
compares each scenario against a per-mod approved-scenarios manifest using two layers
(source/overlay SHA-256 + ffmpeg SSIM perceptual similarity), concatenates ONLY the CHANGED
scenarios into `changed-only.mp4`, and records approvals atomically via `--approve`.

usage:
  # Split, classify against manifest, and assemble changed-only.mp4:
  delta_film.py VIDEO.mp4 --manifest approved-scenarios.json --out OUT_DIR
                [--stages STAGES.json | --log CLIENT.log --meta META.json]
                [--mod NAME] [--overlay-version 2]
                (--source PATH ... | --scenario-source STAGE=PATH[:METHOD] ...)

  # Approve a round's clips (from a previous delta-report.json or directly from VIDEO.mp4):
  delta_film.py --approve --manifest approved-scenarios.json --report OUT_DIR/delta-report.json
                [--mod NAME] [--round LABEL] [--scenarios STAGE1,STAGE2]
"""
from __future__ import annotations

import argparse
import contextlib
import fcntl
import hashlib
import json
import math
import os
import re
import shutil
import subprocess
import sys
import tempfile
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
# A clip is asked to start this fraction of a frame interval before its first frame and to end this far after its last.
# ffmpeg keeps a frame whose time is at or after `-ss` and less than `-to - -ss` after the first kept frame's time.
# Half a frame leaves a tie: probing 30 fps parts cut at `pts - 0.5 / fps` and `pts + 0.5 / fps` gave one frame too
# many for some first frames and not for others. A quarter frame left every probed part (30 and 60 fps, first frames
# 0 to 140) at exactly the planned frames.
CUT_MARGIN_FRAMES = 0.25
VIDEO_CODEC_ARGS = ("-c:v", "libx264", "-preset", "medium", "-crf", "18", "-pix_fmt", "yuv420p")
# A part is read once more for its final clip, so it is lossless and the clip is compressed once.
PART_CODEC_ARGS = ("-c:v", "libx264", "-preset", "ultrafast", "-qp", "0", "-pix_fmt", "yuv420p")

STATUS_CHANGED = "CHANGED"
STATUS_UNCHANGED = "UNCHANGED"

SKIPPED_DIRS = frozenset({".git", ".gradle", "build", "__pycache__", ".idea", ".vscode"})
SLUG_UNSAFE_RE = re.compile(r"[^a-z0-9]+")
SHA256_HEX_RE = re.compile(r"^[0-9a-f]{64}$")
SSIM_ALL_RE = re.compile(r"SSIM\s+Y:[0-9.]+\s+.*?\bAll:([0-9.]+)")


class DeltaFilmError(ValueError):
    """Raised when inputs, manifests, hashes, or media probes are missing or invalid."""


def slugify(stage_id: str) -> str:
    cleaned = SLUG_UNSAFE_RE.sub("_", stage_id.strip().lower()).strip("_")
    if not cleaned:
        raise DeltaFilmError(f"Stage id {stage_id!r} produces an empty slug")
    return cleaned


def short_hash(text: str) -> str:
    return hashlib.sha256(text.encode("utf-8")).hexdigest()[:8]


def sha256_file(path: Path) -> str:
    digest = hashlib.sha256()
    with path.open("rb") as handle:
        for chunk in iter(lambda: handle.read(65536), b""):
            digest.update(chunk)
    return digest.hexdigest()


def atomic_write_json(path: Path, payload: dict[str, Any]) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    fd, tmp_name = tempfile.mkstemp(prefix=f".{path.name}.", suffix=".tmp", dir=path.parent)
    tmp = Path(tmp_name)
    try:
        with os.fdopen(fd, "w", encoding="utf-8") as handle:
            handle.write(json.dumps(payload, indent=2) + "\n")
        os.replace(tmp, path)
    except Exception:
        tmp.unlink(missing_ok=True)
        raise


@contextlib.contextmanager
def manifest_lock(manifest_path: Path):
    manifest_dir = manifest_path.resolve().parent
    lock_path = manifest_dir / ".approved-clips.lock"
    try:
        manifest_dir.mkdir(parents=True, exist_ok=True)
        lock_file = lock_path.open("a+", encoding="utf-8")
    except OSError as error:
        raise DeltaFilmError(f"Failed to open approval lock {lock_path}: {error}") from error
    try:
        try:
            fcntl.flock(lock_file.fileno(), fcntl.LOCK_EX)
        except OSError as error:
            raise DeltaFilmError(f"Failed to acquire approval lock {lock_path}: {error}") from error
        try:
            yield
        finally:
            fcntl.flock(lock_file.fileno(), fcntl.LOCK_UN)
    finally:
        lock_file.close()


def call_media(fn: Any, *args: Any, context: str, **kwargs: Any) -> Any:
    try:
        return fn(*args, **kwargs)
    except DeltaFilmError:
        raise
    except SystemExit as error:
        if error.code == 0:
            raise
        raise DeltaFilmError(f"{context} failed: {error}") from error
    except subprocess.CalledProcessError as error:
        stderr = (error.stderr or "").strip()
        detail = f": {stderr}" if stderr else ""
        raise DeltaFilmError(f"{context} failed (exit {error.returncode}){detail}") from error
    except (FileNotFoundError, OSError, ValueError, TypeError, KeyError) as error:
        raise DeltaFilmError(f"{context} failed: {error}") from error


def parse_strict_int(value: Any, field: str, context: str) -> int:
    if isinstance(value, bool) or not isinstance(value, int):
        raise DeltaFilmError(f"{context}: field {field!r} must be an integer, got {value!r}")
    return value


def run_ffmpeg(command: list[str], context: str) -> subprocess.CompletedProcess[str]:
    try:
        return subprocess.run(command, check=True, capture_output=True, text=True)
    except subprocess.CalledProcessError as error:
        stderr = (error.stderr or "").strip()
        raise DeltaFilmError(f"{context} failed (exit {error.returncode}): {stderr}") from error
    except (FileNotFoundError, OSError) as error:
        raise DeltaFilmError(f"{context} failed: {error}") from error


def probe_clip(path: Path) -> dict[str, Any]:
    if not path.is_file():
        raise DeltaFilmError(f"Clip does not exist: {path}")
    try:
        result = subprocess.run(
            [
                "ffprobe", "-v", "error", "-count_frames", "-select_streams", "v:0",
                "-show_entries", "stream=width,height,nb_read_frames,duration",
                "-of", "json", str(path),
            ],
            capture_output=True,
            text=True,
        )
    except (FileNotFoundError, OSError) as error:
        raise DeltaFilmError(f"ffprobe failed on {path}: {error}") from error
    if result.returncode != 0:
        raise DeltaFilmError(f"ffprobe failed on {path}: {result.stderr.strip()}")
    try:
        payload = json.loads(result.stdout)
    except ValueError as error:
        raise DeltaFilmError(f"ffprobe returned invalid JSON for {path}: {error}") from error
    streams = payload.get("streams") or []
    if not streams:
        raise DeltaFilmError(f"Clip has no video stream: {path}")
    stream = streams[0]
    raw_duration = stream.get("duration")
    if raw_duration in (None, "", "N/A"):
        raise DeltaFilmError(f"ffprobe omitted video stream duration for {path}")
    try:
        return {
            "width": int(stream["width"]),
            "height": int(stream["height"]),
            "frameCount": int(stream["nb_read_frames"]),
            "durationSeconds": round(float(raw_duration), 3),
        }
    except (KeyError, TypeError, ValueError) as error:
        raise DeltaFilmError(f"ffprobe returned malformed stream metadata for {path}: {error}") from error


def mask_java_comments_and_strings(source_text: str) -> str:
    """Returns a same-length string with Java comments, strings, char literals, and text blocks blanked out."""
    out = list(source_text)
    length = len(source_text)
    index = 0
    in_string = False
    in_text_block = False
    in_char = False
    in_line_comment = False
    in_block_comment = False
    escaped = False
    while index < length:
        ch = source_text[index]
        nxt = source_text[index + 1] if index + 1 < length else ""
        tri = source_text[index:index + 3]
        if in_line_comment:
            if ch == "\n":
                in_line_comment = False
            else:
                out[index] = " "
        elif in_block_comment:
            if ch == "*" and nxt == "/":
                out[index] = " "
                out[index + 1] = " "
                in_block_comment = False
                index += 1
            elif ch != "\n":
                out[index] = " "
        elif in_text_block:
            if escaped:
                if ch != "\n":
                    out[index] = " "
                escaped = False
            elif ch == "\\":
                out[index] = " "
                escaped = True
            elif tri == '"""':
                out[index] = " "
                out[index + 1] = " "
                out[index + 2] = " "
                in_text_block = False
                index += 2
            elif ch != "\n":
                out[index] = " "
        elif in_string:
            if escaped:
                if ch != "\n":
                    out[index] = " "
                escaped = False
            elif ch == "\\":
                out[index] = " "
                escaped = True
            elif ch == '"':
                out[index] = " "
                in_string = False
            elif ch != "\n":
                out[index] = " "
        elif in_char:
            if escaped:
                if ch != "\n":
                    out[index] = " "
                escaped = False
            elif ch == "\\":
                out[index] = " "
                escaped = True
            elif ch == "'":
                out[index] = " "
                in_char = False
            elif ch != "\n":
                out[index] = " "
        else:
            if ch == "/" and nxt == "/":
                out[index] = " "
                out[index + 1] = " "
                in_line_comment = True
                index += 1
            elif ch == "/" and nxt == "*":
                out[index] = " "
                out[index + 1] = " "
                in_block_comment = True
                index += 1
            elif tri == '"""':
                out[index] = " "
                out[index + 1] = " "
                out[index + 2] = " "
                in_text_block = True
                index += 2
            elif ch == '"':
                out[index] = " "
                in_string = True
            elif ch == "'":
                out[index] = " "
                in_char = True
        index += 1
    return "".join(out)


def scan_balanced(source_text: str, start_index: int, open_ch: str, close_ch: str, initial_depth: int) -> int:
    """Returns the index immediately after the matching close_ch, respecting Java comments, strings, and text blocks."""
    length = len(source_text)
    index = start_index
    depth = initial_depth
    in_string = False
    in_text_block = False
    in_char = False
    in_line_comment = False
    in_block_comment = False
    escaped = False
    while index < length and depth > 0:
        ch = source_text[index]
        nxt = source_text[index + 1] if index + 1 < length else ""
        tri = source_text[index:index + 3]
        if in_line_comment:
            if ch == "\n":
                in_line_comment = False
        elif in_block_comment:
            if ch == "*" and nxt == "/":
                in_block_comment = False
                index += 1
        elif in_text_block:
            if escaped:
                escaped = False
            elif ch == "\\":
                escaped = True
            elif tri == '"""':
                in_text_block = False
                index += 2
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
            elif tri == '"""':
                in_text_block = True
                index += 2
            elif ch == '"':
                in_string = True
            elif ch == "'":
                in_char = True
            elif ch == open_ch:
                depth += 1
            elif ch == close_ch:
                depth -= 1
        index += 1
    return index if depth == 0 else -1


def extract_java_method(source_text: str, method_name: str, source_path: Path) -> str:
    """Extracts all brace-balanced Java method declarations matching method_name, ignoring comments and string literals."""
    masked = mask_java_comments_and_strings(source_text)
    header_pattern = re.compile(
        rf"(?m)(?:^|[;{{}}])[ \t]*("
        rf"(?:@\w+(?:\([^)]*\))?[ \t\n]*)*"
        rf"(?:(?:public|private|protected|static|final|synchronized|abstract|default|strictfp)\s+)*"
        rf"(?:<[^;{{}}]+>\s+)?[\w$.<>\[\], ?]+\s+{re.escape(method_name)}\s*\()"
    )
    bodies: list[str] = []
    last_end = 0
    for match in header_pattern.finditer(masked):
        start = match.start(1)
        if start < last_end:
            continue
        after_params = scan_balanced(source_text, match.end(), "(", ")", 1)
        if after_params < 0:
            continue
        tail_match = re.match(r"\s*(?:throws\s+[^{};]+)?\{", masked[after_params:])
        if not tail_match:
            continue
        brace_start = after_params + tail_match.end() - 1
        after_body = scan_balanced(source_text, brace_start + 1, "{", "}", 1)
        if after_body < 0:
            raise DeltaFilmError(f"Unbalanced braces while reading method {method_name!r} in {source_path}")
        bodies.append(source_text[start:after_body])
        last_end = after_body
    if not bodies:
        raise DeltaFilmError(f"Method {method_name!r} not found in {source_path}")
    return "\n\n".join(bodies)


def checkout_independent_label(raw_path: Path, source_root: Path | None) -> str:
    if source_root is not None:
        try:
            return raw_path.resolve().relative_to(source_root.resolve()).as_posix()
        except ValueError as error:
            raise DeltaFilmError(f"Source path {raw_path} is outside --source-root {source_root}") from error
    return raw_path.resolve().name


def collect_files(paths: list[Path], source_root: Path | None = None) -> list[tuple[str, Path]]:
    collected: list[tuple[str, Path]] = []
    seen_labels: dict[str, Path] = {}
    for raw_path in paths:
        if not raw_path.exists():
            raise DeltaFilmError(f"Source path does not exist: {raw_path}")
        base_label = checkout_independent_label(raw_path, source_root)
        if raw_path.is_file():
            resolved = raw_path.resolve()
            prev = seen_labels.get(base_label)
            if prev is not None and prev != resolved:
                raise DeltaFilmError(
                    f"Duplicate source file label {base_label!r} for {prev} and {resolved}; pass --source-root"
                )
            seen_labels[base_label] = resolved
            collected.append((base_label, resolved))
        else:
            base = raw_path.resolve()
            dir_file_count = 0
            for dirpath, dirnames, filenames in os.walk(base):
                dirnames[:] = sorted(d for d in dirnames if d not in SKIPPED_DIRS)
                for filename in sorted(filenames):
                    file_path = Path(dirpath) / filename
                    rel = file_path.relative_to(base).as_posix()
                    label = f"{base_label}/{rel}"
                    prev = seen_labels.get(label)
                    if prev is not None and prev != file_path:
                        raise DeltaFilmError(
                            f"Duplicate source file label {label!r} for {prev} and {file_path}; pass --source-root"
                        )
                    seen_labels[label] = file_path
                    collected.append((label, file_path))
                    dir_file_count += 1
            if dir_file_count == 0:
                raise DeltaFilmError(f"Source directory contains no hashable files: {raw_path}")
    collected.sort(key=lambda item: item[0])
    return collected


def compute_source_hash(
    stage_id: str,
    overlay_version: str,
    shared_sources: list[Path],
    scenario_spec: str | None = None,
    source_root: Path | None = None,
) -> str:
    if not shared_sources and not scenario_spec:
        raise DeltaFilmError(
            f"Scenario {stage_id!r} has no source coverage; pass --source and/or --scenario-source"
        )
    digest = hashlib.sha256()
    digest.update(f"overlay_version={overlay_version}\n".encode("utf-8"))
    digest.update(f"stage_id={stage_id}\n".encode("utf-8"))

    for label, file_path in collect_files(shared_sources, source_root):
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
            label = checkout_independent_label(source_path, source_root)
            digest.update(f"scenario_method:{label}:{method_name}\n".encode("utf-8"))
            digest.update(body.encode("utf-8"))
            digest.update(b"\n")
        else:
            for label, file_path in collect_files([Path(scenario_spec)], source_root):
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


def require_matching_mod(manifest: dict[str, Any], requested_mod: str, manifest_path: Path) -> None:
    existing = str(manifest.get("mod") or "").strip()
    incoming = requested_mod.strip()
    if existing and incoming and existing != incoming:
        raise DeltaFilmError(
            f"Mod mismatch for manifest {manifest_path}: manifest belongs to {existing!r}, got {incoming!r}"
        )


def compute_ssim(new_clip: Path, ref_clip: Path) -> float:
    command = [
        "ffmpeg", "-v", "info",
        "-i", str(new_clip),
        "-i", str(ref_clip),
        "-lavfi", "[0:v][1:v]ssim",
        "-f", "null", "-",
    ]
    try:
        result = subprocess.run(command, capture_output=True, text=True)
    except (FileNotFoundError, OSError) as error:
        raise DeltaFilmError(f"ffmpeg ssim failed comparing {new_clip} and {ref_clip}: {error}") from error
    if result.returncode != 0:
        raise DeltaFilmError(f"ffmpeg ssim failed comparing {new_clip} and {ref_clip}: {result.stderr.strip()}")
    combined = result.stdout + "\n" + result.stderr
    matches = SSIM_ALL_RE.findall(combined)
    if not matches:
        raise DeltaFilmError(f"ffmpeg ssim produced no All score for {new_clip} vs {ref_clip}")
    return float(matches[-1])


def frame_count(video: Path) -> int:
    return int(subprocess.run([
        "ffprobe", "-v", "error", "-threads", "0", "-count_frames", "-select_streams", "v:0",
        "-show_entries", "stream=nb_read_frames", "-of", "csv=p=0", str(video),
    ], check=True, capture_output=True, text=True).stdout.strip())


def cut_part(video: Path, begin: float, finish: float, part: Path) -> None:
    run_ffmpeg(["ffmpeg", "-v", "error", "-y", "-copyts", "-ss", f"{begin:.3f}", "-to", f"{finish:.3f}", "-i", str(video),
                "-an", *PART_CODEC_ARGS, str(part)], f"cut {part.name}")


def cut_scenario_clip(
    source_video: Path,
    v_start_s: float,
    v_end_s: float,
    out_clip: Path,
    audio_info: tuple[str, str] | None,
    audio_spans: list[tuple[float, float]],
    min_audio_overlap_s: float,
) -> list[float]:
    """Cuts one self-contained scenario clip with synchronized audio and returns source-copyts frame times."""
    out_clip.parent.mkdir(parents=True, exist_ok=True)
    temp_video = out_clip.with_name(f".{out_clip.stem}-v.mp4")
    try:
        cut_part(source_video, v_start_s, v_end_s, temp_video)
        part_times = call_media(trim_stages.frame_times, temp_video, context=f"probe frame times of {out_clip.name}")
        part_end = call_media(trim_stages.video_end_seconds, temp_video, context=f"probe video duration of {out_clip.name}")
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
                *VIDEO_CODEC_ARGS, *trim_stages.AUDIO_CODEC_ARGS,
                "-movflags", "+faststart", str(out_clip),
            ]
            run_ffmpeg(command, f"mux clip {out_clip.name}")
        else:
            run_ffmpeg(
                [
                    "ffmpeg", "-v", "error", "-y", "-i", str(temp_video),
                    "-vf", "setpts=PTS-STARTPTS",
                    "-an", *VIDEO_CODEC_ARGS,
                    "-movflags", "+faststart", str(out_clip),
                ],
                f"normalize clip {out_clip.name}",
            )
        return part_times
    finally:
        temp_video.unlink(missing_ok=True)


def require_unique_stage_ids(stage_ids: list[str]) -> None:
    seen: set[str] = set()
    duplicates: list[str] = []
    for stage_id in stage_ids:
        if stage_id in seen and stage_id not in duplicates:
            duplicates.append(stage_id)
        seen.add(stage_id)
    if duplicates:
        raise DeltaFilmError("Duplicate stage IDs are not supported in delta review: " + ", ".join(duplicates))


def scenario_windows_from_stages_json(video_path: Path, stages_json_path: Path) -> list[tuple[str, float, float]]:
    if not stages_json_path.is_file():
        raise DeltaFilmError(f"Stages manifest does not exist: {stages_json_path}")
    try:
        stages = json.loads(stages_json_path.read_text(encoding="utf-8"))
    except ValueError as error:
        raise DeltaFilmError(f"Invalid JSON in {stages_json_path}: {error}") from error
    if not isinstance(stages, list) or not stages:
        raise DeltaFilmError(f"Stages manifest {stages_json_path} must be a non-empty list")

    pts = call_media(trim_stages.frame_times, video_path, context=f"probe frame times of {video_path}")
    if not pts:
        raise DeltaFilmError(f"Video {video_path} contains no frames")
    interval = trim_stages.frame_interval(pts) or (1.0 / 30.0)
    margin = CUT_MARGIN_FRAMES * interval
    video_end = call_media(trim_stages.video_end_seconds, video_path, context=f"probe video duration of {video_path}")

    windows: list[tuple[str, float, float]] = []
    for entry in stages:
        if not isinstance(entry, dict) or not {"stage", "startFrame", "endFrameExclusive"} <= set(entry):
            raise DeltaFilmError(f"Malformed stage entry in {stages_json_path}: {entry!r}")
        raw_stage = entry["stage"]
        if not isinstance(raw_stage, str) or not raw_stage.strip():
            raise DeltaFilmError(f"Malformed stage id in {stages_json_path}: {raw_stage!r}")
        stage_id = raw_stage
        start_frame = parse_strict_int(entry["startFrame"], "startFrame", f"Stage {stage_id!r} in {stages_json_path}")
        end_exclusive = parse_strict_int(
            entry["endFrameExclusive"], "endFrameExclusive", f"Stage {stage_id!r} in {stages_json_path}"
        )
        if start_frame < 0 or end_exclusive <= start_frame or end_exclusive > len(pts):
            raise DeltaFilmError(
                f"Stage {stage_id!r} frame range [{start_frame}, {end_exclusive}) out of bounds for {len(pts)} frames"
            )
        begin_s = max(0.0, pts[start_frame] - margin)
        last_frame = end_exclusive - 1
        end_s = min(video_end + margin, pts[last_frame] + margin)
        windows.append((stage_id, begin_s, end_s))
    require_unique_stage_ids([w[0] for w in windows])
    return windows


def raw_stage_plan(
    video_path: Path,
    log_path: Path,
    meta_path: Path,
) -> dict[str, Any]:
    if not log_path.is_file():
        raise DeltaFilmError(f"Client log does not exist: {log_path}")
    if not meta_path.is_file():
        raise DeltaFilmError(f"Recording metadata does not exist: {meta_path}")
    try:
        meta = json.loads(meta_path.read_text(encoding="utf-8"))
        video_start_ms = float(meta["boundaries"]["selectedStartEpochSeconds"]) * trim_stages.MILLIS_PER_SECOND
    except (ValueError, KeyError, TypeError) as error:
        raise DeltaFilmError(f"Malformed recording metadata {meta_path}: {error}") from error
    spans = call_media(trim_stages.stage_spans, log_path.read_text(errors="replace"), context=f"parse stage spans from {log_path}")
    require_unique_stage_ids([stage for _, _, stage in spans])
    events_path = call_media(trim_stages.events_path_for, meta, meta_path, context=f"locate event log for {meta_path}")
    events = call_media(trim_stages.read_event_log, events_path, context=f"read event log {events_path}")
    call_media(trim_stages.check_coverage, events, spans, context=f"check event coverage for {log_path}")
    pushes = trim_stages.caption_pushes(events)
    pts = call_media(trim_stages.frame_times, video_path, context=f"probe frame times of {video_path}")
    if not pts:
        raise DeltaFilmError(f"Video {video_path} contains no frames")
    frames = call_media(frame_count, video_path, context=f"probe frame count of {video_path}")
    if len(pts) != frames:
        raise DeltaFilmError(f"{video_path} has {frames} frames but ffprobe lists {len(pts)} packets")
    record_path = call_media(trim_stages.record_path_for, meta, meta_path, context=f"locate caption record for {meta_path}")
    record = call_media(trim_stages.read_caption_record, record_path, frames, context=f"read caption record {record_path}")
    call_media(trim_stages.check_record_ids, record, pushes, context=f"check caption ids for {record_path}")
    frame_ms = [video_start_ms + p * trim_stages.MILLIS_PER_SECOND for p in pts]
    interval = trim_stages.frame_interval(pts)
    margin = CUT_MARGIN_FRAMES * interval
    lives = [trim_stages.live_caption(events, start_ms, stage) for start_ms, _, stage in spans]
    windows, failures = trim_stages.windows_from(spans, lives, pushes, record, frame_ms, video_start_ms)
    source_end = call_media(trim_stages.video_end_seconds, video_path, context=f"probe video duration of {video_path}")
    # Fail before cutting if any stage's end marker + TRAIL exceeds the source recording (R2).
    tail_failures = [
        f"R2 FAIL stage {stage}: the recording ends at {source_end:.2f} s, before its end marker plus "
        f"the {trim_stages.TRAIL:.2f} s tail ({finish:.2f} s)"
        for _, finish, stage, *_ in sorted(windows, key=lambda window: window[:5])
        if finish > source_end
    ]
    all_failures = failures + tail_failures
    if all_failures:
        raise DeltaFilmError("Raw stage validation failed: " + "; ".join(all_failures))

    cut_windows: list[tuple[str, float, float, list[Any]]] = []
    for window in windows:
        begin, finish, stage, _, last = window[:5]
        end = pts[last] + margin if 0 <= last < len(pts) else finish
        cut_windows.append((stage, begin, end, window))
    return {
        "cut_windows": cut_windows,
        "pts": pts,
        "pushes": pushes,
        "record": record,
        "frame_ms": frame_ms,
    }


def split_scenarios(
    video_path: Path,
    clips_dir: Path,
    *,
    stages_json_path: Path | None = None,
    log_path: Path | None = None,
    meta_path: Path | None = None,
) -> list[dict[str, Any]]:
    if not video_path.is_file():
        raise DeltaFilmError(f"Video file does not exist: {video_path}")
    if (log_path is None) != (meta_path is None):
        raise DeltaFilmError("Raw mode requires both --log and --meta together.")
    if stages_json_path is not None and (log_path is not None or meta_path is not None):
        raise DeltaFilmError("Provide either --stages or (--log and --meta), not both.")

    raw_plan: dict[str, Any] | None = None
    if stages_json_path is not None:
        windows = [(s, b, e, None) for s, b, e in scenario_windows_from_stages_json(video_path, stages_json_path)]
    elif log_path is not None and meta_path is not None:
        raw_plan = raw_stage_plan(video_path, log_path, meta_path)
        windows = raw_plan["cut_windows"]
    else:
        default_stages = video_path.with_suffix(".stages.json")
        if default_stages.is_file():
            windows = [(s, b, e, None) for s, b, e in scenario_windows_from_stages_json(video_path, default_stages)]
        else:
            raise DeltaFilmError(
                "Provide --stages STAGES.json (or place <video>.stages.json beside the video), "
                "or provide both --log and --meta."
            )

    audio_info = call_media(trim_stages.audio_stream_info, video_path, context=f"probe audio stream of {video_path}")
    if audio_info is not None:
        rate, _ = audio_info
        audio_spans = call_media(
            trim_stages.audio_frame_spans, video_path, int(rate), context=f"probe audio spans of {video_path}"
        )
        min_overlap = trim_stages.MIN_AUDIO_OVERLAP_SAMPLES / int(rate)
    else:
        audio_spans = []
        min_overlap = 0.0

    clips_dir.mkdir(parents=True, exist_ok=True)
    clips: list[dict[str, Any]] = []
    endpoint_errors: list[str] = []
    for index, (stage_id, begin_s, end_s, raw_window) in enumerate(windows, start=1):
        slug = slugify(stage_id)
        clip_path = clips_dir / f"{index:02d}_{slug}.mp4"
        part_times = cut_scenario_clip(video_path, begin_s, end_s, clip_path, audio_info, audio_spans, min_overlap)
        if raw_plan is not None and raw_window is not None:
            endpoint_errors.extend(
                trim_stages.endpoint_failures(
                    raw_window,
                    [trim_stages.nearest_frame(raw_plan["pts"], seconds) for seconds in part_times],
                    raw_plan["pushes"],
                    raw_plan["record"],
                    raw_plan["frame_ms"],
                )
            )
        info = probe_clip(clip_path)
        clips.append({
            "index": index,
            "stageId": stage_id,
            "slug": slug,
            "clipPath": str(clip_path),
            "clipSha256": sha256_file(clip_path),
            **info,
        })
    if endpoint_errors:
        raise DeltaFilmError("Raw clip endpoint validation failed: " + "; ".join(endpoint_errors))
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
    expected_ref_sha = str(approved_entry.get("clipSha256") or "")
    ref_path: Path | None = None
    if ref_raw:
        candidate = Path(str(ref_raw))
        ref_path = candidate if candidate.is_absolute() else (manifest_dir / candidate)

    ssim_raw: float | None = None
    visual_reason: str | None = None
    if ref_path is None or not ref_path.is_file():
        visual_reason = "reference clip missing"
    elif not expected_ref_sha or sha256_file(ref_path) != expected_ref_sha:
        visual_reason = "reference clip hash mismatch"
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
                ssim_raw = compute_ssim(Path(clip_entry["clipPath"]), ref_path)
                base["ssim"] = round(ssim_raw, 4)
                if ssim_raw < SSIM_CHANGED_THRESHOLD:
                    visual_reason = f"visual SSIM {ssim_raw:.5f} < {SSIM_CHANGED_THRESHOLD:.2f}"
                elif ssim_raw < SSIM_UNCHANGED_THRESHOLD:
                    visual_reason = (
                        f"visual SSIM {ssim_raw:.5f} below {SSIM_UNCHANGED_THRESHOLD:.2f} unchanged threshold"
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
        "reason": f"source unchanged, SSIM {ssim_raw:.5f} >= {SSIM_UNCHANGED_THRESHOLD:.2f}",
    }


def concatenate_clips(clip_paths: list[Path], out_path: Path) -> None:
    if not clip_paths:
        out_path.unlink(missing_ok=True)
        return
    out_path.parent.mkdir(parents=True, exist_ok=True)
    audio_infos = [
        call_media(trim_stages.audio_stream_info, path, context=f"probe audio stream of {path}") for path in clip_paths
    ]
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
            *VIDEO_CODEC_ARGS, *trim_stages.AUDIO_CODEC_ARGS,
            "-movflags", "+faststart", str(out_path),
        ]
    else:
        filters.append(f"{''.join(concat_inputs)}concat=n={len(clip_paths)}:v=1:a=0[v]")
        command += [
            "-filter_complex", ";".join(filters),
            "-map", "[v]",
            *VIDEO_CODEC_ARGS,
            "-movflags", "+faststart", str(out_path),
        ]
    run_ffmpeg(command, f"concatenate {len(clip_paths)} clips into {out_path.name}")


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
    source_root: Path | None = None,
) -> dict[str, Any]:
    manifest = load_manifest(manifest_path)
    require_matching_mod(manifest, mod_name, manifest_path)

    shared = shared_sources or []
    per_scenario = scenario_sources or {}

    out_dir.mkdir(parents=True, exist_ok=True)
    clips_dir = out_dir / "clips"
    clips = split_scenarios(
        video_path,
        clips_dir,
        stages_json_path=stages_json_path,
        log_path=log_path,
        meta_path=meta_path,
    )

    stage_ids = [clip["stageId"] for clip in clips]
    unknown_mappings = sorted(set(per_scenario) - set(stage_ids))
    if unknown_mappings:
        raise DeltaFilmError(
            "Unknown stage(s) in --scenario-source: " + ", ".join(unknown_mappings)
        )
    if not shared:
        uncovered = [sid for sid in stage_ids if sid not in per_scenario]
        if uncovered:
            raise DeltaFilmError(
                "Missing source coverage for scenario(s): " + ", ".join(uncovered)
                + ". Pass --source PATH and/or --scenario-source STAGE=PATH[:METHOD]."
            )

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
            source_root=source_root,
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


REQUIRED_REPORT_SCENARIO_FIELDS = frozenset({
    "stageId",
    "slug",
    "clipPath",
    "clipSha256",
    "sourceHash",
    "overlayVersion",
    "width",
    "height",
    "frameCount",
    "durationSeconds",
})


def validate_report_scenario(entry: Any, report_path: Path) -> None:
    if not isinstance(entry, dict):
        raise DeltaFilmError(f"Malformed scenario entry in {report_path}: {entry!r}")
    missing = sorted(REQUIRED_REPORT_SCENARIO_FIELDS - set(entry))
    if missing:
        raise DeltaFilmError(
            f"Malformed scenario entry in {report_path}: missing {', '.join(missing)}"
        )
    stage_id = entry["stageId"]
    if not isinstance(stage_id, str) or not stage_id.strip():
        raise DeltaFilmError(f"Malformed stageId in {report_path}: {stage_id!r}")
    expected_slug = slugify(stage_id)
    if not isinstance(entry["slug"], str) or entry["slug"] != expected_slug:
        raise DeltaFilmError(
            f"Malformed slug for {stage_id!r} in {report_path}: expected {expected_slug!r}, got {entry['slug']!r}"
        )
    if not isinstance(entry["clipPath"], str) or not entry["clipPath"].strip():
        raise DeltaFilmError(f"Malformed clipPath for {stage_id!r} in {report_path}: {entry['clipPath']!r}")
    for hash_field in ("clipSha256", "sourceHash"):
        value = entry[hash_field]
        if not isinstance(value, str) or not SHA256_HEX_RE.fullmatch(value):
            raise DeltaFilmError(f"Malformed {hash_field} for {stage_id!r} in {report_path}: {value!r}")
    overlay = entry["overlayVersion"]
    if not isinstance(overlay, str) or not overlay.strip():
        raise DeltaFilmError(f"Malformed overlayVersion for {stage_id!r} in {report_path}: {overlay!r}")
    for int_field in ("width", "height", "frameCount"):
        value = parse_strict_int(entry[int_field], int_field, f"Scenario {stage_id!r} in {report_path}")
        if value <= 0:
            raise DeltaFilmError(
                f"Scenario {stage_id!r} in {report_path}: field {int_field!r} must be positive, got {value!r}"
            )
    duration = entry["durationSeconds"]
    bad_duration_msg = (
        f"Scenario {stage_id!r} in {report_path}: field 'durationSeconds' must be finite and positive, got {duration!r}"
    )
    if isinstance(duration, bool) or not isinstance(duration, (int, float)):
        raise DeltaFilmError(bad_duration_msg)
    try:
        duration_float = float(duration)
    except OverflowError as error:
        raise DeltaFilmError(bad_duration_msg) from error
    if not math.isfinite(duration_float) or duration_float <= 0:
        raise DeltaFilmError(bad_duration_msg)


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
    try:
        report = json.loads(report_path.read_text(encoding="utf-8"))
    except ValueError as error:
        raise DeltaFilmError(f"Delta report {report_path} is not valid JSON: {error}") from error
    if not isinstance(report, dict):
        raise DeltaFilmError(f"Delta report {report_path} must be a JSON object")
    scenarios = report.get("scenarios")
    if not isinstance(scenarios, list) or not scenarios:
        raise DeltaFilmError(f"Delta report {report_path} contains no scenarios")
    for entry in scenarios:
        validate_report_scenario(entry, report_path)

    require_unique_stage_ids([item["stageId"] for item in scenarios])
    known_ids = {item["stageId"] for item in scenarios}
    if selected_stages is not None:
        unknown = sorted(selected_stages - known_ids)
        if unknown:
            raise DeltaFilmError(f"Unknown scenario(s) in --scenarios: {', '.join(unknown)}")

    cli_mod = mod_name.strip()
    report_mod = str(report.get("mod") or "").strip()
    if cli_mod and report_mod and cli_mod != report_mod:
        raise DeltaFilmError(
            f"Mod mismatch between --mod {cli_mod!r} and report mod {report_mod!r}"
        )

    with manifest_lock(manifest_path):
        manifest = load_manifest(manifest_path)
        require_matching_mod(manifest, cli_mod, manifest_path)
        require_matching_mod(manifest, report_mod, manifest_path)
        effective_mod = cli_mod or report_mod

        to_approve: list[tuple[dict[str, Any], Path, str]] = []
        for item in scenarios:
            stage_id = item["stageId"]
            if selected_stages is not None and stage_id not in selected_stages:
                continue
            src_clip = Path(str(item["clipPath"]))
            if not src_clip.is_file():
                raise DeltaFilmError(f"Cannot approve {stage_id!r}: clip file missing at {src_clip}")
            expected_sha = item["clipSha256"]
            actual_sha = sha256_file(src_clip)
            if actual_sha != expected_sha:
                raise DeltaFilmError(
                    f"Cannot approve {stage_id!r}: clip at {src_clip} changed after report generation "
                    f"(expected {expected_sha[:12]}, got {actual_sha[:12]})"
                )
            to_approve.append((item, src_clip, actual_sha))

        manifest_dir = manifest_path.resolve().parent
        ref_dir = manifest_dir / "approved-clips"
        now_iso = datetime.now(timezone.utc).strftime("%Y-%m-%dT%H:%M:%SZ")
        created_files: list[Path] = []
        updated_scenarios = dict(manifest["scenarios"])
        try:
            ref_dir.mkdir(parents=True, exist_ok=True)
            for item, src_clip, actual_sha in to_approve:
                stage_id = item["stageId"]
                slug = item["slug"]
                dest_name = f"{slug}-{short_hash(stage_id)}-{actual_sha[:8]}.mp4"
                dest_clip = ref_dir / dest_name
                existed_before = dest_clip.exists()
                needs_write = (not dest_clip.is_file()) or (sha256_file(dest_clip) != actual_sha)
                if needs_write:
                    fd, tmp_name = tempfile.mkstemp(prefix=f".{dest_name}.", suffix=".tmp", dir=ref_dir)
                    os.close(fd)
                    tmp_clip = Path(tmp_name)
                    try:
                        shutil.copy2(src_clip, tmp_clip)
                        staged_sha = sha256_file(tmp_clip)
                        if staged_sha != actual_sha:
                            raise DeltaFilmError(
                                f"Cannot approve {stage_id!r}: clip at {src_clip} changed during staging "
                                f"(expected {actual_sha[:12]}, got {staged_sha[:12]})"
                            )
                        os.replace(tmp_clip, dest_clip)
                        if not existed_before:
                            created_files.append(dest_clip)
                    finally:
                        tmp_clip.unlink(missing_ok=True)
                updated_scenarios[stage_id] = {
                    "stageId": stage_id,
                    "slug": slug,
                    "sourceHash": item["sourceHash"],
                    "overlayVersion": item["overlayVersion"],
                    "clipPath": f"approved-clips/{dest_name}",
                    "clipSha256": actual_sha,
                    "width": item["width"],
                    "height": item["height"],
                    "frameCount": item["frameCount"],
                    "durationSeconds": item["durationSeconds"],
                    "approvedAt": now_iso,
                    "round": round_label,
                }

            new_manifest = dict(manifest)
            new_manifest["scenarios"] = updated_scenarios
            if effective_mod:
                new_manifest["mod"] = effective_mod
            new_manifest["overlayStandardVersion"] = report.get("overlayStandardVersion", OVERLAY_STANDARD_VERSION)
            atomic_write_json(manifest_path, new_manifest)
        except Exception as error:
            rollback_errors: list[str] = []
            for created in created_files:
                try:
                    created.unlink(missing_ok=True)
                except OSError as unlink_error:
                    rollback_errors.append(f"{created}: {unlink_error}")
            suffix = f" (rollback errors: {'; '.join(rollback_errors)})" if rollback_errors else ""
            if isinstance(error, DeltaFilmError):
                if suffix:
                    raise DeltaFilmError(f"{error}{suffix}") from error
                raise
            if isinstance(error, OSError):
                raise DeltaFilmError(f"Failed to write approval for {manifest_path}: {error}{suffix}") from error
            raise

    return {
        "manifest": str(manifest_path),
        "approvedCount": len(to_approve),
        "totalApprovedScenarios": len(updated_scenarios),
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
    parser.add_argument("--source-root", type=Path, default=None, help="Optional root directory for portable relative source labels.")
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
                    source_root=args.source_root,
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
            source_root=args.source_root,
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
