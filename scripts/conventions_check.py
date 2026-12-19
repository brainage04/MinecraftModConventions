#!/usr/bin/env python3
"""Checks that a mod repository follows the shared conventions.

usage: conventions_check.py REPO [--name NAME] [--template TEMPLATE] [--github]

With --github: use gh to check that the About description names the current repository
and matches the description in each production mod manifest.

Always: the repository root and docs/ hold no todo or notes file. Work is tracked in GitHub issues
and pull requests, so a local list is deleted and its open items become issues.

Always, except in MinecraftModConventions itself: no history doc. The repository root and docs/ hold no Markdown file
with migration, moved, renamed, history, tombstone or replaces as a whole word of its name (getenchantinfo-migration.md,
MOVED.md, but not removed-features.md), and docs/ holds no copy of an MMC page (MODRINTH.md, RELEASE.md, GRADLE_RUN_TASKS.md,
CURSEFORGE.md), and no docs/ page that is a moved notice (at most 3 lines of text outside
headings and link targets, one saying has moved, moved to, now lives at, was renamed, replaced by or see instead).
CHANGELOG.md is exempt.

A repository with docs/icon/icon.png must ship that icon as a 512x512 8-bit RGBA
non-interlaced PNG no larger than 524288 bytes, and every in-jar copy at
assets/<mod_id>/icon.png must be byte-identical to it. A docs/icon/icon-<variant>.png
matches the in-jar copies under a top-level <variant>/ directory.

With --template: the workflow files, the Gradle wrapper, LICENSE, .editorconfig, .gitattributes and
.java-version are byte-identical to the template's. A repository that cannot follow one of them is
listed with its reason in conventions-exceptions.json (next to this script) under NAME.

Exits 1 when any check fails, printing one line per failure; any bad argument exits 2.
"""
from __future__ import annotations

import argparse
import json
import re
import struct
import subprocess
import sys
import tomllib
from pathlib import Path

KEEP_IDENTICAL = (
    "gradlew",
    "gradlew.bat",
    "gradle/wrapper/gradle-wrapper.jar",
    "gradle/wrapper/gradle-wrapper.properties",
    "LICENSE",
    ".editorconfig",
    ".gitattributes",
    ".java-version",
)
WORKFLOWS = (".github/workflows/build.yml", ".github/workflows/release.yml")
LOCAL_LIST = re.compile(r"^(to-?do|notes?)([-_. ].*)?\.(md|txt|markdown)$", re.IGNORECASE)
HISTORY_WORDS = frozenset((
    "migration", "migrations", "migrate", "migrating", "moved", "renamed", "history", "tombstone", "replaces",
))
NAME_WORD = re.compile(r"[a-z0-9]+")
MMC_PAGES = frozenset(("modrinth.md", "release.md", "gradle_run_tasks.md", "curseforge.md"))
MOVED_NOTICE = re.compile(r"\b(?:has moved|moved to|now lives at|was renamed|replaced by|see instead)\b", re.IGNORECASE)
MARKDOWN_LINK = re.compile(r"!?\[([^\]]*)\]\([^)]*\)")
BARE_URL = re.compile(r"https?://\S+")
NOTICE_MAX_LINES = 3
EXEMPT_DOCS = frozenset(("changelog.md",))
MMC_REPO = "MinecraftModConventions"
EXCEPTIONS_FILE = Path(__file__).with_name("conventions-exceptions.json")
ICON_SIZE = 512
MAX_ICON_BYTES = 512 * 1024
PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"
ICON_VARIANT = re.compile(r"^icon-([A-Za-z][A-Za-z0-9-]*)\.png$")
EXCLUDED_ICON_DIRECTORIES = frozenset((
    ".git", ".gradle", "bin", "build", "node_modules", "out", "run", "target",
))


def local_lists(repo: Path) -> list[str]:
    found = []
    for directory in (repo, repo / "docs"):
        if directory.is_dir():
            found += [
                str(path.relative_to(repo))
                for path in sorted(directory.iterdir())
                if path.is_file() and LOCAL_LIST.match(path.name)
            ]
    return found


