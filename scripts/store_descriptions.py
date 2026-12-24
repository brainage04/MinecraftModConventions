#!/usr/bin/env python3
"""Copy every public mod's README to its Modrinth and CurseForge page.

usage: MODRINTH_TOKEN=... scripts/store_descriptions.py [--dry-run] [--published REPO,...]

The mods are the public GitHub repos that the account's Modrinth pages name as their source. The same slug finds the
CurseForge page. The README comes from the default branch.

Drafts are written. A page that players or a store's reviewers can already see is only reported, unless --published
names its repo. Only the description is written, nothing is submitted for review and no file is uploaded.
"""

from __future__ import annotations

import argparse
import json
import os
import re
import subprocess
import sys
import tempfile
import time
import urllib.error
import urllib.request
from concurrent.futures import ThreadPoolExecutor
from dataclasses import dataclass
from pathlib import Path
from typing import Any

from curseforge_session import ChromeSession, SyncError
from curseforge_sync import (
    ERROR_MAX_CHARS, REREAD_DEADLINE_SECONDS, REREAD_INTERVAL_SECONDS, CurseForgeClient, absolutize_readme,
    render_description,
)
from github_fleet import REPOSITORY_LIMIT, GitHubError, github

OWNER = "brainage04"
MODRINTH_API = "https://api.modrinth.com/v2"
USER_AGENT = f"{OWNER}/MinecraftModConventions"
REQUEST_TIMEOUT_SECONDS = 60
CLONES_AT_ONCE = 8
MODRINTH_DRAFT = "draft"
CURSEFORGE_DRAFT = "new"
SOURCE_URL = re.compile(rf"https://github\.com/{OWNER}/([A-Za-z0-9_.-]+?)(?:\.git)?/?")


@dataclass(frozen=True)
class Mod:
    repo: str
    slug: str
    readme: str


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
            raise SyncError(f"Modrinth answered {error.code} to {method} {path}: {error.read().decode(errors='replace')}") from error
        except OSError as error:
            raise SyncError(f"Modrinth can't be reached: {error}") from error
        return json.loads(text) if text else None

    def pages(self) -> list[dict[str, Any]]:
        return self.request("GET", f"/user/{OWNER}/projects")

    def save(self, slug: str, body: str) -> None:
        self.request("PATCH", f"/project/{slug}", {"body": body})
        if self.request("GET", f"/project/{slug}")["body"] != body:
            raise SyncError(f"Modrinth still shows the old description of {slug} after the save")


def public_repos() -> set[str]:
    options = ["--visibility", "public", "--no-archived", "--source", "--limit", REPOSITORY_LIMIT, "--json", "name"]
    return {repo["name"] for repo in json.loads(github("repo", "list", OWNER, *options))}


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


def read_mods(pages: list[dict[str, Any]], problems: list[str]) -> list[Mod]:
    public = public_repos()
    slugs: dict[str, str] = {}
    for page in pages:
        source = SOURCE_URL.fullmatch(page["source_url"] or "")
        if source is None:
            problems.append(f"{page['slug']}: its Modrinth page names no repo of {OWNER} as its source")
        elif source[1] in public:
            slugs[source[1]] = page["slug"]

    def read(repo: str) -> Mod | None:
        try:
            return Mod(repo, slugs[repo], fetch_readme(repo))
        except SyncError as error:
            problems.append(f"{repo}: {error}")
            return None

    with ThreadPoolExecutor(CLONES_AT_ONCE) as pool:
        return [mod for mod in pool.map(read, sorted(slugs, key=str.lower)) if mod is not None]


@dataclass
class Sync:
    dry_run: bool
    published: set[str]

    def decide(self, mod: Mod, store: str, status: str, is_draft: bool, is_same: bool) -> bool:
        """Prints what happens to a page and returns whether to write it."""
        if is_same:
            return False
        if not is_draft and mod.repo not in self.published:
            print(f"{mod.repo}: {store} differs from the README, not written because the page is {status}")
            return False
        print(f"{mod.repo}: {store} {'would be' if self.dry_run else 'is being'} updated")
        return not self.dry_run

    def modrinth(self, modrinth: Modrinth, pages: list[dict[str, Any]], mods: list[Mod]) -> None:
        by_slug = {page["slug"]: page for page in pages}
        for mod in mods:
            page = by_slug[mod.slug]
            if self.decide(mod, "Modrinth", page["status"], page["status"] == MODRINTH_DRAFT, page["body"] == mod.readme):
                modrinth.save(mod.slug, mod.readme)

    def curseforge(self, client: CurseForgeClient, mods: list[Mod], problems: list[str]) -> None:
        ids = {project["slug"]: int(project["id"]) for project in client.list_projects()}
        sent: dict[int, tuple[str, int]] = {}
        for mod in mods:
            project_id = ids.get(mod.slug)
            if project_id is None:
                problems.append(f"{mod.repo}: CurseForge has no page with the slug {mod.slug}")
                continue
            wanted = render_description(client, mod.readme)
            status = client.load_status(project_id)
            is_same = client.load_description(project_id) == wanted
            if self.decide(mod, "CurseForge", status, status == CURSEFORGE_DRAFT, is_same):
                text, kind = wanted
                client.save_project(project_id, {"description": {"description": text, "descriptionType": kind}})
                sent[project_id] = wanted
        await_descriptions(client, sent)


def await_descriptions(client: CurseForgeClient, sent: dict[int, tuple[str, int]]) -> None:
    """Rereads until every page shows what was sent, because CurseForge's servers keep separate copies of a page."""
    deadline = time.monotonic() + REREAD_DEADLINE_SECONDS
    while sent := {number: wanted for number, wanted in sent.items() if client.load_description(number) != wanted}:
        if time.monotonic() >= deadline:
            raise SyncError(
                f"CurseForge still shows the old description of {', '.join(map(str, sent))} "
                f"{REREAD_DEADLINE_SECONDS} seconds after the save"
            )
        time.sleep(REREAD_INTERVAL_SECONDS)


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("--dry-run", action="store_true", help="say what would be written and write nothing")
    parser.add_argument(
        "--published", type=lambda value: set(value.split(",")), default=set(), metavar="REPO,...",
        help="also write these repos' pages when they are no longer drafts",
    )
    return parser.parse_args(argv)


def run(args: argparse.Namespace, modrinth: Modrinth, client: CurseForgeClient) -> int:
    problems: list[str] = []
    pages = modrinth.pages()
    mods = read_mods(pages, problems)
    unknown = args.published - {mod.repo for mod in mods}
    if unknown:
        raise SyncError(f"No public mod with a Modrinth page is called {', '.join(sorted(unknown))}")
    sync = Sync(args.dry_run, args.published)
    sync.modrinth(modrinth, pages, mods)
    sync.curseforge(client, mods, problems)
    for problem in problems:
        print(problem, file=sys.stderr)
    print(f"Checked {len(mods)} mods")
    return 1 if problems else 0


def main() -> int:
    args = parse_args()
    token = os.environ.get("MODRINTH_TOKEN")
    if not token:
        print("store_descriptions: MODRINTH_TOKEN is not set", file=sys.stderr)
        return 1
    try:
        session = ChromeSession()
    except SyncError as error:
        print(f"store_descriptions: {error}", file=sys.stderr)
        return 1
    try:
        return run(args, Modrinth(token), CurseForgeClient(session))
    except (SyncError, GitHubError) as error:
        print(f"store_descriptions: {session.redact(str(error))[:ERROR_MAX_CHARS]}", file=sys.stderr)
        return 1


if __name__ == "__main__":
    raise SystemExit(main())
