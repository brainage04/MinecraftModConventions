#!/usr/bin/env python3
"""Moves every mod on GitHub to one MinecraftModConventions version.

usage: mod_sweep.py VERSION --template DIR --work DIR [--plan FILE] [--runner COMMAND] [--local-repository DIR]
                    [--jobs N] [--land] [MOD ...]

The mods are every repo that github_fleet.py finds. For each it makes a fresh clone of the default branch in --work, then:
1. merges the branches that --plan lists for the mod
2. sets the conventions version and the baseline versions of mod-fleet.json
3. copies the template's shared files, except those in conventions-exceptions.json, and stops at a workflow that the mod
   wrote itself but does not list there
4. stops at a job that calls a shared workflow with an input or secret that the workflow lacks, or without a required one
5. commits, then builds and runs every GameTest
6. with --land, pushes the commit to the default branch, if that branch has not moved

The shared workflows are read from the checkout that this script is in. They have to be those of the tag of VERSION, or
with --local-repository of the version that the checkout holds.

--plan is a JSON object such as {"Telekinesis": {"merge": ["feat/json-settings"]}}. "siblings" there lists folders to
copy beside the mod, for a library that is not on GitHub, and "skip" leaves a repo out. A mod's own "command" and
"memory" are under "sweep" in mod-fleet.json, or in the plan for a private mod.
--runner is a command that runs the build elsewhere. {checkout}, {name}, {memory} and {siblings} are filled in, and the
build command follows as its last argument. {siblings} becomes one --sibling DIR for each folder beside the checkout.
--local-repository is build/local-repo of a MinecraftModConventions checkout whose version is not published yet.

Prints one line per mod and exits 1 if any mod failed. A second run with the same --work skips a mod that passed at the
same commits.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import re
import shlex
import shutil
import subprocess
import sys
from concurrent.futures import ThreadPoolExecutor, as_completed
from pathlib import Path
from typing import Any

import us_spelling
from conventions_check import EXCEPTIONS_FILE, KEEP_IDENTICAL, OWN_EXCEPTIONS, WORKFLOW_DIRECTORY, WORKFLOWS, shared_setting, shared_settings, workflow_call_problems
from github_fleet import VERSION_KEY, GitHubError, mod_versions
from mod_fleet import DEFAULT_MANIFEST, load_json, parse_properties

GITHUB = "https://github.com/"
DEFAULT_COMMAND = "./gradlew --no-daemon --console=plain build runAllGameTests"
DEFAULT_MEMORY = "7G"
OWN_CHECKOUT = Path(__file__).resolve().parents[1]
DEFAULT_JOBS = 8
VERSION = re.compile(r"\d+\.\d+\.\d+")
# Only for a mod on the baseline's Minecraft version.
BASELINE_KEYS = {
    "loader_version": "loaderVersion",
    "fabric_api_version": "fabricApiVersion",
    "neoforge_version": "neoForgeVersion",
}
# Scripts that pass the version to Gradle themselves.
ARGUMENT_PIN = re.compile(rf"(-P{VERSION_KEY}=)\d+\.\d+\.\d+")
WORKFLOW_PIN = re.compile(r"(MinecraftModConventions/\.github/workflows/[\w.-]+@v)\d+\.\d+\.\d+")
LIBRARY_PIN = re.compile(r"([\w.-]+)@([0-9a-f]{40})")
RESULT_FILE = "sweep-result.json"
# Marks a folder that this script made, so that it deletes no other one.
WORK_MARKER = ".mod-sweep"
PASSED = "passed"
LANDED = "landed"


class SweepError(Exception):
    pass


def git(repo: Path, *arguments: str) -> str:
    result = subprocess.run(["git", "-C", str(repo), *arguments], capture_output=True, text=True)
    if result.returncode:
        raise SweepError(f"git {arguments[0]}: {(result.stderr or result.stdout).strip()}")
    return result.stdout.strip()


def require_workflows_of(version: str, published: bool) -> None:
    if published:
        tag = f"v{version}"
        git(OWN_CHECKOUT, "fetch", "--quiet", "origin", "tag", tag)
        changed = git(OWN_CHECKOUT, "diff", "--name-only", tag, "--", WORKFLOW_DIRECTORY)
        changed += "\n" + git(OWN_CHECKOUT, "ls-files", "--others", "--", WORKFLOW_DIRECTORY)
        if changed.strip():
            raise SweepError(f"run the script from a checkout of {tag}, this one has other workflows: {', '.join(changed.split())}")
        return
    own = parse_properties((OWN_CHECKOUT / "gradle.properties").read_text(encoding="utf-8"))["mod_version"]
    if version != own:
        raise SweepError(f"run the script from the checkout that built {version}, this one is {own}")


def set_property(text: str, key: str, value: str) -> str:
    return re.sub(rf"^[ \t]*{re.escape(key)}[ \t]*=.*$", lambda _: f"{key}={value}", text, flags=re.M)


def set_versions(repo: Path, version: str, baseline: dict[str, str]) -> None:
    path = repo / "gradle.properties"
    text = path.read_text(encoding="utf-8")
    values = parse_properties(text)
    if VERSION_KEY not in values:
        raise SweepError(f"gradle.properties has no {VERSION_KEY}")
    text = set_property(text, VERSION_KEY, version)
    if values.get("minecraft_version") == baseline["minecraftVersion"]:
        for key, source in BASELINE_KEYS.items():
            text = set_property(text, key, baseline[source])
    path.write_text(text, encoding="utf-8")
    for workflow in sorted((repo / ".github/workflows").glob("*.y*ml")):
        content = workflow.read_text(encoding="utf-8")
        workflow.write_text(WORKFLOW_PIN.sub(rf"\g<1>{version}", content), encoding="utf-8")
    scripts = subprocess.run(["git", "-C", str(repo), "grep", "-lIz", "-e", f"-P{VERSION_KEY}="], capture_output=True, text=True)
    for script in filter(None, scripts.stdout.split("\0")):
        content = (repo / script).read_text(encoding="utf-8")
        (repo / script).write_text(ARGUMENT_PIN.sub(rf"\g<1>{version}", content), encoding="utf-8")


def without_pins(workflow: str) -> str:
    return WORKFLOW_PIN.sub(r"\g<1>", workflow).strip()


def came_from_template(workflow: Path, template: Path, relative: str) -> bool:
    """Whether the file is a version that the template has or had, whatever conventions version it pins."""
    content = without_pins(workflow.read_text(encoding="utf-8"))
    commits = git(template, "log", "--format=%H", "--diff-filter=d", "--", relative).split()
    return any(without_pins(git(template, "show", f"{commit}:{relative}")) == content for commit in commits)


def copy_shared_files(repo: Path, template: Path, own: set[str]) -> None:
    for relative in KEEP_IDENTICAL + WORKFLOWS:
        target = repo / relative
        if relative in own or not target.is_file():
            continue
        if relative in WORKFLOWS and not came_from_template(target, template, relative):
            raise SweepError(f"{relative} was never the template's: list it with a reason in {OWN_EXCEPTIONS}, or delete it")
        shutil.copyfile(template / relative, target)


def copy_shared_settings(repo: Path, template: Path, own: set[str]) -> None:
    path = repo / "gradle.properties"
    missing = {key: value for key, value in shared_settings(template).items() if f"gradle.properties:{key}" not in own}
    lines = []
    for line in path.read_text(encoding="utf-8").splitlines():
        setting = shared_setting(line)
        if setting is None or f"gradle.properties:{setting[0]}" in own:
            lines.append(line)
        elif setting[0] in missing:
            lines.append(f"{setting[0]}={missing.pop(setting[0])}")
    path.write_text("\n".join([f"{key}={value}" for key, value in missing.items()] + lines) + "\n", encoding="utf-8")


def own_files(repo: Path, name: str, exceptions: dict[str, dict[str, str]]) -> set[str]:
    listed = repo / OWN_EXCEPTIONS
    return set(exceptions.get(name, {})) | (set(load_json(listed)) if listed.is_file() else set())


def clone(name: str, target: Path, revision: str | None = None) -> Path:
    if target.exists():
        shutil.rmtree(target)
    target.parent.mkdir(parents=True, exist_ok=True)
    result = subprocess.run(["git", "clone", "--quiet", f"{GITHUB}{name}.git", str(target)], capture_output=True, text=True)
    if result.returncode:
        raise SweepError(f"clone of {name}: {result.stderr.strip()}")
    if revision:
        git(target, "checkout", "--quiet", "--detach", revision)
    return target


def prepare(name: str, args: argparse.Namespace, manifest: dict[str, Any], settings: dict[str, Any]) -> Path:
    home = args.work / name
    # A library that the mod no longer needs must not stay beside it.
    for folder in [path for path in home.iterdir() if path.is_dir()] if home.is_dir() else []:
        shutil.rmtree(folder)
    repo = clone(f"{manifest['owner']}/{name}", home / name)
    for branch in settings.get("merge", []):
        git(repo, "merge", "--quiet", "--no-edit", f"origin/{branch}")
    own = own_files(repo, name, load_json(EXCEPTIONS_FILE))
    copy_shared_files(repo, args.template, own)
    copy_shared_settings(repo, args.template, own)
    # After the template's workflows, which can pin another version.
    set_versions(repo, args.version, manifest["baseline"])
    us_spelling.fix(repo)
    if git(repo, "status", "--porcelain"):
        git(repo, "commit", "--quiet", "--all", "--message", f"Build on MinecraftModConventions {args.version}")
    libraries = parse_properties((repo / "gradle.properties").read_text(encoding="utf-8")).get("ci_prepare_siblings", "")
    for library, revision in LIBRARY_PIN.findall(libraries):
        clone(f"{manifest['owner']}/{library}", home / library, revision)
    for sibling in map(Path, settings.get("siblings", [])):
        shutil.copytree(sibling, home / sibling.name, dirs_exist_ok=True, ignore=shutil.ignore_patterns("build", ".gradle"))
    if args.local_repository:
        conventions = home / "MinecraftModConventions"
        shutil.copytree(args.local_repository, conventions / "build/local-repo", dirs_exist_ok=True)
        # A runner may copy only folders that are Git checkouts.
        git(conventions, "init", "--quiet")
        git(conventions, "add", "--all", "--force")
        if git(conventions, "status", "--porcelain"):
            git(conventions, "commit", "--quiet", "--message", f"Local {args.version}")
    return repo


# The release's files come from the folder beside the mod, as they would come from Maven Central.
LOCAL_INIT = """def release = { settings -> new File(settings.settingsDir, '../MinecraftModConventions/build/local-repo').toURI() }
beforeSettings { settings ->
    settings.pluginManagement.repositories { maven { url = release(settings) } }
    settings.gradle.allprojects {
        repositories {
            maven {
                url = release(settings)
                content { includeModule('io.github.brainage04', 'minecraftmodconventions') }
            }
        }
    }
}
"""


def build_command(settings: dict[str, Any], repo: Path, local: bool) -> str:
    libraries = [path.name for path in sorted(repo.parent.iterdir()) if (path / "gradlew").is_file() and path != repo]
    steps = [f"(cd ../{name} && ./gradlew --no-daemon --console=plain -q publishAllPublicationsToLocalRepository)" for name in libraries]
    command = settings.get("command", DEFAULT_COMMAND)
    if local:
        command = command.replace("./gradlew ", './gradlew -I "$SWEEP_INIT" ')
        steps.append(f"mkdir -p .gradle && printf %s {shlex.quote(LOCAL_INIT)} > .gradle/local.init.gradle && SWEEP_INIT=$PWD/.gradle/local.init.gradle")
    return " && ".join([*steps, command])


def run_build(command: str, settings: dict[str, Any], repo: Path, args: argparse.Namespace, log: Path) -> int:
    if args.runner:
        siblings = " ".join(
            f"--sibling {shlex.quote(str(path))}" for path in sorted(repo.parent.iterdir()) if path.is_dir() and path != repo
        )
        filled = args.runner.format(
            checkout=shlex.quote(str(repo)),
            name=repo.name,
            memory=settings.get("memory", DEFAULT_MEMORY),
            siblings=siblings,
        )
        arguments = [*shlex.split(filled), command]
    else:
        arguments = ["bash", "-c", command]
    with log.open("w", encoding="utf-8") as output:
        return subprocess.run(arguments, cwd=repo, stdout=output, stderr=subprocess.STDOUT).returncode


def land(repo: Path) -> None:
    branch = git(repo, "symbolic-ref", "--short", "HEAD")
    git(repo, "fetch", "--quiet", "origin")
    if subprocess.run(["git", "-C", str(repo), "merge-base", "--is-ancestor", f"origin/{branch}", "HEAD"]).returncode:
        raise SweepError(f"{branch} moved after the build, so run this mod again")
    git(repo, "push", "--quiet", "origin", f"HEAD:refs/heads/{branch}")


def inputs(command: str, repo: Path) -> str:
    """Everything that decides the result: the command, and the files of the mod and of each folder beside it."""
    folders = [repo, *sorted(path for path in repo.parent.iterdir() if (path / ".git").exists() and path != repo)]
    states = [f"{folder.name} {git(folder, 'rev-parse', 'HEAD^{tree}')} {git(folder, 'diff', 'HEAD')}" for folder in folders]
    names = sorted(path.name for path in repo.parent.iterdir() if path.is_dir())
    return hashlib.sha256("\n".join([command, *names, *states]).encode()).hexdigest()


def sweep_mod(name: str, args: argparse.Namespace, manifest: dict[str, Any], settings: dict[str, Any]) -> tuple[str, str]:
    record = args.work / name / RESULT_FILE
    earlier = load_json(record) if record.is_file() else {}
    try:
        repo = prepare(name, args, manifest, settings)
        if problems := workflow_call_problems(repo, args.version):
            raise SweepError("; ".join(problems))
        command = build_command(settings, repo, args.local_repository is not None)
        built = inputs(command, repo)
        log = args.work / name / "build.log"
        # The files of a copied sibling are not in the record, so such a mod is always built.
        if settings.get("siblings") or earlier.get("built") != built:
            code = run_build(command, settings, repo, args, log)
            if code:
                return name, f"build failed with exit code {code}: {log}"
            record.write_text(json.dumps({"built": built}) + "\n", encoding="utf-8")
        if args.land:
            land(repo)
            return name, f"{LANDED} {git(repo, 'rev-parse', '--short', 'HEAD')}"
        return name, f"{PASSED} {git(repo, 'rev-parse', '--short', 'HEAD')}"
    except (SweepError, OSError, ValueError) as error:
        return name, str(error)


def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(prog="mod_sweep.py", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("version", metavar="VERSION")
    parser.add_argument("mods", metavar="MOD", nargs="*")
    parser.add_argument("--template", type=Path, required=True)
    parser.add_argument("--work", type=Path, required=True)
    parser.add_argument("--plan", type=Path)
    parser.add_argument("--runner")
    parser.add_argument("--local-repository", type=Path)
    parser.add_argument("--jobs", type=int, default=DEFAULT_JOBS)
    parser.add_argument("--land", action="store_true")
    parser.add_argument("--manifest", type=Path, default=DEFAULT_MANIFEST)
    args = parser.parse_args(argv)
    if not VERSION.fullmatch(args.version):
        parser.error(f"VERSION must look like 3.11.0, not {args.version}")
    if args.land and args.local_repository:
        parser.error("--land needs a published version, so not --local-repository")
    return args


def main(argv: list[str] | None = None) -> int:
    args = parse_args(sys.argv[1:] if argv is None else argv)
    try:
        require_workflows_of(args.version, published=args.local_repository is None)
    except SweepError as error:
        print(error, file=sys.stderr)
        return 2
    args.work = args.work.resolve()
    manifest = load_json(args.manifest)
    plan = load_json(args.plan) if args.plan else {}
    marker = args.work / WORK_MARKER
    if args.work.exists() and any(args.work.iterdir()) and not marker.is_file():
        print(f"{args.work} has files that this script did not make: choose an empty folder", file=sys.stderr)
        return 2
    args.work.mkdir(parents=True, exist_ok=True)
    marker.touch()
    settings = {name: manifest["sweep"].get(name, {}) | plan.get(name, {}) for name in {*manifest["sweep"], *plan}}
    skipped = {name for name, entry in plan.items() if "skip" in entry}
    for name in sorted(skipped):
        print(f"{name}: left out, {plan[name]['skip']}")
    try:
        found = list(mod_versions(manifest["owner"], skipped | set(manifest["ignoredRepositories"])))
    except GitHubError as error:
        print(error, file=sys.stderr)
        return 2
    unknown = sorted((set(args.mods) | set(settings) - skipped) - set(found))
    if unknown:
        print(f"not a mod on GitHub that uses {VERSION_KEY}: {', '.join(unknown)}", file=sys.stderr)
        return 2
    chosen = args.mods or found
    failed = False
    with ThreadPoolExecutor(args.jobs) as pool:
        for finished in as_completed(pool.submit(sweep_mod, name, args, manifest, settings.get(name, {})) for name in chosen):
            name, result = finished.result()
            failed |= not result.startswith((PASSED, LANDED))
            print(f"{name}: {result}", flush=True)
    return int(failed)


if __name__ == "__main__":
    sys.exit(main())
