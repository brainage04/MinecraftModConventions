#!/usr/bin/env python3
"""Refuses a release while a mod is not on the version before it, so that all mods move together.

usage: release_guard.py TAG                                        the public mods, in the release workflow
       release_guard.py TAG --commit SHA --notes FILE [--plan FILE]  all mods, then creates the annotated tag

The mods are every repo that github_fleet.py finds. --plan is the plan of mod_sweep.py: a repo with "skip" there is left
out if it is private, and its name and reason are printed. An urgent fix needs a line "Fleet-exception: <reason>" in the notes, which become the text of the tag.
Exits 1 and names every mod that is behind.
"""

from __future__ import annotations

import argparse
import base64
import json
import os
import re
import subprocess
import sys
import tempfile
from pathlib import Path

from conventions_check import WORKFLOWS, workflow_calls
from github_fleet import GitHubError, github, mod_versions
from mod_fleet import DEFAULT_MANIFEST, load_json

REPOSITORY = "brainage04/MinecraftModConventions"
TEMPLATE = "brainage04/ModernMinecraftModTemplate"
TEMPLATE_REF = "scripts/conventions-template-ref"
OWN_CHECKOUT = Path(__file__).resolve().parents[1]
EXCEPTION = re.compile(r"^Fleet-exception:[ \t]*(\S.*)$", re.M)
TAG = re.compile(r"v(\d+)\.(\d+)\.(\d+)")


def numbers(tag: str) -> tuple[int, ...]:
    match = TAG.fullmatch(tag)
    if not match:
        raise GitHubError(f"{tag} is not a version tag such as v3.11.0")
    return tuple(map(int, match.groups()))


def version_before(tag: str, tags: list[str]) -> str:
    earlier = [other for other in tags if TAG.fullmatch(other) and numbers(other) < numbers(tag)]
    if not earlier:
        raise GitHubError(f"no version tag is older than {tag}")
    return max(earlier, key=numbers).removeprefix("v")


def tag_text(tag: str) -> str:
    target = json.loads(github("api", f"repos/{REPOSITORY}/git/ref/tags/{tag}"))["object"]
    if target["type"] != "tag":
        return ""
    return json.loads(github("api", f"repos/{REPOSITORY}/git/tags/{target['sha']}"))["message"]


def template_problem(tag: str, release: str | None) -> str | None:
    """conventions_check.py compares a mod's workflows byte for byte with this template commit, so it has to pin the tag.
    Reads the commit's name from the release commit, or from the checkout of the tag in the workflow."""
    if release:
        shown = subprocess.run(["git", "show", f"{release}:{TEMPLATE_REF}"], capture_output=True, text=True)
        if shown.returncode:
            raise GitHubError(shown.stderr.strip())
        commit = shown.stdout.strip()
    else:
        commit = (OWN_CHECKOUT / TEMPLATE_REF).read_text(encoding="utf-8").strip()
    pins = set()
    with tempfile.TemporaryDirectory() as folder:
        for workflow in WORKFLOWS:
            path = Path(folder, "workflow.yml")
            content = json.loads(github("api", f"repos/{TEMPLATE}/contents/{workflow}?ref={commit}"))["content"]
            path.write_bytes(base64.b64decode(content))
            try:
                called = {pin or "no version" for *_, pin in workflow_calls(path)}
            except ValueError as error:
                raise GitHubError(f"{workflow} of template commit {commit[:8]}: {error}") from error
            pins |= called or {"no version"}
    if pins == {tag}:
        return None
    return f"{TEMPLATE_REF} names template commit {commit[:8]}, whose workflows pin {', '.join(sorted(pins))}, not {tag}"


def allowed(tag: str, text: str, skipped: dict[str, str], public_only: bool) -> bool:
    before = numbers(tag)
    exception = EXCEPTION.search(text)
    if exception:
        print(f"Released before every mod moved: {exception.group(1)}")
        return True
    refs = json.loads(github("api", f"repos/{REPOSITORY}/git/matching-refs/tags/v"))
    expected = version_before(tag, [ref["ref"].removeprefix("refs/tags/") for ref in refs])
    # When the workflow runs again, the first mods can have moved already.
    rerun = public_only and int(os.environ.get("GITHUB_RUN_ATTEMPT", "1")) > 1
    accepted = {expected, ".".join(map(str, before))} if rerun else {expected}
    manifest = load_json(DEFAULT_MANIFEST)
    ignored = set(manifest["ignoredRepositories"])
    # The public mods count even when the plan skips one, since the workflow would stop at it later.
    versions = mod_versions(manifest["owner"], ignored, True)
    if not public_only:
        for name in sorted(skipped.keys() - versions.keys()):
            print(f"Left out: {name}, {skipped[name]}")
        versions |= mod_versions(manifest["owner"], skipped.keys() | ignored)
    if not versions:
        raise GitHubError("found no mods")
    behind = [f"{name} is on {version}, not {expected}" for name, version in versions.items() if version not in accepted]
    print("\n".join(behind) or f"All {len(versions)} {'public ' if public_only else ''}mods are on {' or '.join(sorted(accepted))}")
    return not behind


def main(arguments: list[str]) -> int:
    parser = argparse.ArgumentParser(prog="release_guard.py", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("tag")
    parser.add_argument("--commit")
    parser.add_argument("--notes", type=Path)
    parser.add_argument("--plan", type=Path)
    args = parser.parse_args(arguments)
    if bool(args.commit) != bool(args.notes):
        parser.error("--commit and --notes belong together")
    try:
        if problem := template_problem(args.tag, args.commit):
            print(problem, file=sys.stderr)
            return 1
        if not args.commit:
            print("This checks the public mods. The private ones are checked before the tag is made.")
            return 0 if allowed(args.tag, tag_text(args.tag), {}, True) else 1
        plan = load_json(args.plan) if args.plan else {}
        skipped = {name: entry["skip"] for name, entry in plan.items() if "skip" in entry}
        if not allowed(args.tag, args.notes.read_text(encoding="utf-8"), skipped, False):
            return 1
    except GitHubError as error:
        print(error, file=sys.stderr)
        return 1
    return subprocess.run(["git", "tag", "--annotate", "--cleanup=verbatim", args.tag, args.commit, "--file", str(args.notes)]).returncode


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
