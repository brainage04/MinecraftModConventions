#!/usr/bin/env python3
"""Copy every public mod's README to its Modrinth and CurseForge page.

usage: MODRINTH_TOKEN=... scripts/store_descriptions.py [--dry-run] [--published REPO,...]

A mod is a public GitHub repo with a project_slug in gradle.properties. Its page is the one with that slug whose source
link is the repo. The README comes from the default branch.

Drafts are written. For a page that players or a store's reviewers can already see, the difference is only printed,
unless --published names its repo. Only the description is written, nothing is submitted for review and no file is
uploaded.

A mod without a page is a problem once it has a GitHub release. Before that its page is still to come, and the output
names it. Under systemd that is once a day, remembered in the unit's STATE_DIRECTORY.
"""

from __future__ import annotations

import argparse
import difflib
import html
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from collections.abc import Callable
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass, field
from datetime import date
from pathlib import Path
from typing import Any

from curseforge_session import ChromeSession, SyncError
from curseforge_sync import (
    ERROR_MAX_CHARS, HTML_DESCRIPTION_TYPE, PROJECT_STATUS, REREAD_DEADLINE_SECONDS, REREAD_INTERVAL_SECONDS,
    CurseForgeClient, LiveProject, absolutize_readme, render_description, save_faults,
)
from github_fleet import GitHubError, has_release, property_by_repo

OWNER = "brainage04"
TEMPLATE = "ModernMinecraftModTemplate"
SLUG_KEY = "project_slug"
MODRINTH_API = "https://api.modrinth.com/v2"
USER_AGENT = f"{OWNER}/MinecraftModConventions"
REQUEST_TIMEOUT_SECONDS = 60
CLONES_AT_ONCE = 8
DRAFT = "draft"
IN_REVIEW = "in review"
CURSEFORGE_NEW = "new"
BLOCK_END = re.compile(r"(</(?:p|li|h\d|tr|summary)>|<br\s*/?>)")
LINK = re.compile(r"""<(?:a|img)\b[^>]*?\b(?:href|src)="([^"]*)"[^>]*>""")
TAG = re.compile(r"<[^>]+>")


@dataclass(frozen=True)
class Mod:
    repo: str
    slug: str
    readme: str

    def owns(self, source_url: str | None) -> bool:
        link = (source_url or "").rstrip("/").lower().removesuffix(".git")
        return link == f"https://github.com/{OWNER}/{self.repo}".lower()


class Modrinth:
    def __init__(self, token: str) -> None:
        self.token = token

    def request(self, method: str, path: str, body: dict[str, Any] | None = None) -> Any:
        request = urllib.request.Request(
            MODRINTH_API + path,
            method=method,
            data=None if body is None else json.dumps(body).encode(),
            headers={"Authorization": self.token, "User-Agent": USER_AGENT, "Content-Type": "application/json"},
        )
        try:
            with urllib.request.urlopen(request, timeout=REQUEST_TIMEOUT_SECONDS) as response:
                text = response.read()
        except urllib.error.HTTPError as error:
            answer = error.read().decode(errors="replace")
            raise SyncError(f"Modrinth answered {error.code} to {method} {path}: {answer}") from error
        except OSError as error:
            raise SyncError(f"Modrinth can't be reached: {error}") from error
        return json.loads(text) if text else None


def fetch_readme(repo: str) -> str:
    with tempfile.TemporaryDirectory() as folder:
        clone = ["git", "clone", "--quiet", "--depth", "1", f"https://github.com/{OWNER}/{repo}.git", folder]
        result = subprocess.run(clone, capture_output=True, text=True)
        if result.returncode:
            raise SyncError(result.stderr.strip())
        root = Path(folder)
        readme = root / "README.md"
        if not readme.is_file():
            raise SyncError("no README.md")
        return absolutize_readme(readme.read_text(encoding="utf-8"), f"{OWNER}/{repo}", root, root)


def visible_lines(text: str, is_html: bool) -> list[str]:
    if is_html:
        text = html.unescape(TAG.sub("", LINK.sub(r"(\1) ", BLOCK_END.sub(r"\1\n", text))))
    return [line.strip() for line in text.splitlines() if line.strip()]


