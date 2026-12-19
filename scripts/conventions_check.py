#!/usr/bin/env python3
"""Checks that a mod repository follows the shared conventions.

usage: conventions_check.py REPO [--name NAME] [--template TEMPLATE] [--github]

With --github: use gh to check that the About description names the current repository
and matches the description in each production mod manifest.

Always: the repository root and docs/ hold no todo or notes file. Work is tracked in GitHub issues
and pull requests, so a local list is deleted and its open items become issues.

Always: docs/icon/icon.png is a valid 512x512 PNG of at most 524288 bytes, and every in-jar icon at
src/*/resources/assets/<modid>/icon.png is byte-identical to it.

Always, except in MinecraftModConventions itself: no history doc. The repository root and docs/ hold no Markdown file
with migration, moved, renamed, history, tombstone or replaces as a whole word of its name (getenchantinfo-migration.md,
MOVED.md, but not removed-features.md), and docs/ holds no copy of an MMC page (MODRINTH.md, RELEASE.md, GRADLE_RUN_TASKS.md,
CURSEFORGE.md), and no docs/ page that is a moved notice (at most 3 lines of text outside
headings and link targets, one saying has moved, moved to, now lives at, was renamed, replaced by or see instead).
CHANGELOG.md is exempt.

With --template: the workflow files, the Gradle wrapper, LICENSE, .editorconfig, .gitattributes and
.java-version are byte-identical to the template's. A repository that cannot follow one of them is
listed with its reason in conventions-exceptions.json (next to this script) under NAME.

Exits 1 when any check fails, printing one line per failure; any bad argument exits 2.
"""
from __future__ import annotations

import argparse
import hashlib
import json
import re
import subprocess
import sys
import tomllib
import zlib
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
ICON_PATH = "docs/icon/icon.png"
ICON_SIZE = 512
ICON_MAX_BYTES = 512 * 1024
PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"
IN_JAR_ICON_PATTERNS = (
    "src/*/resources/assets/*/icon.png",
    "*/src/*/resources/assets/*/icon.png",
)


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


def png_dimensions(data: bytes) -> tuple[int, int] | None:
    """The width and height of a complete PNG with valid chunk CRCs, or None."""
    if not data.startswith(PNG_SIGNATURE):
        return None
    offset = len(PNG_SIGNATURE)
    dimensions = None
    saw_idat = False
    while offset + 12 <= len(data):
        length = int.from_bytes(data[offset:offset + 4], "big")
        kind = data[offset + 4:offset + 8]
        end = offset + 12 + length
        if end > len(data):
            return None
        payload = data[offset + 8:offset + 8 + length]
        if zlib.crc32(kind + payload) & 0xFFFFFFFF != int.from_bytes(data[offset + 8 + length:end], "big"):
            return None
        if dimensions is None:
            if kind != b"IHDR" or length != 13:
                return None
            width = int.from_bytes(payload[0:4], "big")
            height = int.from_bytes(payload[4:8], "big")
            if width == 0 or height == 0:
                return None
            dimensions = (width, height)
        elif kind == b"IDAT":
            saw_idat = True
        elif kind == b"IEND":
            return dimensions if length == 0 and end == len(data) and saw_idat else None
        offset = end
    return None


def icon_problems(repo: Path) -> list[str]:
    """Problems with the universal docs icon and its byte-identical in-jar copies."""
    problems = []
    document = repo / ICON_PATH
    document_bytes = None
    if not document.is_file():
        problems.append(f"{ICON_PATH} is missing")
    else:
        document_bytes = document.read_bytes()
        if len(document_bytes) > ICON_MAX_BYTES:
            problems.append(f"{ICON_PATH} is {len(document_bytes)} bytes, the maximum is {ICON_MAX_BYTES}")
        dimensions = png_dimensions(document_bytes)
        if dimensions is None:
            problems.append(f"{ICON_PATH} is not a valid PNG")
        elif dimensions != (ICON_SIZE, ICON_SIZE):
            problems.append(
                f"{ICON_PATH} is {dimensions[0]}x{dimensions[1]}, must be {ICON_SIZE}x{ICON_SIZE}"
            )
    icons = sorted({
        path
        for pattern in IN_JAR_ICON_PATTERNS
        for path in repo.glob(pattern)
        if path.is_file()
    })
    if not icons:
        problems.append("no in-jar icon found at src/*/resources/assets/<modid>/icon.png")
        return problems
    if document_bytes is not None:
        expected = hashlib.sha256(document_bytes).hexdigest()
        for path in icons:
            relative = path.relative_to(repo).as_posix()
            actual = hashlib.sha256(path.read_bytes()).hexdigest()
            if actual != expected:
                problems.append(f"{relative} is not byte-identical to {ICON_PATH} (sha256 {actual} != {expected})")
    return problems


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
    problems += icon_problems(repo)
    if name != MMC_REPO:
        problems += [problem for problem in history_docs(repo) if problem.split(" ", 1)[0] not in allowed]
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
