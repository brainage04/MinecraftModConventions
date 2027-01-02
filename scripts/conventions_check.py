#!/usr/bin/env python3
"""Checks that a mod repository follows the shared conventions.

usage: conventions_check.py REPO [--name NAME] [--template TEMPLATE] [--private] [--github]

With --github: use gh to check that the About description matches the description in each
production mod manifest.

Always: the repository root and docs/ hold no todo or notes file. Work is tracked in GitHub issues
and pull requests, so a local list is deleted and its open items become issues.

Always, except in MinecraftModConventions itself: no history doc. The repository root and docs/ hold no Markdown file
with migration, moved, renamed, history, tombstone or replaces as a whole word of its name (getenchantinfo-migration.md,
MOVED.md, but not removed-features.md), and docs/ holds no copy of an MMC page (MODRINTH.md, RELEASE.md, GRADLE_RUN_TASKS.md,
CURSEFORGE.md), and no docs/ page that is a moved notice (at most 3 lines of text outside
headings and link targets, one saying has moved, moved to, now lives at, was renamed, replaced by or see instead).
CHANGELOG.md is exempt.

Always: every job that calls a reusable workflow of MinecraftModConventions or of the repository itself passes only
inputs and secrets that this workflow defines, and all required ones. The shared definitions are the ones beside this script, so run the script from the
version that the repository pins, as reusable-mod-build.yml does. All calls pin one version.

Always: README.md, en_us.json and the strings that a mod shows use American spelling (us_spelling.py, whose --fix
writes it).

With --template: the workflow files, the Gradle wrapper, LICENSE, .editorconfig, .gitattributes and
.java-version are byte-identical to the template's, and the shared Gradle settings are the same. A repository that cannot follow one of them is
listed with its reason in conventions-exceptions.json (next to this script) under NAME.

With --private: the repository is private, so its exceptions come only from its own
.github/conventions-exceptions.json, one {path: reason} object, and it has none without that file.
A repository checked without --private may not hold that file.

Exits 1 when any check fails, printing one line per failure; any bad argument exits 2.
"""
from __future__ import annotations

import argparse
import json
import re
import subprocess
import sys
import tomllib
from collections.abc import Iterator
from pathlib import Path

import us_spelling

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
# Gradle settings that no mod has a reason to choose for itself. An exception is named "gradle.properties:KEY".
SHARED_SETTINGS = (
    "org.gradle.jvmargs",
    "org.gradle.parallel",
    "org.gradle.configuration-cache",
    "org.gradle.vfs.watch",
    "org.gradle.daemon",
)
SETTING_LINE = re.compile(rf"[ \t\f]*(?P<key>{'|'.join(map(re.escape, SHARED_SETTINGS))})(?:(?:[ \t\f]*[=:]|[ \t\f]+)(?P<value>.*))?$")
WORKFLOWS = (".github/workflows/build.yml", ".github/workflows/release.yml")
WORKFLOW_DIRECTORY = ".github/workflows"
OWN_WORKFLOWS = Path(__file__).resolve().parents[1] / WORKFLOW_DIRECTORY
YAML_KEY = re.compile(r"""^["']?([\w.-]+)["']?\s*:(?:\s+(.*))?$""")
YAML_ANCHOR = re.compile(r"^&\S+\s*")
YAML_COMMENT = re.compile(r"(?:^|\s+)#.*$")
WORKFLOW_CALL = re.compile(r"(?:[.$]/|brainage04/MinecraftModConventions/)\.github/workflows/([^@/\s]+)(?:@(\S+))?")
WORKFLOW_STEP = re.compile(r"""(?:-\s+)?(?:\{(?:.*,)?\s*)?["']?uses["']?\s*:\s*["']?""" + WORKFLOW_CALL.pattern)
WORKFLOW_REFERENCE = re.compile(r"[\w.$][^@\s]*(?:@\S+)?")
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
OWN_EXCEPTIONS = ".github/conventions-exceptions.json"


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