def is_moved_notice(text: str) -> bool:
    """A page whose text outside headings and link targets is at most NOTICE_MAX_LINES lines and says it moved."""
    prose = [
        line
        for line in (BARE_URL.sub("", MARKDOWN_LINK.sub(r"\1", raw)).strip() for raw in text.splitlines() if not raw.lstrip().startswith("#"))
        if line
    ]
    return 0 < len(prose) <= NOTICE_MAX_LINES and any(MOVED_NOTICE.search(line) for line in prose)


def history_docs(repo: Path) -> list[str]:
    """One message per Markdown file named for history or copied from an MMC page."""
    candidates = sorted(path for path in repo.glob("*.md") if path.is_file())
    docs = repo / "docs"
    if docs.is_dir():
        candidates += sorted(path for path in docs.rglob("*.md") if path.is_file())
    found = []
    for path in candidates:
        relative = path.relative_to(repo).as_posix()
        lower = path.name.lower()
        if lower in EXEMPT_DOCS:
            continue
        if HISTORY_WORDS.intersection(NAME_WORD.findall(path.stem.lower())):
            found.append(f"{relative} is a history doc (migration, move, rename or history): delete it, current behaviour only")
        elif relative.startswith("docs/") and relative.count("/") == 1 and lower in MMC_PAGES:
            found.append(f"{relative} is a copy of a MinecraftModConventions page: delete it and link the upstream page")
        elif relative.startswith("docs/") and is_moved_notice(path.read_text(encoding="utf-8", errors="replace")):
            found.append(f"{relative} only says the page moved: delete it and link the target where it is needed")
    return found


def resource_icons(repo: Path) -> list[Path]:
    """In-jar icon copies under resource assets, ignoring build outputs and run directories."""
    found = []
    for path in sorted(repo.rglob("icon.png")):
        if not path.is_file():
            continue
        relative = path.relative_to(repo)
        parts = relative.parts
        if any(part in EXCLUDED_ICON_DIRECTORIES for part in parts[:-1]):
            continue
        if len(parts) >= 5 and parts[-4] == "resources" and parts[-3] == "assets":
            found.append(path)
        elif len(parts) == 3 and parts[0] == "assets":
            found.append(path)
    return found


def icon_pairs(repo: Path) -> list[tuple[Path, list[Path]]]:
    """Each docs/icon icon and the in-jar copies it has to match byte for byte."""
    docs = repo / "docs" / "icon"
    base = docs / "icon.png"
    variants: dict[str, Path] = {}
    if docs.is_dir():
        for path in sorted(docs.glob("icon-*.png")):
            if path.is_file():
                match = ICON_VARIANT.match(path.name)
                if match:
                    variants[match.group(1)] = path
    icons = resource_icons(repo)
    pairs: list[tuple[Path, list[Path]]] = []
    if base.is_file():
        pairs.append((base, [
            icon for icon in icons if icon.relative_to(repo).parts[0] not in variants
        ]))
    for variant, path in variants.items():
        pairs.append((path, [
            icon for icon in icons if icon.relative_to(repo).parts[0] == variant
        ]))
    return pairs


def png_icon_problem(relative: str, data: bytes) -> str | None:
    if len(data) > MAX_ICON_BYTES:
        return f"{relative} is {len(data)} bytes, exceeding the {MAX_ICON_BYTES}-byte icon limit"
    if (
        len(data) < 33
        or data[:8] != PNG_SIGNATURE
        or data[8:12] != b"\x00\x00\x00\r"
        or data[12:16] != b"IHDR"
    ):
        return f"{relative} is not a PNG file"
    width, height = struct.unpack(">II", data[16:24])
    bit_depth, colour_type, interlace = data[24], data[25], data[28]
    if width != ICON_SIZE or height != ICON_SIZE:
        return f"{relative} is {width}x{height}, not {ICON_SIZE}x{ICON_SIZE}"
    if bit_depth != 8 or colour_type != 6 or interlace != 0:
        return (
            f"{relative} is not an 8-bit RGBA non-interlaced PNG "
            f"(bit depth {bit_depth}, colour type {colour_type}, interlace {interlace})"
        )
    return None


def icon_problems(repo: Path) -> list[str]:
    problems = []
    for docs_icon, targets in icon_pairs(repo):
        docs_relative = docs_icon.relative_to(repo).as_posix()
        data = docs_icon.read_bytes()
        problem = png_icon_problem(docs_relative, data)
        if problem:
            problems.append(problem)
        if not targets:
            problems.append(f"{docs_relative} has no in-jar assets/<mod_id>/icon.png copy")
            continue
        for target in targets:
            relative = target.relative_to(repo).as_posix()
            if target.read_bytes() != data:
                problems.append(f"{relative} differs from {docs_relative}")
    return problems


