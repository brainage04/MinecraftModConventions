#!/usr/bin/env python3
"""Verifies that a showcase recording meets MMC's quality and settings standard.

usage: verify_recording.py VIDEO.mp4 [META.json] [--options OPTIONS.txt]
                           [--min-unique-fps 12.0] [--allow-software-renderer]
                           [--width 1920] [--height 1080] [--fps 30]
                           [--gui-scale 3] [--fov 70]
                           [--overlay-version 2] [--json]

Checks:
  1. Video geometry & nominal FPS (ffprobe): 1920x1080 at 30 fps by default.
  2. Effective unique-FPS gate (ffmpeg -vf mpdecimate): rejects software-crawl recordings
     whose duplicated frames yield low real unique FPS (e.g. 4.8 fps) while passing true
     30 fps showcase takes.
  3. Hardware renderer check (from metadata glRenderer / boundaries.perfRenderer): rejects
     software rasterizers (llvmpipe, softpipe, swrast, Microsoft Basic Render) unless
     --allow-software-renderer is explicitly passed.
  4. Settings consistency (from metadata and optional options.txt): enforces consistent
     guiScale (3), showcase profile, default FOV (70), fovEffectScale (0.0), and matching
     MMC overlayStandardVersion (when present in metadata).

Exits 0 when every check passes, 1 when any quality gate fails, and 2 on invalid arguments
or missing/malformed inputs.
"""
from __future__ import annotations

import argparse
import json
import math
import re
import subprocess
import sys
from pathlib import Path
from typing import Any

EXIT_PASS = 0
EXIT_FAIL = 1
EXIT_INPUT_ERROR = 2

SHOWCASE_WIDTH = 1920
SHOWCASE_HEIGHT = 1080
SHOWCASE_FPS = 30
SHOWCASE_FPS_TOLERANCE = 1.0
SHOWCASE_GUI_SCALE = 3
SHOWCASE_FOV = 70
SHOWCASE_FOV_EFFECT_SCALE = 0.0
SHOWCASE_PROFILE = "showcase"
DEFAULT_MIN_UNIQUE_FPS = 12.0
OVERLAY_STANDARD_VERSION = "2"

PROGRESS_FRAME_RE = re.compile(r"^frame=\s*(\d+)\s*$", re.MULTILINE)
SOFTWARE_RENDERER_RE = re.compile(
    r"llvmpipe|softpipe|swrast|software rasterizer|microsoft basic render",
    re.IGNORECASE,
)


class InputError(ValueError):
    """Raised when inputs are missing, unreadable, or malformed."""


def probe_video_stream(video_path: Path) -> dict[str, Any]:
    if not video_path.is_file():
        raise InputError(f"Video file does not exist: {video_path}")
    command = [
        "ffprobe", "-v", "error", "-count_frames", "-select_streams", "v:0",
        "-show_entries", "stream=width,height,nb_read_frames,duration:format=duration",
        "-of", "json", str(video_path),
    ]
    result = subprocess.run(command, capture_output=True, text=True)
    if result.returncode != 0:
        raise InputError(f"ffprobe failed on {video_path}: {result.stderr.strip()}")
    try:
        payload = json.loads(result.stdout)
    except ValueError as error:
        raise InputError(f"ffprobe returned invalid JSON for {video_path}: {error}") from error
    streams = payload.get("streams") or []
    if not streams:
        raise InputError(f"Video has no video stream: {video_path}")
    stream = streams[0]
    try:
        width = int(stream["width"])
        height = int(stream["height"])
        total_frames = int(stream["nb_read_frames"])
    except (KeyError, TypeError, ValueError) as error:
        raise InputError(f"ffprobe omitted stream geometry/frame count for {video_path}") from error
    raw_duration = stream.get("duration")
    if raw_duration in (None, "", "N/A"):
        raw_duration = (payload.get("format") or {}).get("duration")
    try:
        duration_s = float(raw_duration)
    except (TypeError, ValueError) as error:
        raise InputError(f"ffprobe omitted duration for {video_path}") from error
    if total_frames <= 0 or not math.isfinite(duration_s) or duration_s <= 0.0:
        raise InputError(f"Video {video_path} has invalid frames ({total_frames}) or duration ({duration_s})")
    return {
        "width": width,
        "height": height,
        "totalFrames": total_frames,
        "durationSeconds": round(duration_s, 3),
        "nominalFps": round(total_frames / duration_s, 2),
    }


