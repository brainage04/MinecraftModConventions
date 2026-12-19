from __future__ import annotations

import struct
import zlib
from pathlib import Path

import pytest

import normalize_mod_icon


def png_bytes(width: int = 512, height: int = 512, *, padding: int = 0) -> bytes:
    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xffffffff)

    row = b"\x00" + b"\x00" * (width * 4)
    header = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    parts = [b"\x89PNG\r\n\x1a\n", chunk(b"IHDR", header), chunk(b"IDAT", zlib.compress(row * height))]
    if padding:
        parts.append(chunk(b"tEXt", b"note\x00" + b"a" * padding))
    parts.append(chunk(b"IEND", b""))
    return b"".join(parts)


def write(path: Path, data: bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    path.write_bytes(data)


def test_source_replaces_existing_docs_icon_and_syncs_base_and_variant_targets(tmp_path: Path) -> None:
    repo = tmp_path / "mod"
    old = png_bytes(padding=0)
    source = png_bytes(padding=4)
    variant = png_bytes(padding=8)
    write(repo / "docs/icon/icon.png", old)
    write(repo / "docs/icon/icon-speedrun.png", variant)
    write(repo / "src/main/resources/assets/mod/icon.png", old)
    write(repo / "speedrun/src/main/resources/assets/mod/icon.png", old)
    write(repo / "source.png", source)

    assert normalize_mod_icon.main([str(repo), "--source", "source.png"]) == 0

    assert (repo / "docs/icon/icon.png").read_bytes() == source
    assert (repo / "src/main/resources/assets/mod/icon.png").read_bytes() == source
    assert (repo / "docs/icon/icon-speedrun.png").read_bytes() == variant
    assert (repo / "speedrun/src/main/resources/assets/mod/icon.png").read_bytes() == variant


def test_source_creates_missing_docs_icon(tmp_path: Path) -> None:
    repo = tmp_path / "mod"
    source = png_bytes(padding=4)
    write(repo / "src/main/resources/assets/mod/icon.png", png_bytes(padding=0))
    write(repo / "source.png", source)

    assert normalize_mod_icon.main([str(repo), "--source", str(repo / "source.png")]) == 0

    assert (repo / "docs/icon/icon.png").read_bytes() == source
    assert (repo / "src/main/resources/assets/mod/icon.png").read_bytes() == source


def test_refuses_to_upscale_icon_smaller_than_512(tmp_path: Path) -> None:
    repo = tmp_path / "mod"
    small = png_bytes(128, 128)
    write(repo / "docs/icon/icon.png", small)
    write(repo / "src/main/resources/assets/mod/icon.png", small)
    write(repo / "small.png", small)

    with pytest.raises(SystemExit) as exc:
        normalize_mod_icon.main([str(repo)])
    assert "smaller than 512x512" in str(exc.value)
    assert (repo / "docs/icon/icon.png").read_bytes() == small

    with pytest.raises(SystemExit) as exc:
        normalize_mod_icon.main([str(repo), "--source", "small.png"])
    assert "smaller than 512x512" in str(exc.value)


def test_check_reports_and_writes_nothing_until_normalized(tmp_path: Path, capsys: pytest.CaptureFixture[str]) -> None:
    repo = tmp_path / "mod"
    docs_icon = png_bytes(padding=0)
    target_icon = png_bytes(padding=8)
    write(repo / "docs/icon/icon.png", docs_icon)
    write(repo / "src/main/resources/assets/mod/icon.png", target_icon)

    assert normalize_mod_icon.main([str(repo), "--check"]) == 1
    assert "would update" in capsys.readouterr().out
    assert (repo / "src/main/resources/assets/mod/icon.png").read_bytes() == target_icon

    assert normalize_mod_icon.main([str(repo)]) == 0
    assert (repo / "src/main/resources/assets/mod/icon.png").read_bytes() == docs_icon
    assert normalize_mod_icon.main([str(repo), "--check"]) == 0
    assert "icons are normalized" in capsys.readouterr().out