def differences(repo: Path, template: Path) -> list[str]:
    problems = []
    for relative in KEEP_IDENTICAL + WORKFLOWS:
        expected = template / relative
        actual = repo / relative
        if not expected.is_file():
            raise ValueError(f"the template has no {relative}")
        if not actual.is_file():
            problems.append(f"{relative} is missing, the template has it")
        elif actual.read_bytes() != expected.read_bytes():
            problems.append(f"{relative} differs from the template's")
    return problems


def check(repo: Path, name: str, template: Path | None, exceptions: dict[str, dict[str, str]]) -> list[str]:
    allowed = exceptions.get(name, {})
    problems = [
        f"{path} is a local to-do or notes file: open a GitHub issue for each open item and delete the file"
        for path in local_lists(repo)
    ]
    if name != MMC_REPO:
        problems += [problem for problem in history_docs(repo) if problem.split(" ", 1)[0] not in allowed]
    problems += [problem for problem in icon_problems(repo) if problem.split(" ", 1)[0] not in allowed]
    if template is not None:
        for problem in differences(repo, template):
            path = problem.split(" ", 1)[0]
            if path not in allowed:
                problems.append(problem)
    return problems


def description_problems(repo: Path, name: str, description: str) -> list[str]:
    problems = []
    words = re.split(r"(?<=[a-z0-9])(?=[A-Z])|[-_ ]+", name)
    pattern = r"\b" + r"[ _-]*".join(map(re.escape, words)) + r"\b"
    if not re.search(pattern, description, re.IGNORECASE):
        problems.append(f"GitHub description must name {name}: {description!r}")

    found = False
    for relative in (
        "src/main/resources/fabric.mod.json",
        "src/main/resources/mcmod.info",
        "src/main/resources/META-INF/neoforge.mods.toml",
        "fabric/src/main/resources/fabric.mod.json",
        "neoforge/src/main/resources/META-INF/neoforge.mods.toml",
        "src/fabric/resources/fabric.mod.json",
        "src/neoforge/resources/META-INF/neoforge.mods.toml",
    ):
        path = repo / relative
        if not path.is_file():
            continue
        found = True
        text = path.read_text(encoding="utf-8")
        if path.suffix == ".toml":
            # Gradle expands the bare dependency key before TOML parsing:
            # https://github.com/brainage04/ActionAssist/blob/40e846e9349116a37a9208b39aa0296956e2bf47/build.gradle#L306-L313
            mods = tomllib.loads(text.replace("${mod_id}", "mod_id"))["mods"]
        elif path.name == "mcmod.info":
            mods = json.loads(text)
        else:
            mods = [json.loads(text)]
        if not mods or any(mod.get("description") != description for mod in mods):
            problems.append(f"{relative} description differs from GitHub")
    if not found:
        problems.append("No production mod manifest found")
    return problems


def arguments(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(prog="conventions_check.py", add_help=False, allow_abbrev=False)
    parser.error = lambda message: (print(__doc__, file=sys.stderr), sys.exit(2))  # type: ignore[assignment]
    parser.add_argument("repo")
    parser.add_argument("--name")
    parser.add_argument("--template")
    parser.add_argument("--github", action="store_true")
    return parser.parse_args(argv)


def main(argv: list[str]) -> int:
    args = arguments(argv)
    repo = Path(args.repo).resolve()
    name = args.name or repo.name
    template = Path(args.template).resolve() if args.template else None
    exceptions = json.loads(EXCEPTIONS_FILE.read_text(encoding="utf-8"))
    problems = check(repo, name, template, exceptions)
    if args.github:
        result = subprocess.run(["gh", "repo", "view", "--json", "name,description"], cwd=repo, capture_output=True, text=True)
        if result.returncode:
            print(f"{name}: gh repo view failed: {result.stderr.strip()}", file=sys.stderr)
            return 2
        about = json.loads(result.stdout)
        problems += description_problems(repo, about["name"], about["description"] or "")
    for problem in problems:
        print(f"{name}: {problem}")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