def parse_mpdecimate_frames(progress_output: str) -> int:
    matches = PROGRESS_FRAME_RE.findall(progress_output or "")
    if not matches:
        raise InputError("ffmpeg mpdecimate produced no frame count")
    return int(matches[-1])


def measure_unique_fps(video_path: Path, video_info: dict[str, Any] | None = None) -> dict[str, Any]:
    info = video_info if video_info is not None else probe_video_stream(video_path)
    command = [
        "ffmpeg", "-v", "error", "-i", str(video_path),
        "-vf", "mpdecimate", "-fps_mode", "vfr",
        "-progress", "pipe:1", "-f", "null", "-",
    ]
    result = subprocess.run(command, capture_output=True, text=True)
    if result.returncode != 0:
        raise InputError(f"ffmpeg mpdecimate failed on {video_path}: {result.stderr.strip()}")
    unique_frames = parse_mpdecimate_frames(result.stdout)
    total_frames = info["totalFrames"]
    duration_s = info["durationSeconds"]
    return {
        "totalFrames": total_frames,
        "uniqueFrames": unique_frames,
        "droppedDuplicateFrames": max(0, total_frames - unique_frames),
        "durationSeconds": duration_s,
        "nominalFps": info["nominalFps"],
        "effectiveUniqueFps": round(unique_frames / duration_s, 2),
        "uniqueFrameRatio": round(unique_frames / total_frames, 4),
    }


def parse_options_file(options_path: Path) -> dict[str, str]:
    if not options_path.is_file():
        raise InputError(f"Options file does not exist: {options_path}")
    parsed: dict[str, str] = {}
    for line in options_path.read_text(encoding="utf-8", errors="replace").splitlines():
        if ":" not in line:
            continue
        key, value = line.split(":", 1)
        parsed[key.strip()] = value.strip()
    return parsed


def load_metadata(meta_path: Path) -> dict[str, Any]:
    if not meta_path.is_file():
        raise InputError(f"Metadata file does not exist: {meta_path}")
    try:
        data = json.loads(meta_path.read_text(encoding="utf-8"))
    except ValueError as error:
        raise InputError(f"Metadata file {meta_path} is not valid JSON: {error}") from error
    if not isinstance(data, dict):
        raise InputError(f"Metadata file {meta_path} must be a JSON object")
    return data


def is_software_renderer(renderer: str | None) -> bool:
    return bool(renderer and SOFTWARE_RENDERER_RE.search(renderer))


def resolve_meta_path(video_path: Path, explicit_meta: Path | None) -> Path | None:
    if explicit_meta is not None:
        return explicit_meta
    candidate = video_path.with_suffix(".json")
    return candidate if candidate.is_file() else None


def resolve_options_path(
    meta: dict[str, Any] | None,
    explicit_options: Path | None,
) -> Path | None:
    if explicit_options is not None:
        return explicit_options
    if meta:
        kept_run = meta.get("keptRunDirectory")
        if kept_run:
            candidate = Path(str(kept_run)) / "options.txt"
            if candidate.is_file():
                return candidate
    return None


def parse_int_value(raw: Any, label: str) -> int:
    try:
        return int(str(raw).strip())
    except (TypeError, ValueError) as error:
        raise InputError(f"{label} must be an integer, got {raw!r}") from error


def parse_float_value(raw: Any, label: str) -> float:
    try:
        value = float(str(raw).strip())
    except (TypeError, ValueError) as error:
        raise InputError(f"{label} must be a number, got {raw!r}") from error
    if not math.isfinite(value):
        raise InputError(f"{label} must be finite, got {raw!r}")
    return value


