#!/usr/bin/env python3
"""Checks that every published mod follows the shared versions, dependencies, license and release numbers.

usage: mod_consistency.py [--workspace DIR] [--rev REV] [--stores] [--json FILE] [MOD...]

Reads each mod's committed files at REV (default origin/HEAD, so fetch first) from its clone in the
workspace. The mods and their known exceptions are in mod-consistency.json, and the shared versions are
the baseline in mod-fleet.json. A mod fails when:

- gradle.properties has another version than the baseline
- a production manifest lacks a shared dependency entry or declares another range
- LICENSE is missing or differs from the shared MIT text, or a manifest names another license
- shipped code uses reflection in a file without an exception
- an exception matches nothing, so the list only holds differences that exist

With --stores it also reads GitHub, Modrinth and CurseForge, and a mod fails when:

- it is on neither store and mod_version is not 1.0.0, a v1.0.0 tag already exists, or CHANGELOG.md
  describes more than a first release
- it is on a store and mod_version is neither the newest release nor the next number after it
- GitHub, Modrinth and CurseForge have different released versions

Prints one line per failure and exits 1 when there is one. A bad argument, a missing clone or a source
that cannot be read exits 2.
"""
from __future__ import annotations

import argparse
import io
import json
import re
import subprocess
import sys
import tarfile
import tomllib
import urllib.error
import urllib.request
from datetime import UTC, datetime
from pathlib import Path
from typing import Any, Mapping, NamedTuple

from mod_fleet import DEFAULT_MANIFEST, parse_properties

CONFIG = Path(__file__).with_name("mod-consistency.json")
LICENSE_NAME = "MIT"
LICENSE_FILE = Path(__file__).parent.parent / "LICENSE"
LIBRARY = "BrainageLib"
LIBRARY_ID = "brainagelib"
LIBRARY_PACKAGE = "io.github.brainage04.brainagelib"
FIRST_VERSION = "1.0.0"
REQUEST_TIMEOUT_SECONDS = 30
USER_AGENT = "brainage04/MinecraftModConventions"
CURSEFORGE_PAGE_SIZE = 50
CURSEFORGE_APPROVED = 4  # FileStatus in https://docs.curseforge.com/rest-api/#tocS_FileStatus
CURSEFORGE_RELEASE = 1  # FileReleaseType in https://docs.curseforge.com/rest-api/#tocS_FileReleaseType


class Version(NamedTuple):
    """A shared version: its key in the baseline, and the gradle.properties names that hold it."""

    baseline: str
    names: tuple[str, ...]
    required: bool


VERSIONS = {
    "minecraft": Version("minecraftVersion", ("minecraft_version", "mod.lib.minecraft"), True),
    "fabric_loader": Version("loaderVersion", ("loader_version", "mod.lib.fabric.loader"), True),
    "fabric_api": Version("fabricApiVersion", ("fabric_api_version", "mod.lib.fabric.api"), True),
    # The manifest's java entry fails when this is missing and the manifest does not name the version itself.
    "java": Version("javaVersion", ("java_version",), False),
    "conventions": Version("conventionsVersion", ("minecraftmodconventions_version",), True),
    "neoforge": Version("neoforgeVersion", ("neoforge_version",), False),
    "brainagelib": Version("brainagelibVersion", ("brainagelib_version",), False),
}
MOD_VERSION_NAMES = ("mod_version", "mod.meta.version", "version")

