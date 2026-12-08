#!/usr/bin/env python3
"""Checks that a mod repository follows the shared conventions.

usage: conventions_check.py REPO [--name NAME] [--template TEMPLATE]

Always: the repository root and docs/ hold no todo or notes file. Work is tracked in GitHub issues
and pull requests, so a local list is deleted and its open items become issues.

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