def verify_recording(
    video_path: Path,
    meta_path: Path | None = None,
    options_path: Path | None = None,
    *,
    expected_width: int = SHOWCASE_WIDTH,
    expected_height: int = SHOWCASE_HEIGHT,
    expected_fps: int = SHOWCASE_FPS,
    min_unique_fps: float = DEFAULT_MIN_UNIQUE_FPS,
    expected_gui_scale: int = SHOWCASE_GUI_SCALE,
    expected_fov: int = SHOWCASE_FOV,
    expected_overlay_version: str = OVERLAY_STANDARD_VERSION,
    allow_software_renderer: bool = False,
) -> dict[str, Any]:
    if min_unique_fps < 0.0 or not math.isfinite(min_unique_fps):
        raise InputError(f"min_unique_fps must be a non-negative finite number, got {min_unique_fps}")

    video_info = probe_video_stream(video_path)
    fps_info = measure_unique_fps(video_path, video_info)
    resolved_meta = resolve_meta_path(video_path, meta_path)
    meta = load_metadata(resolved_meta) if resolved_meta is not None else None
    resolved_options = resolve_options_path(meta, options_path)
    options = parse_options_file(resolved_options) if resolved_options is not None else None

    checks: list[dict[str, Any]] = []

    def record(name: str, passed: bool, detail: str) -> None:
        checks.append({"check": name, "status": "PASS" if passed else "FAIL", "detail": detail})

    # 1. Resolution
    res_ok = video_info["width"] == expected_width and video_info["height"] == expected_height
    record(
        "resolution",
        res_ok,
        f"{video_info['width']}x{video_info['height']} (expected {expected_width}x{expected_height})",
    )

    # 2. Nominal container FPS
    fps_ok = abs(video_info["nominalFps"] - expected_fps) <= SHOWCASE_FPS_TOLERANCE
    record(
        "nominal_fps",
        fps_ok,
        f"{video_info['nominalFps']:.2f} fps (expected {expected_fps} +/- {SHOWCASE_FPS_TOLERANCE:.1f})",
    )

    # 3. Effective unique FPS (mpdecimate)
    unique_ok = fps_info["effectiveUniqueFps"] >= min_unique_fps
    record(
        "effective_unique_fps",
        unique_ok,
        f"{fps_info['effectiveUniqueFps']:.2f} unique fps "
        f"({fps_info['uniqueFrames']}/{fps_info['totalFrames']} unique frames over "
        f"{fps_info['durationSeconds']:.2f}s; minimum {min_unique_fps:.1f} fps)",
    )

    # 4. Renderer / GPU check
    boundaries = (meta.get("boundaries") if isinstance(meta, dict) else None) or {}
    renderer = (
        (meta.get("glRenderer") if isinstance(meta, dict) else None)
        or boundaries.get("perfRenderer")
    )
    software_flag = str(boundaries.get("perfSoftwareRenderer", "")).strip().lower() == "true"
    software = software_flag or is_software_renderer(str(renderer) if renderer else None)
    if renderer is not None or software_flag:
        renderer_ok = allow_software_renderer or not software
        label = str(renderer) if renderer else "software rasterizer"
        note = " (allowed by flag)" if (software and allow_software_renderer) else ""
        record("renderer", renderer_ok, f"{label}{note}")

    # 5. Profile check
    if meta is not None and meta.get("profile") is not None:
        profile = str(meta["profile"])
        record("profile", profile == SHOWCASE_PROFILE, f"{profile!r} (expected {SHOWCASE_PROFILE!r})")

    # 6. guiScale consistency check across metadata, boundaries, and options.txt
    observed_scales: dict[str, int] = {}
    if meta is not None and meta.get("guiScale") is not None:
        observed_scales["metadata.guiScale"] = parse_int_value(meta["guiScale"], "metadata.guiScale")
    if boundaries.get("perfGuiScale") is not None:
        observed_scales["boundaries.perfGuiScale"] = parse_int_value(
            boundaries["perfGuiScale"], "boundaries.perfGuiScale"
        )
    if options is not None and "guiScale" in options:
        observed_scales["options.txt"] = parse_int_value(options["guiScale"], "options.txt guiScale")

    if observed_scales:
        mismatches = [
            f"{source}={value}" for source, value in observed_scales.items() if value != expected_gui_scale
        ]
        summary = ", ".join(f"{source}={value}" for source, value in observed_scales.items())
        record(
            "gui_scale",
            not mismatches,
            f"{summary} (expected {expected_gui_scale})",
        )

    # 7. FOV & fovEffectScale consistency check
    if boundaries.get("perfFov") is not None:
        fov = parse_int_value(boundaries["perfFov"], "boundaries.perfFov")
        record("fov", fov == expected_fov, f"{fov} (expected {expected_fov})")
    if boundaries.get("perfFovEffectScale") is not None:
        fov_scale = parse_float_value(boundaries["perfFovEffectScale"], "boundaries.perfFovEffectScale")
        record(
            "fov_effect_scale",
            abs(fov_scale - SHOWCASE_FOV_EFFECT_SCALE) <= 1e-6,
            f"{fov_scale:.2f} (expected {SHOWCASE_FOV_EFFECT_SCALE:.2f})",
        )

    # 8. Overlay standard version check
    overlay_version = (
        (meta.get("overlayStandardVersion") if isinstance(meta, dict) else None)
        or boundaries.get("perfOverlayStandardVersion")
    )
    if overlay_version is not None:
        ver_str = str(overlay_version).strip()
        record(
            "overlay_standard_version",
            ver_str == expected_overlay_version,
            f"{ver_str!r} (expected {expected_overlay_version!r})",
        )

    failed = [check for check in checks if check["status"] != "PASS"]
    return {
        "video": str(video_path),
        "metadata": str(resolved_meta) if resolved_meta is not None else None,
        "options": str(resolved_options) if resolved_options is not None else None,
        "passed": not failed,
        "videoInfo": video_info,
        "effectiveFrameRate": fps_info,
        "checks": checks,
    }