TEST_PARTS = frozenset((
    "test", "tests", "gametest", "clientChecks", "recording", "gallery", "testworld", "testSupport", "test-fixtures",
    "gradle-plugin", "buildSrc", "build", "run",
))
SOURCE_ROOT = re.compile(r"/(?:java|kotlin|resources)/")
SHIPPED_SOURCE = re.compile(r"(?:^|/)src/(?:main|client|server|shared|fabric|neoforge)/(?:java|kotlin)/.*\.(?:java|kt)$")
FABRIC_MANIFEST = re.compile(r"(?:^|/)src/(?:main|fabric)/resources/fabric\.mod\.json$")
NEOFORGE_MANIFEST = re.compile(r"(?:^|/)src/(?:main|neoforge)/resources/META-INF/neoforge\.mods\.toml$")
REFLECTION = re.compile(
    r"Class\.forName"
    r"|\.get(?:Declared)?(?:Fields?|Methods?|Constructors?)\("
    r"|\.setAccessible\(|\.isAccessible = true"
    r"|MethodHandles|ReflectionHelper"
    r"|java\.lang\.reflect\.(?:Method|Field|Constructor|InvocationTargetException)\b"
)
PLACEHOLDER = re.compile(r"\$\{(\w+)\}")
RELEASE_NUMBER = re.compile(r"v?(\d+\.\d+\.\d+)")
# Both stores hold one file per loader or Minecraft version, such as 1.0.0-neoforge.
MODRINTH_NUMBER = re.compile(r"(\d+\.\d+\.\d+)(?:[-+].*)?")
CURSEFORGE_FILE = re.compile(r"-(\d+\.\d+\.\d+)(?:[-+].*)?\.jar$")
CHANGELOG_VERSION = re.compile(r"^#+\s*\[?v?(\d+\.\d+\.\d+)\b", re.MULTILINE)


class Problem(NamedTuple):
    id: str
    message: str


class Releases(NamedTuple):
    """The released versions in each place. None means the mod has no page there that the public can see."""

    tags: frozenset[str]
    github: frozenset[str]
    modrinth: frozenset[str] | None
    curseforge: frozenset[str] | None


def is_shipped(path: str) -> bool:
    source_set = SOURCE_ROOT.split(path, maxsplit=1)[0]
    return TEST_PARTS.isdisjoint(source_set.split("/"))


def read_files(clone: Path, rev: str) -> dict[str, str]:
    """The committed text files the checks read, by path."""
    result = subprocess.run(["git", "archive", "--format=tar", rev], cwd=clone, capture_output=True)
    if result.returncode:
        raise ValueError(f"cannot read {rev} in {clone}: {result.stderr.decode().strip()}")
    files = {}
    with tarfile.open(fileobj=io.BytesIO(result.stdout)) as archive:
        for member in archive:
            path = member.name
            wanted = path in ("LICENSE", "gradle.properties", "CHANGELOG.md") or (
                is_shipped(path)
                and any(pattern.search(path) for pattern in (SHIPPED_SOURCE, FABRIC_MANIFEST, NEOFORGE_MANIFEST))
            )
            if wanted and member.isfile():
                files[path] = archive.extractfile(member).read().decode("utf-8")
    return files


def first_value(values: Mapping[str, str], names: tuple[str, ...]) -> str | None:
    return next((values[name] for name in names if name in values), None)


def expand(text: str, values: Mapping[str, str]) -> str:
    """Fills in ${name} as the build does. BuildTools writes mod.lib.minecraft as ${lib_minecraft}."""
    dotted = {name.removeprefix("mod.").replace(".", "_"): value for name, value in values.items()}
    return PLACEHOLDER.sub(lambda match: values.get(match[1], dotted.get(match[1], match[0])), text)


def next_major(version: str) -> str:
    return f"{int(version.split('.')[0]) + 1}.0.0"


def version_problems(values: Mapping[str, str], has_neoforge: bool, baseline: Mapping[str, str]) -> list[Problem]:
    problems = []
    for key, version in VERSIONS.items():
        expected = baseline[version.baseline]
        actual = first_value(values, version.names)
        if actual is None:
            if version.required or (key == "neoforge" and has_neoforge):
                problems.append(Problem(f"version.{key}", f"gradle.properties has no {version.names[0]}, expected {expected}"))
        elif actual != expected:
            problems.append(Problem(f"version.{key}", f"gradle.properties has {version.names[0]} {actual}, expected {expected}"))
    return problems


def expected_fabric(baseline: Mapping[str, str], uses_library: bool) -> dict[str, str]:
    expected = {
        "fabricloader": f">={baseline['loaderVersion']}",
        "minecraft": f"~{baseline['minecraftVersion']}",
        "java": f">={baseline['javaVersion']}",
        "fabric-api": "*",
    }
    if uses_library:
        library = baseline["brainagelibVersion"]
        expected[LIBRARY_ID] = f">={library} <{next_major(library)}"
    return expected


