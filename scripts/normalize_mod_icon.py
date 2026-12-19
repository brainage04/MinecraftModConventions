#!/usr/bin/env python3
"""Normalizes a mod icon to the universal 512x512 PNG and syncs its in-jar copies.

usage: normalize_mod_icon.py REPO [--source PATH] [--check]

docs/icon/icon.png is the master: a 512x512 8-bit RGBA non-interlaced PNG no larger than
524288 bytes. Every in-jar assets/<mod_id>/icon.png is written byte-identical to it.
A larger square master is downscaled with Lanczos; an icon smaller than 512x512 is refused
because upscaling it would blur it. Use --source to create or replace docs/icon/icon.png from
another master. With --check nothing is written; exit status 1 means a copy would change.
"""
from __future__ import annotations

import argparse
import hashlib
import io
import sys
from pathlib import Path

import conventions_check

ICON_SIZE = conventions_check.ICON_SIZE
MAX_ICON_BYTES = conventions_check.MAX_ICON_BYTES


def sha256(data: bytes) -> str:
    return hashlib.sha256(data).hexdigest()


def png_summary(data: bytes) -> str:
    if len(data) >= 24 and data[:8] == conventions_check.PNG_SIGNATURE:
        width = int.from_bytes(data[16:20], "big")
        height = int.from_bytes(data[20:24], "big")
        return f"{width}x{height} {len(data)} bytes sha256 {sha256(data)}"
    return f"{len(data)} bytes sha256 {sha256(data)}"


def normalized_png(source: Path) -> bytes:
    try:
        raw = source.read_bytes()
    except OSError as exc:
        raise SystemExit(f"Cannot read {source}: {exc}") from exc
    if len(raw) >= 24 and raw[:8] == conventions_check.PNG_SIGNATURE:
        width = int.from_bytes(raw[16:20], "big")
        height = int.from_bytes(raw[20:24], "big")
        if width != height:
            raise SystemExit(f"{source}: {width}x{height} is not square; provide a square master")
        if width < ICON_SIZE:
            raise SystemExit(
                f"{source}: {width}x{height} is smaller than {ICON_SIZE}x{ICON_SIZE}; "
                "refusing to upscale a low-resolution icon. Regenerate the master at 512x512 or larger."
            )
        if conventions_check.png_icon_problem(str(source), raw) is None:
            return raw
    try:
        from PIL import Image
    except ImportError as exc:
        raise SystemExit(
            "Pillow is required to resize icons; install Pillow or run with PYTHONPATH set to a Pillow site-packages"
        ) from exc
    try:
        with Image.open(io.BytesIO(raw)) as image:
            width, height = image.size
            if width != height:
                raise SystemExit(f"{source}: {width}x{height} is not square; provide a square master")
            if width < ICON_SIZE or height < ICON_SIZE:
                raise SystemExit(
                    f"{source}: {width}x{height} is smaller than {ICON_SIZE}x{ICON_SIZE}; "
                    "refusing to upscale a low-resolution icon. Regenerate the master at 512x512 or larger."
                )
            converted = image.convert("RGBA")
            if (width, height) != (ICON_SIZE, ICON_SIZE):
                converted = converted.resize((ICON_SIZE, ICON_SIZE), Image.Resampling.LANCZOS)
            buffer = io.BytesIO()
            converted.save(buffer, format="PNG", optimize=True, compress_level=9)
            data = buffer.getvalue()
    except OSError as exc:
        raise SystemExit(f"Cannot read {source}: {exc}") from exc
    problem = conventions_check.png_icon_problem(str(source), data)
    if problem:
        raise SystemExit(problem)
    return data


def base_targets(repo: Path) -> list[Path]:
    docs = repo / "docs" / "icon"
    variant_names = set()
    if docs.is_dir():
        for path in docs.glob("icon-*.png"):
            match = conventions_check.ICON_VARIANT.match(path.name)
            if match:
                variant_names.add(match.group(1))
    return [
        path for path in conventions_check.resource_icons(repo)
        if path.relative_to(repo).parts[0] not in variant_names
    ]


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(prog="normalize_mod_icon.py", add_help=False, allow_abbrev=False)
    parser.error = lambda message: (print(__doc__, file=sys.stderr), sys.exit(2))  # type: ignore[assignment]  # return type differs from argparse.error
    parser.add_argument("repo")
    parser.add_argument("--source")
    parser.add_argument("--check", action="store_true")
    args = parser.parse_args(argv)

    repo = Path(args.repo).resolve()
    docs_icon = repo / "docs" / "icon" / "icon.png"
    planned: dict[Path, bytes] = {}
    messages: list[str] = []

    source_data: bytes | None = None
    if args.source:
        source = Path(args.source)
        if not source.is_absolute():
            candidate = repo / source
            source = candidate if candidate.exists() else Path.cwd() / source
        if not source.is_file():
            print(f"{repo}: source icon {source} does not exist", file=sys.stderr)
            return 1
        source_data = normalized_png(source)
        had_docs = docs_icon.is_file()
        if not had_docs or docs_icon.read_bytes() != source_data:
            planned[docs_icon] = source_data
            action = "new" if not had_docs else "normalized to"
            messages.append(f"{docs_icon.relative_to(repo)}: {action} {png_summary(source_data)} from {source}")
        for target in base_targets(repo):
            if not target.is_file() or target.read_bytes() != source_data:
                planned[target] = source_data
                messages.append(f"{target.relative_to(repo)}: sync {png_summary(source_data)}")
    elif not docs_icon.is_file():
        print(
            f"{repo}: docs/icon/icon.png is missing; pass --source with a >=512x512 master "
            "or regenerate the icon art first",
            file=sys.stderr,
        )
        return 1

    pairs = conventions_check.icon_pairs(repo)
    if not pairs and source_data is None:
        print(f"{repo}: docs/icon/icon.png could not be paired with in-jar icons", file=sys.stderr)
        return 1
    for docs_path, targets in pairs:
        if docs_path == docs_icon and source_data is not None:
            if not targets:
                print(
                    f"{repo}: docs/icon/icon.png has no in-jar assets/<mod_id>/icon.png copy",
                    file=sys.stderr,
                )
                return 1
            continue
        docs_relative = docs_path.relative_to(repo).as_posix()
        data = docs_path.read_bytes()
        if conventions_check.png_icon_problem(docs_relative, data) is not None:
            data = normalized_png(docs_path)
            planned[docs_path] = data
            messages.append(f"{docs_relative}: normalized to {png_summary(data)}")
        if not targets:
            print(
                f"{repo}: {docs_relative} has no in-jar assets/<mod_id>/icon.png copy",
                file=sys.stderr,
            )
            return 1
        for target in targets:
            if not target.is_file() or target.read_bytes() != data:
                planned[target] = data
                messages.append(f"{target.relative_to(repo)}: sync {png_summary(data)}")

    if args.check:
        for message in messages:
            print(f"would update {message}")
        if messages:
            return 1
        print(f"{repo}: icons are normalized")
        return 0
    for path, data in planned.items():
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(data)
    for message in messages:
        print(message)
    if not messages:
        print(f"{repo}: icons are already normalized")
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