def format_report(report: dict[str, Any]) -> str:
    lines = [
        f"Recording verification: {'PASS' if report['passed'] else 'FAIL'} ({report['video']})",
    ]
    for check in report["checks"]:
        lines.append(f"  [{check['status']}] {check['check']}: {check['detail']}")
    return "\n".join(lines)


def build_parser() -> argparse.ArgumentParser:
    parser = argparse.ArgumentParser(
        description="Verify showcase recording effective unique FPS, resolution, renderer, and guiScale consistency."
    )
    parser.add_argument("video", type=Path, help="Path to the recorded MP4 file.")
    parser.add_argument(
        "meta",
        nargs="?",
        type=Path,
        default=None,
        help="Optional recording metadata JSON (defaults to <video>.json if present).",
    )
    parser.add_argument("--options", type=Path, default=None, help="Optional Minecraft options.txt to cross-check.")
    parser.add_argument(
        "--min-unique-fps",
        type=float,
        default=DEFAULT_MIN_UNIQUE_FPS,
        help=f"Minimum effective unique FPS via mpdecimate (default {DEFAULT_MIN_UNIQUE_FPS}).",
    )
    parser.add_argument(
        "--allow-software-renderer",
        action="store_true",
        help="Do not fail when metadata reports a software rasterizer such as llvmpipe.",
    )
    parser.add_argument("--width", type=int, default=SHOWCASE_WIDTH, help=f"Expected width (default {SHOWCASE_WIDTH}).")
    parser.add_argument(
        "--height", type=int, default=SHOWCASE_HEIGHT, help=f"Expected height (default {SHOWCASE_HEIGHT})."
    )
    parser.add_argument("--fps", type=int, default=SHOWCASE_FPS, help=f"Expected nominal FPS (default {SHOWCASE_FPS}).")
    parser.add_argument(
        "--gui-scale", type=int, default=SHOWCASE_GUI_SCALE, help=f"Expected guiScale (default {SHOWCASE_GUI_SCALE})."
    )
    parser.add_argument("--fov", type=int, default=SHOWCASE_FOV, help=f"Expected FOV (default {SHOWCASE_FOV}).")
    parser.add_argument(
        "--overlay-version",
        default=OVERLAY_STANDARD_VERSION,
        help=f"Expected overlay standard version (default {OVERLAY_STANDARD_VERSION}).",
    )
    parser.add_argument("--json", action="store_true", help="Print structured JSON output.")
    return parser


def main(argv: list[str] | None = None) -> int:
    parser = build_parser()
    args = parser.parse_args(argv)
    try:
        report = verify_recording(
            args.video,
            args.meta,
            args.options,
            expected_width=args.width,
            expected_height=args.height,
            expected_fps=args.fps,
            min_unique_fps=args.min_unique_fps,
            expected_gui_scale=args.gui_scale,
            expected_fov=args.fov,
            expected_overlay_version=args.overlay_version,
            allow_software_renderer=args.allow_software_renderer,
        )
    except InputError as error:
        print(f"error: {error}", file=sys.stderr)
        return EXIT_INPUT_ERROR
    if args.json:
        print(json.dumps(report, indent=2))
    else:
        print(format_report(report))
    return EXIT_PASS if report["passed"] else EXIT_FAIL


if __name__ == "__main__":
    sys.exit(main())