def expected_neoforge(baseline: Mapping[str, str], uses_library: bool) -> dict[str, str]:
    expected = {
        "neoforge": f"[{baseline['neoforgeVersion']},)",
        # The conventions plugin computes this range from minecraft_version.
        "minecraft": "${minecraft_version_range}",
    }
    if uses_library:
        library = baseline["brainagelibVersion"]
        expected[LIBRARY_ID] = f"[{library},{next_major(library)})"
    return expected


def neoforge_depends(manifest: Mapping[str, Any]) -> dict[str, str]:
    """The required dependencies by mod id. An optional one is left out, so it counts as missing."""
    return {
        entry["modId"]: entry.get("versionRange")
        for entries in manifest.get("dependencies", {}).values()
        for entry in entries
        if entry.get("type") == "required"
    }


def read_manifests(files: Mapping[str, str], values: Mapping[str, str]) -> dict[str, dict[str, Any]]:
    """The loader, license and dependencies each production manifest declares, by path."""
    manifests = {}
    for path, text in files.items():
        if FABRIC_MANIFEST.search(path):
            manifest = json.loads(expand(text, values))
            manifests[path] = {"loader": "fabric", "license": manifest.get("license"), "depends": manifest.get("depends", {})}
        elif NEOFORGE_MANIFEST.search(path):
            manifest = tomllib.loads(expand(text, values))
            manifests[path] = {"loader": "neoforge", "license": manifest.get("license"), "depends": neoforge_depends(manifest)}
    return manifests


def dependency_problems(manifests: Mapping[str, dict[str, Any]], baseline: Mapping[str, str], uses_library: bool) -> list[Problem]:
    if not manifests:
        return [Problem("manifest", "has no fabric.mod.json or neoforge.mods.toml")]
    problems = []
    for path, manifest in manifests.items():
        loader = manifest["loader"]
        expected = (expected_fabric if loader == "fabric" else expected_neoforge)(baseline, uses_library)
        for dependency, version_range in expected.items():
            actual = manifest["depends"].get(dependency)
            if actual != version_range:
                found = "does not require it" if actual is None else f"has {actual}"
                problems.append(Problem(f"depends.{loader}.{dependency}", f"{path} {found}: expected {dependency} {version_range}"))
    return problems


def license_problems(files: Mapping[str, str], manifests: Mapping[str, dict[str, Any]], shared_license: str) -> list[Problem]:
    problems = []
    text = files.get("LICENSE")
    if text is None:
        problems.append(Problem("license.text", "LICENSE is missing"))
    elif text.strip() != shared_license.strip():
        ours, shared = text.strip().splitlines()[:1], shared_license.strip().splitlines()[:1]
        detail = "the text differs" if ours == shared else f"it starts with {''.join(ours)!r}, expected {''.join(shared)!r}"
        problems.append(Problem("license.text", f"LICENSE is not the shared {LICENSE_NAME} text: {detail}"))
    problems += [
        Problem("license.metadata", f"{path} names the license {manifest['license']!r}, expected {LICENSE_NAME!r}")
        for path, manifest in manifests.items()
        if manifest["license"] != LICENSE_NAME
    ]
    return problems


def reflection_files(files: Mapping[str, str]) -> list[str]:
    return [path for path, text in files.items() if SHIPPED_SOURCE.search(path) and REFLECTION.search(text)]


def number(version: str) -> tuple[int, ...]:
    return tuple(int(part) for part in version.split("."))


def next_versions(version: str) -> tuple[str, str, str]:
    major, minor, patch = number(version)
    return f"{major}.{minor}.{patch + 1}", f"{major}.{minor + 1}.0", f"{major + 1}.0.0"


def join(versions: frozenset[str] | set[str]) -> str:
    return ", ".join(sorted(versions, key=number))