def source_lines(text: str, is_html: bool) -> list[str]:
    return ["HTML" if is_html else "Markdown", *map(repr, text.splitlines(keepends=True))]


@dataclass
class Sync:
    dry_run: bool
    published: set[str]
    problems: list[str] = field(default_factory=list)

    def read_mods(self) -> list[Mod]:
        slugs = property_by_repo(OWNER, SLUG_KEY, {TEMPLATE}, public_only=True)

        def read(repo: str) -> Mod | None:
            try:
                return Mod(repo, slugs[repo], fetch_readme(repo))
            except SyncError as error:
                self.problems.append(f"{repo}: {error}")
                return None

        with ThreadPoolExecutor(CLONES_AT_ONCE) as pool:
            return [mod for mod in pool.map(read, slugs) if mod is not None]

    def may_write(self, mod: Mod, store: str, status: str, live: tuple[str, bool], wanted: tuple[str, bool]) -> bool:
        """Says what happens to a page that differs, and prints the difference when it stays as it is: the text a reader sees,
        or the source when only the formatting differs. Both sides are the text and whether it is HTML."""
        if status == DRAFT or mod.repo in self.published:
            print(f"{mod.repo}: {store} {'would be' if self.dry_run else 'is being'} updated")
            return not self.dry_run
        print(f"{mod.repo}: {store} is {status}, so this difference is not written")
        before, after = visible_lines(*live), visible_lines(*wanted)
        if before == after:
            before, after = source_lines(*live), source_lines(*wanted)
        for line in difflib.unified_diff(before, after, store, "README.md", n=0, lineterm=""):
            print(f"    {line}")
        return False

    def modrinth(self, modrinth: Modrinth, mods: list[Mod]) -> set[str]:
        """Returns the repos that have a page."""
        pages = {page["slug"]: page for page in modrinth.request("GET", f"/user/{OWNER}/projects")}
        found = set()
        for mod in mods:
            page = pages.get(mod.slug)
            if page is None:
                continue
            found.add(mod.repo)
            if not mod.owns(page["source_url"]):
                self.problems.append(f"{mod.repo}: the Modrinth page {mod.slug} links to another source")
            elif page["body"] != mod.readme and self.may_write(
                mod, "Modrinth", page["status"], (page["body"], False), (mod.readme, False)
            ):
                modrinth.request("PATCH", f"/project/{mod.slug}", {"body": mod.readme})
                if modrinth.request("GET", f"/project/{mod.slug}")["body"] != mod.readme:
                    self.problems.append(f"{mod.repo}: Modrinth still shows the old description after the save")
        return found

    def curseforge(self, client: CurseForgeClient, mods: list[Mod]) -> set[str]:
        """Returns the repos that have a page."""
        ids = {project["slug"]: int(project["id"]) for project in client.list_projects()}
        found = set()
        saved: list[tuple[str, LiveProject, dict[str, Any]]] = []
        try:
            for mod in mods:
                if mod.slug not in ids:
                    continue
                found.add(mod.repo)
                live = client.load_project(ids[mod.slug])
                if not mod.owns(live.source["sourceHostUrl"]):
                    self.problems.append(f"{mod.repo}: the CurseForge page {mod.slug} links to another source")
                    continue
                text, kind = render_description(client, mod.readme)
                if (live.description, live.description_type) != (text, kind) and self.may_write(
                    mod,
                    "CurseForge",
                    curseforge_status(client, live),
                    (live.description, live.description_type == HTML_DESCRIPTION_TYPE),
                    (text, kind == HTML_DESCRIPTION_TYPE),
                ):
                    body = {"description": {"description": text, "descriptionType": kind}}
                    client.save_project(live.project_id, body)
                    saved.append((mod.repo, live, body))
        finally:
            self.await_saves(client, saved)
        return found

    def await_saves(self, client: CurseForgeClient, saved: list[tuple[str, LiveProject, dict[str, Any]]]) -> None:
        """Rereads until every page shows what was sent and kept the rest, because CurseForge's servers keep separate
        copies of a page."""
        deadline = time.monotonic() + REREAD_DEADLINE_SECONDS
        while saved:
            faults = {
                repo: self.reread(client, before, sent)
                for repo, before, sent in saved
            }
            saved = [entry for entry in saved if faults[entry[0]]]
            if saved and time.monotonic() >= deadline:
                self.problems += [f"{repo}: CurseForge after the save: {'; '.join(faults[repo])}" for repo, *_ in saved]
                return
            if saved:
                time.sleep(REREAD_INTERVAL_SECONDS)

    @staticmethod
    def reread(client: CurseForgeClient, before: LiveProject, sent: dict[str, Any]) -> list[str]:
        """A page that can't be read doesn't keep the other saves from being checked."""
        try:
            return save_faults(before, client.load_project(before.project_id), sent, {"description"}, set())
        except SyncError as error:
            return [f"can't be read again: {error}"]

    def store(self, name: str, copy: Callable[[], set[str]]) -> set[str] | None:
        """One store that refuses a request doesn't keep the README from the other one."""
        try:
            return copy()
        except SyncError as error:
            self.problems.append(f"{name} stopped: {error}")
            return None


