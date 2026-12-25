#!/usr/bin/env python3
"""Fails unless a mod is on the newest published MinecraftModConventions.

usage: film_version.py CHECKOUT

Run it when you send a film or gallery to a job queue. The job itself accepts every version from
scripts/oldest-film-version on, so a release while the job waits does not stop it.
"""

from __future__ import annotations

import re
import sys
import urllib.error
import urllib.request
from pathlib import Path

METADATA = "https://repo1.maven.org/maven2/io/github/brainage04/minecraftmodconventions/maven-metadata.xml"
VERSION_KEY = "minecraftmodconventions_version"
USED = re.compile(rf"^{VERSION_KEY}\s*=\s*(\d+\.\d+\.\d+)\s*$", re.M)
RELEASE = re.compile(r"<release>(\d+\.\d+\.\d+)</release>")
REQUEST_TIMEOUT_SECONDS = 30


class FilmVersionError(Exception):
    pass


def newest_release() -> str:
    try:
        with urllib.request.urlopen(METADATA, timeout=REQUEST_TIMEOUT_SECONDS) as response:
            release = RELEASE.search(response.read().decode("utf-8"))
    except (urllib.error.URLError, TimeoutError) as failure:
        raise FilmVersionError(f"cannot read {METADATA}: {failure}") from failure
    if not release:
        raise FilmVersionError(f"{METADATA} names no release")
    return release[1]


def numbers(version: str) -> tuple[int, ...]:
    return tuple(map(int, version.split(".")))


def require_version(checkout: Path, newest: str) -> str:
    properties = checkout / "gradle.properties"
    used = USED.search(properties.read_text(encoding="utf-8")) if properties.is_file() else None
    if not used:
        raise FilmVersionError(f"{properties} has no {VERSION_KEY} such as 3.11.0")
    if numbers(used[1]) < numbers(newest):
        raise FilmVersionError(f"{checkout} is on MinecraftModConventions {used[1]}, and {newest} is out. "
                               f"Move {VERSION_KEY} to {newest} before you film or take pictures.")
    return used[1]


def main(arguments: list[str]) -> int:
    if len(arguments) != 1:
        print(__doc__, file=sys.stderr)
        return 2
    try:
        print(f"MinecraftModConventions {require_version(Path(arguments[0]), newest_release())}")
    except FilmVersionError as failure:
        print(failure, file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
