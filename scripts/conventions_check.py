#!/usr/bin/env python3
"""Checks that a mod repository follows the shared conventions.

usage: conventions_check.py REPO [--name NAME] [--template TEMPLATE]

Always: the repository root and docs/ hold no todo or notes file. Work is tracked in GitHub issues
and pull requests, so a local list is deleted and its open items become issues.

Always, except in MinecraftModConventions itself: no history doc. The repository root and docs/ hold no Markdown file
named for a migration, move, rename, history or tombstone, no docs/ copy of an MMC page (MODRINTH.md, RELEASE.md,
PUBLISHING.md, GRADLE_RUN_TASKS.md, CURSEFORGE.md), no docs/ page whose body only links elsewhere, and no docs/ page that
opens with "Moved to", "Renamed", "Replaced by", "Formerly" or "Migration guide". CHANGELOG.md is exempt.

With --template: the workflow files, the Gradle wrapper, LICENSE, .editorconfig, .gitattributes and
.java-version are byte-identical to the template's. A repository that cannot follow one of them is
listed with its reason in conventions-exceptions.json (next to this script) under NAME.

Exits 1 when any check fails, printing one line per failure; any bad argument exits 2.
"""
from __future__ import annotations

import argparse
import json
import re
import sys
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
HISTORY_NAME = re.compile(r"migrat|moved|renamed|history|tombstone|replaces", re.IGNORECASE)
MMC_PAGES = frozenset(("modrinth.md", "release.md", "publishing.md", "gradle_run_tasks.md", "curseforge.md"))
EXEMPT_DOCS = frozenset(("changelog.md",))
MMC_REPO = "MinecraftModConventions"
POINTER_MAX_LINES = 5
LINK = re.compile(r"\]\(|https?://")
TOMBSTONE_OPENING = re.compile(
    r"^\W*(this page has moved|moved to|renamed|replaced by|formerly|migration guide)\b", re.IGNORECASE
)
EXCEPTIONS_FILE = Path(__file__).with_name("conventions-exceptions.json")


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


def body_paragraphs(text: str) -> list[list[str]]:
    """The non-blank lines after the first heading, split into paragraphs."""
    lines = text.splitlines()
    start = next((i + 1 for i, line in enumerate(lines) if line.startswith("#")), 0)
    paragraphs: list[list[str]] = [[]]
    for line in lines[start:]:
        if line.strip():
            paragraphs[-1].append(line.strip())
        elif paragraphs[-1]:
            paragraphs.append([])
    return [paragraph for paragraph in paragraphs if paragraph]


def history_docs(repo: Path) -> list[str]:
    """One message per Markdown file that is a tombstone, a copy of an MMC page or a pointer to another page."""
    candidates = sorted(path for path in repo.glob("*.md") if path.is_file())
    docs = repo / "docs"
    if docs.is_dir():
        candidates += sorted(path for path in docs.rglob("*.md") if path.is_file())
    found = []
    for path in candidates:
        relative = path.relative_to(repo).as_posix()
        lower = path.name.lower()
        in_docs = relative.startswith("docs/")
        if lower in EXEMPT_DOCS:
            continue
        if HISTORY_NAME.search(path.stem):
            found.append(f"{relative} is a history doc (migration, move, rename or history): delete it, current behaviour only")
        elif in_docs and relative.count("/") == 1 and lower in MMC_PAGES:
            found.append(f"{relative} is a copy of a MinecraftModConventions page: delete it and link the upstream page")
        elif in_docs:
            paragraphs = body_paragraphs(path.read_text(encoding="utf-8", errors="replace"))
            body = [line for paragraph in paragraphs for line in paragraph]
            if body and len(body) <= POINTER_MAX_LINES and all(LINK.search(line) for line in body):
                found.append(f"{relative} only points to other pages: delete it and link the target where it is needed")
            elif paragraphs and TOMBSTONE_OPENING.match(" ".join(paragraphs[0])):
                found.append(f"{relative} opens with a moved, renamed or migrated notice: delete it")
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
    if name != MMC_REPO:
        problems += [problem for problem in history_docs(repo) if problem.split(" ", 1)[0] not in allowed]
    if template is not None:
        for problem in differences(repo, template):
            path = problem.split(" ", 1)[0]
            if path not in allowed:
                problems.append(problem)
    return problems


def arguments(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(prog="conventions_check.py", add_help=False, allow_abbrev=False)
    parser.error = lambda message: (print(__doc__, file=sys.stderr), sys.exit(2))  # type: ignore[assignment]
    parser.add_argument("repo")
    parser.add_argument("--name")
    parser.add_argument("--template")
    return parser.parse_args(argv)


def main(argv: list[str]) -> int:
    args = arguments(argv)
    repo = Path(args.repo).resolve()
    name = args.name or repo.name
    template = Path(args.template).resolve() if args.template else None
    exceptions = json.loads(EXCEPTIONS_FILE.read_text(encoding="utf-8"))
    problems = check(repo, name, template, exceptions)
    for problem in problems:
        print(f"{name}: {problem}")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