def shared_setting(line: str) -> tuple[str, str] | None:
    """The key and value of a line that sets a shared setting, with any separator that a properties file allows."""
    match = SETTING_LINE.match(line)
    if not match:
        return None
    value = (match["value"] or "").strip()
    if value.endswith("\\"):
        raise ValueError(f"gradle.properties: write {match['key']} on one line")
    return match["key"], value


def shared_settings(repo: Path) -> dict[str, str]:
    path = repo / "gradle.properties"
    lines = path.read_text(encoding="utf-8").splitlines() if path.is_file() else []
    return dict(filter(None, map(shared_setting, lines)))


def differences(repo: Path, template: Path) -> list[str]:
    actual_settings, expected_settings = shared_settings(repo), shared_settings(template)
    problems = [
        f"gradle.properties:{key} is {actual_settings.get(key, 'not set')}, the template has {expected_settings.get(key, 'no value')}"
        for key in SHARED_SETTINGS
        if actual_settings.get(key) != expected_settings.get(key)
    ]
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


def yaml_block(lines: list[str]) -> dict[str, tuple[str, list[str]]]:
    """Each key of a block mapping with its value on the line and the lines below it. Self-hosted runners have no YAML
    parser, and this is all that a workflow call needs. Raises ValueError for an entry that it cannot read."""
    entries: dict[str, tuple[str, list[str]]] = {}
    indent = None
    value = None
    below: list[str] = []
    for line in lines:
        text = line.strip()
        if not text or text.startswith("#"):
            continue
        depth = len(line) - len(line.lstrip())
        indent = depth if indent is None else indent
        key = YAML_KEY.match(text) if depth == indent else None
        if key:
            below = []
            value = YAML_ANCHOR.sub("", YAML_COMMENT.sub("", key[2] or "")).strip("\"'")
            entries[key[1]] = (value, below)
        elif depth > indent or value == "" and all(item.lstrip().startswith("-") for item in [line, *below[:1]]):
            below.append(line)
        else:
            raise ValueError(f"cannot read the line: {text}")
    return entries


def yaml_section(entries: dict[str, tuple[str, list[str]]], key: str) -> dict[str, tuple[str, list[str]]]:
    value, lines = entries.get(key, ("", []))
    if value:
        raise ValueError(f"cannot read {key}: {value}, write its entries on the lines below it")
    return yaml_block(lines)


def yaml_below(lines: list[str], *keys: str) -> dict[str, tuple[str, list[str]]]:
    entries = yaml_block(lines)
    for key in keys:
        entries = yaml_section(entries, key)
    return entries


def is_required(defined: dict[str, tuple[str, list[str]]], key: str) -> bool:
    value = yaml_section(defined, key).get("required", ("false", []))[0].lower()
    if value not in ("true", "false"):
        raise ValueError(f"cannot read required: {value} of {key}")
    return value == "true"


def called_workflow(job: dict[str, tuple[str, list[str]]]) -> str | None:
    for line in job.get("steps", ("", []))[1]:
        if WORKFLOW_STEP.match(line.strip()):
            raise ValueError(f"found a step that calls a workflow, only a job can: {line.strip()}")
    if "uses" not in job:
        return None
    value, below = job["uses"]
    if below or not WORKFLOW_REFERENCE.fullmatch(value):
        raise ValueError(f"cannot read uses: {value}, write the workflow on the same line")
    return value


def call_problems(job: dict[str, tuple[str, list[str]]], definition: list[str]) -> list[str]:
    problems = []
    for passed_in, defined_in, kind in (("with", "inputs", "input"), ("secrets", "secrets", "secret")):
        if passed_in == "secrets" and job.get(passed_in, ("", []))[0] == "inherit":
            continue
        passed = yaml_section(job, passed_in)
        defined = yaml_below(definition, "on", "workflow_call", defined_in)
        problems += [f"passes the {kind} {key}, which the workflow does not define" for key in passed if key not in defined]
        problems += [
            f"lacks the required {kind} {key}"
            for key in defined
            if is_required(defined, key) and key not in passed
        ]
    return problems


