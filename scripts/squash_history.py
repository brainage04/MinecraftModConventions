#!/usr/bin/env python3
"""Gives a mod one commit before its first release. When only v1.0.0 is out, the tag moves with it.

usage: squash_history.py --save DIR [--check] REPO...

For each repo of brainage04:
1. Saves every ref in one bundle, and the issues, pull requests, releases and their files beside it. Restores the
   bundle once and compares it with GitHub.
2. Makes a commit with exactly the files of main. If main went on after v1.0.0, that is a second commit.
3. Switches every workflow off, so that no moved tag starts a release, and reads that back. Lifts the rules that
   forbid moving main.
4. Moves main and v1.0.0 in one push, which GitHub refuses if either changed since step 1.
5. Puts the rules and workflows back, compares the files and the GitHub release with step 1, and starts the build.

--check stops after step 2. A run that was cut off puts the settings back when it runs again.
Refuses a repo with another version tag, an open pull request, a running workflow, or a branch that starts from the old
history. Exits 1 with the reason.
"""

from __future__ import annotations

import argparse
import hashlib
import json
import os
import subprocess
import sys
import tempfile
import time
from pathlib import Path
from typing import Any

from github_fleet import GitHubError, github

OWNER = "brainage04"
FIRST_TAG = "v1.0.0"
MAIN = "refs/heads/main"
TAG = f"refs/tags/{FIRST_TAG}"
LATER_MESSAGE = "Changes since 1.0.0"
# GitHub creates the runs of a push shortly after it.
RUNS_APPEAR_SECONDS = 30
RULE_FIELDS = ("name", "target", "enforcement", "bypass_actors", "conditions", "rules")
RELEASE_FIELDS = ("id", "tag_name", "name", "body", "draft", "prerelease", "published_at", "html_url")
ASSET_FIELDS = ("id", "name", "label", "size", "digest", "content_type", "browser_download_url")
LISTS = ("issues?state=all", "issues/comments?", "pulls?state=all", "pulls/comments?", "milestones?state=all", "releases?")


class Refused(Exception):
    pass


def address(repo: str) -> str:
    return f"https://github.com/{OWNER}/{repo}.git"


def git(folder: Path, *arguments: str, stdin: bytes | None = None, dates: str | None = None) -> str:
    environment = dict(os.environ)
    if dates:
        environment |= {"GIT_AUTHOR_DATE": dates, "GIT_COMMITTER_DATE": dates}
    result = subprocess.run(["git", "-C", str(folder), *arguments], input=stdin, capture_output=True, env=environment)
    if result.returncode:
        raise Refused(f"git {arguments[0]} failed: {result.stderr.decode().strip()}")
    return result.stdout.decode().strip()


def api(repo: str, path: str, *options: str) -> Any:
    answer = github("api", f"repos/{OWNER}/{repo}/{path}", *options)
    return json.loads(answer) if answer.strip() else None


def every(repo: str, path: str) -> list[Any]:
    pages = json.loads(github("api", "--paginate", "--slurp", f"repos/{OWNER}/{repo}/{path}&per_page=100"))
    return [entry for page in pages for entry in page]


def refs(folder: Path, source: str) -> dict[str, str]:
    rows = [line.split("\t") for line in git(folder, "ls-remote", source).splitlines()]
    return {name: sha for sha, name in rows if name != "HEAD" and not name.endswith("^{}")}


def release_state(releases: list[Any]) -> list[Any]:
    """What a reader or a download sees of each release. GitHub changes the other fields when a tag moves."""
    return [
        {key: release[key] for key in RELEASE_FIELDS}
        | {"assets": sorted(({key: asset[key] for key in ASSET_FIELDS} for asset in release["assets"]), key=lambda asset: asset["id"])}
        for release in releases
    ]