def release_problems(mod_version: str | None, changelog: str | None, releases: Releases) -> list[Problem]:
    published = (releases.modrinth or frozenset()) | (releases.curseforge or frozenset())
    if not published:
        problems = []
        if mod_version != FIRST_VERSION:
            existing = f" (existing tags: {join(releases.tags)})" if releases.tags else ""
            problems.append(Problem("release.first", f"mod_version is {mod_version}, a first store release is {FIRST_VERSION}{existing}"))
        if FIRST_VERSION in releases.tags:
            problems.append(Problem("release.tag", f"the tag v{FIRST_VERSION} already exists, so the first store release cannot use it"))
        described = set(CHANGELOG_VERSION.findall(changelog or ""))
        if described - {FIRST_VERSION}:
            problems.append(Problem("release.changelog", f"CHANGELOG.md describes {join(described)}, a first release describes only {FIRST_VERSION}"))
        return problems

    released = published | releases.github
    newest = max(released, key=number)
    allowed = (newest, *next_versions(newest))
    problems = []
    if mod_version not in allowed:
        problems.append(Problem("release.next", f"mod_version is {mod_version}, after {newest} comes {', '.join(allowed[1:])}"))
    for place, versions in (("GitHub", releases.github), ("Modrinth", releases.modrinth), ("CurseForge", releases.curseforge)):
        missing = released - (versions or frozenset())
        if missing:
            reason = f": the mod has no public {place} page" if versions is None else ""
            problems.append(Problem(f"release.{place.lower()}", f"{place} lacks {join(missing)}{reason}"))
    return problems


def covers(exception: str, problem_id: str) -> bool:
    return problem_id == exception or problem_id.startswith(exception + ".")


def apply_exceptions(problems: list[Problem], exceptions: Mapping[str, str], stores: bool) -> list[Problem]:
    kept = [problem for problem in problems if not any(covers(key, problem.id) for key in exceptions)]
    for key in exceptions:
        if not stores and covers("release", key):
            continue
        if not any(covers(key, problem.id) for problem in problems):
            kept.append(Problem(key, f"the exception {key} matches nothing: remove it from {CONFIG.name}"))
    return kept


def inspect(
    name: str,
    files: Mapping[str, str],
    exceptions: Mapping[str, str],
    baseline: Mapping[str, str],
    shared_license: str,
    releases: Releases | None = None,
) -> dict[str, Any]:
    """Everything the checks read about one mod, and its problems."""
    values = parse_properties(files.get("gradle.properties", ""))
    manifests = read_manifests(files, values)
    uses_library = name != LIBRARY and (
        any(LIBRARY_ID in manifest["depends"] for manifest in manifests.values())
        or any(SHIPPED_SOURCE.search(path) and LIBRARY_PACKAGE in text for path, text in files.items())
    )
    loaders = sorted({manifest["loader"] for manifest in manifests.values()})
    reflection = reflection_files(files)
    mod_version = first_value(values, MOD_VERSION_NAMES)
    problems = [
        *version_problems(values, "neoforge" in loaders, baseline),
        *dependency_problems(manifests, baseline, uses_library),
        *license_problems(files, manifests, shared_license),
        *(Problem(f"reflection.{path}", f"{path} uses reflection") for path in reflection),
    ]
    if releases is not None:
        problems += release_problems(mod_version, files.get("CHANGELOG.md"), releases)
    return {
        "name": name,
        "modVersion": mod_version,
        "versions": {key: first_value(values, version.names) for key, version in VERSIONS.items()},
        "loaders": loaders,
        "manifests": manifests,
        "licenseFirstLine": files.get("LICENSE", "").strip().split("\n", 1)[0] or None,
        "reflection": reflection,
        "releases": None if releases is None else {
            place: None if versions is None else sorted(versions, key=number) for place, versions in releases._asdict().items()
        },
        "exceptions": dict(exceptions),
        "problems": [problem._asdict() for problem in apply_exceptions(problems, exceptions, releases is not None)],
    }


def fetch(url: str) -> Any:
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    try:
        with urllib.request.urlopen(request, timeout=REQUEST_TIMEOUT_SECONDS) as response:
            return json.load(response)
    except (urllib.error.URLError, TimeoutError, json.JSONDecodeError) as failure:
        raise ValueError(f"cannot read {url}: {failure}") from failure


def release_numbers(names: list[str]) -> frozenset[str]:
    return frozenset(match[1] for match in map(RELEASE_NUMBER.fullmatch, names) if match)