def workflow_calls(path: Path) -> Iterator[tuple[str, dict[str, tuple[str, list[str]]], str, str | None]]:
    """(name, job, workflow, pin) of every job that calls a shared workflow."""
    jobs = yaml_below(path.read_text(encoding="utf-8").splitlines(), "jobs")
    for name, (value, _) in jobs.items():
        if value.startswith("*"):
            continue  # The job that this alias repeats is checked itself.
        job = yaml_section(jobs, name)
        call = WORKFLOW_CALL.fullmatch(called_workflow(job) or "")
        if call:
            yield name, job, *call.groups()


def workflow_call_problems(repo: Path, version: str | None = None) -> list[str]:
    """With a version, every shared workflow must be pinned to its tag."""
    problems = []
    pins = set()
    for path in sorted((repo / WORKFLOW_DIRECTORY).glob("*.y*ml")):
        relative = path.relative_to(repo)
        try:
            for name, job, workflow, pin in workflow_calls(path):
                if pin:
                    pins.add(pin)
                definition = (OWN_WORKFLOWS if pin else repo / WORKFLOW_DIRECTORY) / workflow
                if not definition.is_file():
                    problems.append(f"{relative} job {name} calls {workflow}, which does not exist")
                    continue
                found = call_problems(job, definition.read_text(encoding="utf-8").splitlines())
                problems += [f"{relative} job {name} ({workflow}) {problem}" for problem in found]
        except ValueError as error:
            problems.append(f"{relative}: this check {error}")
    if version and pins - {f"v{version}"}:
        problems.append(f"{WORKFLOW_DIRECTORY} pins MinecraftModConventions at {', '.join(sorted(pins))}, not at v{version}")
    elif len(pins) > 1:
        problems.append(f"{WORKFLOW_DIRECTORY} pins several MinecraftModConventions versions: {', '.join(sorted(pins))}")
    return problems


def check(
    repo: Path, name: str, template: Path | None, exceptions: dict[str, dict[str, str]], private: bool = False
) -> list[str]:
    problems = []
    own = repo / OWN_EXCEPTIONS
    if private:
        allowed = json.loads(own.read_text(encoding="utf-8")) if own.is_file() else {}
    else:
        allowed = exceptions.get(name, {})
        if own.is_file():
            problems.append(f"{OWN_EXCEPTIONS} is only for private repositories")
    problems += [
        f"{path} is a local to-do or notes file: open a GitHub issue for each open item and delete the file"
        for path in local_lists(repo)
    ]
    problems += workflow_call_problems(repo)
    if name != MMC_REPO:
        problems += [problem for problem in history_docs(repo) if problem.split(" ", 1)[0] not in allowed]
    if template is not None:
        for problem in differences(repo, template):
            path = problem.split(" ", 1)[0]
            if path not in allowed:
                problems.append(problem)
    return problems


def description_problems(repo: Path, description: str) -> list[str]:
    problems = []
    found = False
    for relative in (
        "src/main/resources/fabric.mod.json",
        "src/main/resources/mcmod.info",
        "src/main/resources/META-INF/neoforge.mods.toml",
        "fabric/src/main/resources/fabric.mod.json",
        "neoforge/src/main/resources/META-INF/neoforge.mods.toml",
        "forge/src/main/resources/META-INF/mods.toml",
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
    parser.add_argument("--private", action="store_true")
    parser.add_argument("--github", action="store_true")
    return parser.parse_args(argv)


def main(argv: list[str]) -> int:
    args = arguments(argv)
    repo = Path(args.repo).resolve()
    name = args.name or repo.name
    template = Path(args.template).resolve() if args.template else None
    exceptions = json.loads(EXCEPTIONS_FILE.read_text(encoding="utf-8"))
    problems = check(repo, name, template, exceptions, args.private) + us_spelling.problems(repo)
    if args.github:
        result = subprocess.run(["gh", "repo", "view", "--json", "description"], cwd=repo, capture_output=True, text=True)
        if result.returncode:
            print(f"{name}: gh repo view failed: {result.stderr.strip()}", file=sys.stderr)
            return 2
        about = json.loads(result.stdout)
        problems += description_problems(repo, about["description"] or "")
    for problem in problems:
        print(f"{name}: {problem}")
    return 1 if problems else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
