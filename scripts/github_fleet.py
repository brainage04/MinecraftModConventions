"""Finds the mods on GitHub: every repo of an owner that uses MinecraftModConventions, so that no list can miss one."""

from __future__ import annotations

import base64
import json
import subprocess
from collections.abc import Collection
from concurrent.futures import ThreadPoolExecutor

from mod_fleet import parse_properties

VERSION_KEY = "minecraftmodconventions_version"
REPOSITORY_LIMIT = "1000"
REQUESTS_AT_ONCE = 8


class GitHubError(Exception):
    pass


def github(*arguments: str) -> str:
    result = subprocess.run(["gh", *arguments], capture_output=True, text=True)
    if result.returncode:
        raise GitHubError(result.stderr.strip())
    return result.stdout


def gradle_property(repository: str, key: str) -> str | None:
    """The value on the default branch, empty for an empty one, or None for a repo without the property."""
    try:
        answer = json.loads(github("api", f"repos/{repository}/contents/gradle.properties"))
    except GitHubError as error:
        if "HTTP 404" in str(error):
            return None
        raise GitHubError(f"{repository} can't be read: {error}") from error
    return parse_properties(base64.b64decode(answer["content"]).decode("utf-8")).get(key)


def has_release(owner: str, repo: str) -> bool:
    """Drafts and prereleases don't count: GitHub's latest release is neither."""
    try:
        github("api", f"repos/{owner}/{repo}/releases/latest")
    except GitHubError as error:
        if "HTTP 404" in str(error):
            return False
        raise GitHubError(f"{owner}/{repo}'s releases can't be read: {error}") from error
    return True


def mod_versions(owner: str, skipped: Collection[str], public_only: bool = False) -> dict[str, str]:
    """The conventions version of each mod by repo name, without archived repos and forks."""
    return property_by_repo(owner, VERSION_KEY, skipped, public_only)


def property_by_repo(owner: str, key: str, skipped: Collection[str], public_only: bool = False) -> dict[str, str]:
    visibility = ["--visibility", "public"] if public_only else []
    options = ["--no-archived", "--source", "--limit", REPOSITORY_LIMIT, "--json", "name"]
    names = [repo["name"] for repo in json.loads(github("repo", "list", owner, *options, *visibility))]
    names = sorted(set(names) - set(skipped), key=str.lower)
    with ThreadPoolExecutor(REQUESTS_AT_ONCE) as pool:
        values = pool.map(lambda name: gradle_property(f"{owner}/{name}", key), names)
        return {name: value for name, value in zip(names, values, strict=True) if value is not None}