def github_list(path: str, jq: str) -> frozenset[str]:
    result = subprocess.run(["gh", "api", "--paginate", f"{path}?per_page=100", "--jq", jq], capture_output=True, text=True)
    if result.returncode:
        raise ValueError(f"cannot read {path}: {result.stderr.strip()}")
    return release_numbers(result.stdout.splitlines())


def modrinth_releases(owner: str) -> dict[str, frozenset[str]]:
    """The released versions of each public Modrinth project, by the lower-case URL of its GitHub repo."""
    projects = {}
    for project in fetch(f"https://api.modrinth.com/v2/user/{owner}/projects"):
        versions = set()
        for version in fetch(f"https://api.modrinth.com/v2/project/{project['id']}/version"):
            if version["version_type"] != "release":
                continue
            match = MODRINTH_NUMBER.fullmatch(version["version_number"])
            if match is None:
                raise ValueError(f"Modrinth version {version['version_number']} of {project['slug']} does not start with a number")
            versions.add(match[1])
        projects[(project["source_url"] or "").rstrip("/").lower()] = frozenset(versions)
    return projects


def curseforge_releases(project: int) -> frozenset[str] | None:
    """The versions of the approved release files. None before the first one is approved: CurseForge then lists no files."""
    versions = set()
    page = 0
    while True:
        files = fetch(f"https://www.curseforge.com/api/v1/mods/{project}/files?pageIndex={page}&pageSize={CURSEFORGE_PAGE_SIZE}")["data"]
        for file in files:
            if file["status"] != CURSEFORGE_APPROVED or file["releaseType"] != CURSEFORGE_RELEASE:
                continue
            match = CURSEFORGE_FILE.search(file["fileName"])
            if match is None:
                raise ValueError(f"CurseForge file {file['fileName']} of project {project} has no version in its name")
            versions.add(match[1])
        if len(files) < CURSEFORGE_PAGE_SIZE:
            return frozenset(versions) or None
        page += 1


def main(argv: list[str]) -> int:
    parser = argparse.ArgumentParser(prog="mod_consistency.py", description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("mods", nargs="*", metavar="MOD")
    parser.add_argument("--workspace", type=Path, default=Path(__file__).resolve().parents[2])
    parser.add_argument("--rev", default="origin/HEAD")
    parser.add_argument("--stores", action="store_true")
    parser.add_argument("--json", type=Path, metavar="FILE")
    args = parser.parse_args(argv)

    fleet = json.loads(DEFAULT_MANIFEST.read_text(encoding="utf-8"))
    mods = json.loads(CONFIG.read_text(encoding="utf-8"))["mods"]
    unknown = sorted(set(args.mods) - set(mods))
    if unknown:
        parser.error(f"not in {CONFIG.name}: {', '.join(unknown)}")
    owner = fleet["owner"]
    shared_license = LICENSE_FILE.read_text(encoding="utf-8")
    try:
        modrinth = modrinth_releases(owner) if args.stores else {}
        results = []
        for name in args.mods or mods:
            mod = mods[name]
            files = read_files(args.workspace / mod.get("folder", name), args.rev)
            releases = None
            if args.stores:
                project = mod.get("curseforgeProject")
                releases = Releases(
                    github_list(f"repos/{owner}/{name}/tags", ".[].name"),
                    github_list(f"repos/{owner}/{name}/releases", ".[] | select(.draft | not) | .tag_name"),
                    modrinth.get(f"https://github.com/{owner}/{name}".lower()),
                    None if project is None else curseforge_releases(project),
                )
            results.append(inspect(name, files, mod.get("exceptions", {}), fleet["baseline"], shared_license, releases))
        if args.json:
            report = {"generatedAt": datetime.now(UTC).isoformat(timespec="seconds"), "rev": args.rev, "baseline": fleet["baseline"], "mods": results}
            args.json.write_text(json.dumps(report, indent=2) + "\n", encoding="utf-8")
    except (OSError, ValueError) as failure:
        print(f"mod_consistency: {failure}", file=sys.stderr)
        return 2

    failed = False
    for result in results:
        for problem in result["problems"]:
            failed = True
            print(f"{result['name']}: {problem['message']} [{problem['id']}]")
    return 1 if failed else 0


if __name__ == "__main__":
    sys.exit(main(sys.argv[1:]))