def save(repo: str, work: Path, folder: Path) -> tuple[dict[str, str], list[Any]]:
    """Saves the repo in the folder and leaves every ref in the bare repo `work`."""
    before = refs(work, address(repo))
    git(work, "fetch", "--quiet", "--no-tags", address(repo), "+refs/*:refs/*")
    folder.mkdir(parents=True, exist_ok=True)
    bundle = folder / "history.bundle"
    git(work, "bundle", "create", "--quiet", str(bundle), "--all")
    with tempfile.TemporaryDirectory(dir=folder) as restored:
        git(Path(restored), "clone", "--quiet", "--mirror", str(bundle), "back")
        if refs(work, str(Path(restored, "back"))) != before or refs(work, address(repo)) != before:
            raise Refused("the saved bundle does not hold what GitHub has. Run this again.")
    lists = {path.partition("?")[0]: every(repo, path) for path in LISTS}
    for name, entries in lists.items():
        (folder / f"{name.replace('/', '-')}.json").write_text(json.dumps(entries, indent=2) + "\n", encoding="utf-8")
    releases = lists["releases"]
    for asset in (asset for release in releases for asset in release["assets"]):
        path = folder / "files" / str(asset["id"]) / asset["name"]
        if not path.exists():
            path.parent.mkdir(parents=True, exist_ok=True)
            part = path.with_name(f"{path.name}.part")
            with part.open("wb") as file:
                command = ["gh", "api", f"repos/{OWNER}/{repo}/releases/assets/{asset['id']}", "-H", "Accept: application/octet-stream"]
                subprocess.run(command, stdout=file, check=True)
            part.rename(path)
        with path.open("rb") as file:
            digest = f"sha256:{hashlib.file_digest(file, 'sha256').hexdigest()}"
        if digest != asset["digest"]:
            path.unlink()
            raise Refused(f"the saved {asset['name']} differs from GitHub's. Run this again.")
    return before, releases


def root_commit(repo: str, work: Path, commit: str) -> str:
    return git(work, "commit-tree", f"{commit}^{{tree}}", "-m", repo, dates=git(work, "log", "-1", "--format=%cd", "--date=raw", commit))


def new_history(repo: str, work: Path, before: dict[str, str]) -> dict[str, str]:
    """The new main, and the new tag if there is one. The dates come from the old commits, so every run gives the same."""
    old_main = before[MAIN]
    if TAG not in before:
        return {MAIN: root_commit(repo, work, old_main)}
    if git(work, "cat-file", "-t", before[TAG]) != "tag":
        raise Refused(f"{FIRST_TAG} has no text of its own, so the release text could change")
    released = git(work, "rev-parse", f"{TAG}^{{commit}}")
    if git(work, "merge-base", released, old_main) != released:
        raise Refused(f"{FIRST_TAG} is not on main")
    root = root_commit(repo, work, released)
    body = subprocess.run(["git", "-C", str(work), "cat-file", "tag", before[TAG]], capture_output=True, check=True).stdout
    tag = git(work, "hash-object", "-t", "tag", "-w", "--stdin", stdin=body.replace(released.encode(), root.encode(), 1))
    main = root
    if released != old_main:
        dates = git(work, "log", "-1", "--format=%cd", "--date=raw", old_main)
        main = git(work, "commit-tree", f"{old_main}^{{tree}}", "-p", root, "-m", LATER_MESSAGE, dates=dates)
    return {MAIN: main, TAG: tag}


def refuse_open_work(repo: str, work: Path, before: dict[str, str], releases: list[Any], new_main: str) -> None:
    versions = [name for name in before if name.startswith("refs/tags/v") and name != TAG]
    if versions:
        raise Refused(f"it already has the version tags {', '.join(name.removeprefix('refs/tags/') for name in versions)}")
    if (TAG in before) != any(release["tag_name"] == FIRST_TAG and not release["draft"] for release in releases):
        raise Refused(f"{FIRST_TAG} has a tag or a release, but not both. Delete the one that is there first.")
    pulls = [f"#{pull['number']}" for pull in every(repo, "pulls?state=open")]
    if pulls:
        raise Refused(f"these pull requests are open: {', '.join(pulls)}")
    root = git(work, "rev-list", "--max-parents=0", new_main)
    old = [
        name.removeprefix("refs/heads/")
        for name in before
        if name.startswith("refs/heads/") and name != MAIN and git(work, "rev-list", "--max-parents=0", name) != root
    ]
    if old:
        raise Refused(f"these branches start from the old history: {', '.join(old)}. They are saved, so put what main lacks on {new_main} and delete them.")
    for status in ("queued", "in_progress"):
        if api(repo, f"actions/runs?status={status}")["total_count"]:
            raise Refused("a workflow is running. Wait for it, then run this again.")


def own_workflows(repo: str) -> dict[str, str]:
    """The state of each workflow in the repo by id. GitHub's own ones, such as CodeQL, can't be switched off here."""
    workflows = api(repo, "actions/workflows?per_page=100")["workflows"]
    return {str(workflow["id"]): workflow["state"] for workflow in workflows if workflow["path"].startswith(".github/workflows/")}


def rulesets(repo: str) -> dict[str, Any]:
    entries = [entry for entry in api(repo, "rulesets") if entry["source_type"] == "Repository" and entry["enforcement"] == "active"]
    return {str(entry["id"]): {key: value for key, value in api(repo, f"rulesets/{entry['id']}").items() if key in RULE_FIELDS} for entry in entries}


