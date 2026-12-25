#!/usr/bin/env python3
"""Gives a mod one commit before its first release. When only v1.0.0 is out, the tag moves with it.

usage: squash_history.py --save DIR [--check] REPO...

For each repo of brainage04:
1. Saves every ref in one bundle, and the issues, pull requests, releases and their files beside it. Restores the
   bundle once and compares it with GitHub.
2. Makes a commit with exactly the files of main. If main went on after v1.0.0, that is a second commit. Tries the
   push without sending it, so that a pre-push hook which refuses it does so before anything is switched off.
3. Switches every workflow but build.yml off, so that no moved tag starts a release, and reads that back. Lifts the
   rules that forbid moving main.
4. Moves main and v1.0.0 in one push, which GitHub refuses if either changed since step 1. Puts the rules back.
5. Switches the workflows on again once the build of the new main shows that GitHub has handled the push. Cancels a
   release that starts anyway: its store jobs wait for the jar, which takes longer than the watch does to see it.
6. Compares the files and the GitHub release with step 1.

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
BUILD = ".github/workflows/build.yml"
# GitHub created the build 3 seconds after a push (VeinMiner pushed at 20:58:41Z on 24 December 2026, see
# https://github.com/brainage04/VeinMiner/actions/runs/51665901295) and 21 seconds after the first push to a new repo
# (runs 51716200083 and 51717446438). The waits after the build are three times that. BUILD_APPEARS_SECONDS [GUESS] only
# limits how long a missing build is waited for, and the release stays off when it ends. POLL_SECONDS [GUESS] is short
# beside the 102 seconds between a release run and its first store job (IceSkates, run 51713372772).
BUILD_APPEARS_SECONDS = 600
AFTER_BUILD_SECONDS = 60
WATCH_SECONDS = 60
POLL_SECONDS = 5
RULE_FIELDS = ("name", "target", "enforcement", "bypass_actors", "conditions", "rules")
RELEASE_FIELDS = ("id", "tag_name", "name", "body", "draft", "prerelease", "published_at", "html_url")
ASSET_FIELDS = ("id", "name", "label", "size", "digest", "content_type", "browser_download_url")
LISTS = ("issues?state=all", "issues/comments?", "pulls?state=all", "pulls/comments?", "milestones?state=all", "releases?")


class Refused(Exception):
    pass


def address(repo: str) -> str:
    return f"https://github.com/{OWNER}/{repo}.git"


def git(folder: Path, *arguments: str, stdin: bytes | None = None, extra: dict[str, str] | None = None) -> str:
    result = subprocess.run(["git", "-C", str(folder), *arguments], input=stdin, capture_output=True, env=os.environ | (extra or {}))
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
    # Named by what it holds: a later run, after a branch was deleted, never replaces an earlier bundle.
    bundle = folder / f"history-{hashlib.sha256(json.dumps(before).encode()).hexdigest()[:8]}.bundle"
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


def same_files(work: Path, commit: str, message: str, *parents: str) -> str:
    """A new commit with the files and the date of the old one, by the owner as in the last commit he made himself."""
    date = git(work, "log", "-1", "--format=%cd", "--date=raw", commit)
    author = git(work, "log", "-1", f"--author=^{OWNER} <", "--format=%an%n%ae", commit)
    if not author:
        raise Refused(f"no commit is by {OWNER}, so the new one would have no author")
    name, email = author.splitlines()
    extra = {f"GIT_{role}_{key}": value for role in ("AUTHOR", "COMMITTER") for key, value in (("NAME", name), ("EMAIL", email), ("DATE", date))}
    return git(work, "commit-tree", f"{commit}^{{tree}}", *parents, "-m", message, extra=extra)


def new_history(repo: str, work: Path, before: dict[str, str]) -> dict[str, str]:
    """The new main, and the new tag if there is one. The dates come from the old commits, so every run gives the same."""
    old_main = before[MAIN]
    if TAG not in before:
        return {MAIN: same_files(work, old_main, repo)}
    if git(work, "cat-file", "-t", before[TAG]) != "tag":
        raise Refused(f"{FIRST_TAG} has no text of its own, so the release text could change")
    released = git(work, "rev-parse", f"{TAG}^{{commit}}")
    if git(work, "merge-base", released, old_main) != released:
        raise Refused(f"{FIRST_TAG} is not on main")
    root = same_files(work, released, repo)
    body = subprocess.run(["git", "-C", str(work), "cat-file", "tag", before[TAG]], capture_output=True, check=True).stdout
    tag = git(work, "hash-object", "-t", "tag", "-w", "--stdin", stdin=body.replace(released.encode(), root.encode(), 1))
    main = root if released == old_main else same_files(work, old_main, LATER_MESSAGE, "-p", root)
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


def may_release(path: str) -> bool:
    """GitHub's own workflows, such as CodeQL, have other paths and can't be switched off."""
    return path.startswith(".github/workflows/") and path != BUILD


def active_workflows(repo: str) -> list[str]:
    workflows = api(repo, "actions/workflows?per_page=100")["workflows"]
    return [str(workflow["id"]) for workflow in workflows if may_release(workflow["path"]) and workflow["state"] == "active"]


def rulesets(repo: str) -> dict[str, Any]:
    entries = [entry for entry in api(repo, "rulesets") if entry["source_type"] == "Repository" and entry["enforcement"] == "active"]
    return {str(entry["id"]): {key: value for key, value in api(repo, f"rulesets/{entry['id']}").items() if key in RULE_FIELDS} for entry in entries}


def set_ruleset(repo: str, number: str, rule: Any) -> None:
    with tempfile.NamedTemporaryFile("w", suffix=".json") as body:
        json.dump(rule, body)
        body.flush()
        api(repo, f"rulesets/{number}", "-X", "PUT", "--input", body.name)


def lift(repo: str, settings: Path) -> None:
    saved = {"workflows": active_workflows(repo), "rulesets": rulesets(repo)}
    settings.write_text(json.dumps(saved, indent=2) + "\n", encoding="utf-8")
    for number in saved["workflows"]:
        api(repo, f"actions/workflows/{number}/disable", "-X", "PUT")
    if active_workflows(repo):
        raise Refused("a workflow is still switched on, so nothing was moved")
    for number, rule in saved["rulesets"].items():
        set_ruleset(repo, number, rule | {"enforcement": "disabled"})


def put_rules_back(repo: str, settings: Path) -> None:
    saved = json.loads(settings.read_text(encoding="utf-8"))["rulesets"]
    for number, rule in saved.items():
        set_ruleset(repo, number, rule)
    if rulesets(repo) != saved:
        raise Refused(f"the rules in {settings} are not all back. Run this again.")


def put_back(repo: str, settings: Path) -> None:
    if not settings.exists():
        return
    put_rules_back(repo, settings)
    saved = json.loads(settings.read_text(encoding="utf-8"))["workflows"]
    for number in saved:
        api(repo, f"actions/workflows/{number}/enable", "-X", "PUT")
    if not set(saved) <= set(active_workflows(repo)):
        raise Refused(f"the workflows in {settings} are not all on again. Run this again.")
    settings.unlink()


def runs_of(repo: str, commit: str) -> list[Any]:
    return api(repo, f"actions/runs?head_sha={commit}")["workflow_runs"]


def wait_for_build(repo: str, commit: str) -> None:
    end = time.monotonic() + BUILD_APPEARS_SECONDS
    while not any(run["path"] == BUILD for run in runs_of(repo, commit)):
        if time.monotonic() > end:
            raise Refused(f"GitHub started no build of {commit[:8]}, so the release workflow stays off. Run this again when the build is there.")
        time.sleep(POLL_SECONDS)
    time.sleep(AFTER_BUILD_SECONDS)


def cancel_releases(repo: str, commits: set[str]) -> None:
    end = time.monotonic() + WATCH_SECONDS
    while True:
        started = [run for commit in commits for run in runs_of(repo, commit) if may_release(run["path"])]
        for run in started:
            api(repo, f"actions/runs/{run['id']}/cancel", "-X", "POST")
        if started:
            raise Refused(f"a release started and was cancelled, look at it now: {', '.join(run['html_url'] for run in started)}")
        if time.monotonic() > end:
            return
        time.sleep(POLL_SECONDS)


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
        leases = [f"--force-with-lease={name}:{before[name]}" for name in moved]
        push = ["--quiet", "--atomic", *leases, address(repo), *(f"{sha}:{name}" for name, sha in moved.items())]
        git(work, "push", "--dry-run", *push)
        if check:
            return
        try:
            lift(repo, settings)
            git(work, "push", *push)
        except BaseException:
            put_back(repo, settings)
            raise
        put_rules_back(repo, settings)
        wait_for_build(repo, after[MAIN])
        put_back(repo, settings)
        cancel_releases(repo, {after[MAIN], git(work, "rev-list", "--max-parents=0", after[MAIN])})
        now = refs(work, address(repo))
        if any(now[name] != sha for name, sha in after.items()):
            raise Refused("main or the tag is not where it was moved to")
        git(work, "fetch", "--quiet", "--no-tags", address(repo), f"+{MAIN}:refs/check/main")
        if changed := git(work, "diff", "--stat", before[MAIN], "refs/check/main"):
            raise Refused(f"main has other files now:\n{changed}")
        if release_state(every(repo, "releases?")) != release_state(releases):
            raise Refused(f"the GitHub release changed. The old one is in {folder}/releases.json")
        print(f"{repo}: main has {git(work, 'rev-list', '--count', 'refs/check/main')} commit(s) and the same files, nothing was released again")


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