def first_run_today() -> bool:
    """True for every run by hand, and for the first one of a day under systemd."""
    folder = os.environ.get("STATE_DIRECTORY")
    if folder is None:
        return True
    seen = Path(folder) / "pages-to-come-named"
    today = date.today().isoformat()
    if seen.is_file() and seen.read_text() == today:
        return False
    seen.write_text(today)
    return True


def curseforge_status(client: CurseForgeClient, live: LiveProject) -> str:
    """CurseForge calls a project new until it is approved. Its review starts with the first file."""
    number = live.raw_project["status"]
    status = PROJECT_STATUS.get(number, f"status-{number}")
    if status != CURSEFORGE_NEW:
        return status
    return IN_REVIEW if client.has_files(live.project_id) else DRAFT


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--dry-run", action="store_true", help="say what would be written and write nothing")
    parser.add_argument(
        "--published", type=lambda value: set(value.split(",")), default=set(), metavar="REPO,...",
        help="also write these repos' pages when they are no longer drafts",
    )
    return parser.parse_args(argv)


def run(args: argparse.Namespace, modrinth: Modrinth, connect: Callable[[], CurseForgeClient]) -> list[str]:
    """Returns what went wrong."""
    sync = Sync(args.dry_run, args.published)
    mods = sync.read_mods()
    unknown = args.published - {mod.repo for mod in mods}
    if unknown:
        raise SyncError(f"No public mod is called {', '.join(sorted(unknown))}")
    on_modrinth = sync.store("Modrinth", lambda: sync.modrinth(modrinth, mods))
    on_curseforge = sync.store("CurseForge", lambda: sync.curseforge(connect(), mods))
    to_come = []
    for mod in mods:
        missing = [
            store for store, found in (("Modrinth", on_modrinth), ("CurseForge", on_curseforge))
            if found is not None and mod.repo not in found
        ]
        if not missing:
            continue
        try:
            released = has_release(OWNER, mod.repo)
        except GitHubError as error:
            sync.problems.append(str(error))
            continue
        if released:
            sync.problems += [f"{mod.repo}: no page on {store}" for store in missing]
        else:
            to_come.append(f"{mod.repo}: no page on {' or '.join(missing)} yet, and no release")
    if to_come and (args.dry_run or first_run_today()):
        print("\n".join(to_come))
    print(f"Checked {len(mods)} mods")
    return sync.problems


def main() -> int:
    args = parse_args()
    token = os.environ.get("MODRINTH_TOKEN")
    if not token:
        print("store_descriptions: MODRINTH_TOKEN is not set", file=sys.stderr)
        return 1
    redact: Callable[[str], str] = str

    def connect() -> CurseForgeClient:
        nonlocal redact
        session = ChromeSession()
        redact = session.redact
        return CurseForgeClient(session)

    try:
        problems = run(args, Modrinth(token), connect)
    except (SyncError, GitHubError) as error:
        problems = [str(error)]
    for problem in problems:
        print(f"store_descriptions: {redact(problem)[:ERROR_MAX_CHARS]}", file=sys.stderr)
    return 1 if problems else 0


if __name__ == "__main__":
    raise SystemExit(main())