def set_ruleset(repo: str, number: str, rule: Any) -> None:
    with tempfile.NamedTemporaryFile("w", suffix=".json") as body:
        json.dump(rule, body)
        body.flush()
        api(repo, f"rulesets/{number}", "-X", "PUT", "--input", body.name)


def lift(repo: str, settings: Path) -> None:
    active = [number for number, state in own_workflows(repo).items() if state == "active"]
    settings.write_text(json.dumps({"workflows": active, "rulesets": rulesets(repo)}, indent=2) + "\n", encoding="utf-8")
    for number in active:
        api(repo, f"actions/workflows/{number}/disable", "-X", "PUT")
    if "active" in own_workflows(repo).values():
        raise Refused("a workflow is still switched on, so nothing was moved")
    for number, rule in json.loads(settings.read_text(encoding="utf-8"))["rulesets"].items():
        set_ruleset(repo, number, rule | {"enforcement": "disabled"})


def put_back(repo: str, settings: Path) -> None:
    if not settings.exists():
        return
    saved = json.loads(settings.read_text(encoding="utf-8"))
    for number, rule in saved["rulesets"].items():
        set_ruleset(repo, number, rule)
    for number in saved["workflows"]:
        api(repo, f"actions/workflows/{number}/enable", "-X", "PUT")
    states = own_workflows(repo)
    if rulesets(repo) != saved["rulesets"] or any(states[number] != "active" for number in saved["workflows"]):
        raise Refused(f"the settings in {settings} are not all back. Run this again.")
    settings.unlink()


def runs_of(repo: str, commit: str) -> list[str]:
    runs = api(repo, f"actions/runs?head_sha={commit}")["workflow_runs"]
    return [run["html_url"] for run in runs if run["path"].startswith(".github/workflows/")]


def squash(repo: str, saves: Path, check: bool) -> None:
    settings = saves / f"{repo}-settings.json"
    put_back(repo, settings)
    with tempfile.TemporaryDirectory(dir=saves) as temporary:
        work = Path(temporary)
        git(work, "init", "--quiet", "--bare")
        old_main = refs(work, address(repo))[MAIN]
        folder = saves / f"{repo}-{old_main[:8]}"
        before, releases = save(repo, work, folder)
        print(f"{repo}: saved and restored once in {folder}")
        after = new_history(repo, work, before)
        moved = {name: sha for name, sha in after.items() if before[name] != sha}
        if not moved:
            print(f"{repo}: already done, main is {after[MAIN]}")
            return
        refuse_open_work(repo, work, before, releases, after[MAIN])
        print(f"{repo}: main {before[MAIN][:8]} becomes {after[MAIN]}" + (f", {FIRST_TAG} moves with it" if TAG in after else ""))
        if check:
            return
        try:
            lift(repo, settings)
            leases = [f"--force-with-lease={name}:{before[name]}" for name in moved]
            git(work, "push", "--quiet", "--atomic", *leases, address(repo), *(f"{sha}:{name}" for name, sha in moved.items()))
            time.sleep(RUNS_APPEAR_SECONDS)
            started = runs_of(repo, after[MAIN])
        finally:
            put_back(repo, settings)
        if started:
            raise Refused(f"these runs started although every workflow was off, look at them now: {', '.join(started)}")
        now = refs(work, address(repo))
        if any(now[name] != sha for name, sha in after.items()):
            raise Refused("main or the tag is not where it was moved to")
        git(work, "fetch", "--quiet", "--no-tags", address(repo), f"+{MAIN}:refs/check/main")
        if changed := git(work, "diff", "--stat", before[MAIN], "refs/check/main"):
            raise Refused(f"main has other files now:\n{changed}")
        if release_state(every(repo, "releases?")) != release_state(releases):
            raise Refused(f"the GitHub release changed. The old one is in {folder}/releases.json")
        print(f"{repo}: main has {git(work, 'rev-list', '--count', 'refs/check/main')} commit(s) and the same files, nothing was released again")
        github("workflow", "run", "build.yml", "--repo", f"{OWNER}/{repo}", "--ref", "main")


def main(arguments: list[str]) -> int:
    parser = argparse.ArgumentParser(prog="squash_history.py", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--save", type=Path, required=True)
    parser.add_argument("--check", action="store_true")
    parser.add_argument("repos", nargs="+", metavar="REPO")
    args = parser.parse_args(arguments)
    args.save.mkdir(parents=True, exist_ok=True)
    for repo in args.repos:
        try:
            squash(repo, args.save.resolve(), args.check)
        except (GitHubError, Refused, subprocess.CalledProcessError) as error:
            print(f"{repo}: {error}", file=sys.stderr)
            return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
