#!/usr/bin/env python3
"""Checks that every published mod follows the shared versions, dependencies, license and release numbers.

usage: mod_consistency.py [--workspace DIR] [--rev REV] [--stores] [--json FILE] [MOD...]

Reads each mod's committed files at REV (default origin/HEAD, so fetch first) from its clone in the
workspace. The mods, their known exceptions and the oldest loaders players may use are in
mod-consistency.json. Minecraft and Java come from the baseline in mod-fleet.json. Every other version is
the latest release, looked up on each run. A mod fails when:

- gradle.properties has another version
- it does not support both Fabric and NeoForge
- a production manifest lacks a shared dependency entry or declares another range
- LICENSE is missing or differs from the shared MIT text, or a manifest names another license
- gradle.properties has no project_slug, or a second slug exists
- shipped code uses reflection in a file without an exception
- a default key conflicts with a hotbar slot, perspective, zoom or offhand swap
- an exception matches nothing, or the file that proves its reason no longer has the quoted text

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
from typing import Any, Callable, Mapping, NamedTuple

from mod_fleet import DEFAULT_MANIFEST, JavaLineSplitter, parse_properties

MODRINTH_CONFIG = ".modrinth/project.json"
CONFIG = Path(__file__).with_name("mod-consistency.json")
LICENSE_NAME = "MIT"
LICENSE_FILE = Path(__file__).parent.parent / "LICENSE"
CONVENTIONS = "MinecraftModConventions"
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
    """The gradle.properties names that hold a shared version, and whether every mod needs one."""

    names: tuple[str, ...]
    required: bool


VERSIONS = {
    "minecraft": Version(("minecraft_version", "mod.lib.minecraft"), True),
    "fabric_loader": Version(("loader_version", "mod.lib.fabric.loader"), True),
    "fabric_api": Version(("fabric_api_version", "mod.lib.fabric.api"), True),
    "java": Version(("java_version",), False),
    "conventions": Version(("minecraftmodconventions_version",), True),
    "neoforge": Version(("neoforge_version",), False),
    "brainagelib": Version(("brainagelib_version",), False),
}
LOADERS = ("fabric", "neoforge")
MOD_VERSION_NAMES = ("mod_version", "mod.meta.version", "version")

# Projects that no mod jar contains. A mod's other source sets that ship are its sourceSets in mod-consistency.json.
TEST_PROJECTS = frozenset(("gallery", "testworld", "test-fixtures", "gradle-plugin", "buildSrc"))
SHIPPED_SOURCE_SETS = frozenset(("main", "client", "server", "shared", "fabric", "neoforge"))
SOURCE_FILE = re.compile(r"(?:^|/)src/([^/]+)/(?:java|kotlin)/.*\.(?:java|kt)$")
FABRIC_MANIFEST = re.compile(r"(?:^|/)src/(?:main|fabric)/resources/fabric\.mod\.json$")
NEOFORGE_MANIFEST = re.compile(r"(?:^|/)src/(?:main|neoforge)/resources/META-INF/neoforge\.mods\.toml$")
# A variable or parameter declared as a Class, in Java or Kotlin, or inferred from a value that is one.
CLASS_NAME = re.compile(
    r"\bClass(?:<(?:[^<>]|<[^<>]*>)*>)?\s+(\w+)"
    r"|(\w+)\s*:\s*Class<"
    r"|\b(?:var|val)\s+(\w+)\s*=[^;\n]*(?:getClass\(\)|\.class|\.javaClass|::class\.java)\s*(?:;|$)",
    re.MULTILINE,
)
REFLECTION = re.compile(
    r"Class\.forName"
    r"|\.getDeclared(?:Fields?|Methods?|Constructors?)\("
    r"|(?:\.class|\.java|\.javaClass|getClass\(\))\s*\.get(?:Fields?|Methods?|Constructors?)\("
    r"|\.setAccessible\(|\.isAccessible = true"
    r"|MethodHandles|ReflectionHelper"
    r"|java\.lang\.reflect\.(?:Method|Field|Constructor|InvocationTargetException)\b"
)
RESERVED_KEYS = frozenset("12345QFGCRZV")
# Direct constructors and the KeyMapping open = key(name, code, ...) helpers used by the mods.
DEFAULT_KEY = re.compile(
    r"\bKeyMapping(?:\s+\w+\s*=\s*key)?\s*\("
    r"(?:[^(),;]|\([^()]*\))*,\s*"
    r"(?:[\w.]+\s*,\s*)?"
    r"(?:InputConstants\s*\.\s*KEY_|GLFW\s*\.\s*GLFW_KEY_)(\w+)\s*(?=[,)])"
)
PLACEHOLDER = re.compile(r"\$\{(\w+)\}")
RELEASE_NUMBER = re.compile(r"v?(\d+\.\d+\.\d+)")
# Both stores hold one file per loader or Minecraft version, such as 1.0.0-neoforge.
MODRINTH_NUMBER = re.compile(r"(\d+\.\d+\.\d+)(?:[-+].*)?")
CURSEFORGE_FILE = re.compile(r"-(\d+\.\d+\.\d+)(?:[-+].*)?\.jar$")
MAVEN_VERSION = re.compile(r"<version>([^<]+)</version>")
CHANGELOG_VERSION = re.compile(r"^#+\s*\[?v?(\d+\.\d+\.\d+)\b", re.MULTILINE)


class Problem(NamedTuple):
    id: str
    message: str


class Shared(NamedTuple):
    """What every mod follows. The Fabric API and NeoForge lists are oldest first and cover every Minecraft version."""

    minecraft: str
    java: str
    fabric_loader: str
    fabric_api: tuple[str, ...]
    neoforge: tuple[str, ...]
    conventions: str
    brainagelib: str
    minimum_fabric_loader: str
    minimum_neoforge: str

    def versions(self, minecraft: str) -> dict[str, str | None]:
        """The version of each kind a mod for this Minecraft version uses. None means there is no release for it."""
        return {
            "minecraft": self.minecraft,
            "fabric_loader": self.fabric_loader,
            "fabric_api": newest(self.fabric_api, lambda version: version.endswith((f"+{minecraft}", f"-{minecraft}"))),
            "java": self.java,
            "conventions": self.conventions,
            "neoforge": newest(self.neoforge, lambda version: version.startswith(neoforge_prefix(minecraft)) and "-" not in version),
            "brainagelib": self.brainagelib,
        }


class Releases(NamedTuple):
    """The released versions in each place. None means the mod has no page there that the public can see."""

    tags: frozenset[str]
    github: frozenset[str]
    modrinth: frozenset[str] | None
    curseforge: frozenset[str] | None


def is_manifest(path: str) -> bool:
    in_project = TEST_PROJECTS.isdisjoint(path.split("/src/", 1)[0].split("/"))
    return in_project and bool(FABRIC_MANIFEST.search(path) or NEOFORGE_MANIFEST.search(path))


def is_shipped_source(path: str, source_sets: frozenset[str]) -> bool:
    match = SOURCE_FILE.search(path)
    return (
        match is not None
        and match[1] in SHIPPED_SOURCE_SETS | source_sets
        and TEST_PROJECTS.isdisjoint(path[: match.start()].split("/"))
    )


def read_files(clone: Path, rev: str, source_sets: frozenset[str] = frozenset(), proofs: frozenset[str] = frozenset()) -> dict[str, str]:
    """The committed text files the checks read, by path. Proofs are the files that exceptions quote."""
    result = subprocess.run(["git", "archive", "--format=tar", rev], cwd=clone, capture_output=True)
    if result.returncode:
        raise ValueError(f"cannot read {rev} in {clone}: {result.stderr.decode().strip()}")
    files = {}
    with tarfile.open(fileobj=io.BytesIO(result.stdout)) as archive:
        for member in archive:
            path = member.name
            wanted = (
                path in ("LICENSE", "gradle.properties", "CHANGELOG.md", MODRINTH_CONFIG)
                or path in proofs
                or is_manifest(path)
                or is_shipped_source(path, source_sets)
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


def newest(versions: tuple[str, ...], wanted: Callable[[str], bool]) -> str | None:
    return next((version for version in reversed(versions) if wanted(version)), None)


def neoforge_prefix(minecraft: str) -> str:
    """NeoForge numbers 1.21.11 as 21.11.x and 26.3 as 26.3.0.x."""
    parts = minecraft.split(".")
    length = 3
    if parts[0] == "1":
        parts = parts[1:]
        length = 2
    return ".".join((parts + ["0"] * length)[:length]) + "."


def next_major(version: str) -> str:
    return f"{int(version.split('.')[0]) + 1}.0.0"


def version_problems(values: Mapping[str, str], has_neoforge: bool, shared: Shared) -> list[Problem]:
    problems = []
    minecraft = first_value(values, VERSIONS["minecraft"].names) or shared.minecraft
    for key, expected in shared.versions(minecraft).items():
        version = VERSIONS[key]
        actual = first_value(values, version.names)
        if actual == expected:
            continue
        if actual is not None:
            problems.append(Problem(f"version.{key}", f"gradle.properties has {version.names[0]} {actual}, expected {expected}"))
        elif version.required or (key == "neoforge" and has_neoforge):
            problems.append(Problem(f"version.{key}", f"gradle.properties has no {version.names[0]}, expected {expected}"))
    return problems


def expected_fabric(shared: Shared, uses_library: bool) -> dict[str, str]:
    expected = {
        "fabricloader": f">={shared.minimum_fabric_loader}",
        "minecraft": f"~{shared.minecraft}",
        "java": f">={shared.java}",
        "fabric-api": "*",
    }
    if uses_library:
        expected[LIBRARY_ID] = f">={shared.brainagelib} <{next_major(shared.brainagelib)}"
    return expected


def expected_neoforge(shared: Shared, uses_library: bool) -> dict[str, str]:
    expected = {
        "neoforge": f"[{shared.minimum_neoforge},)",
        # The conventions plugin computes this range from minecraft_version.
        "minecraft": "${minecraft_version_range}",
    }
    if uses_library:
        expected[LIBRARY_ID] = f"[{shared.brainagelib},{next_major(shared.brainagelib)})"
    return expected


def neoforge_depends(manifest: Mapping[str, Any]) -> dict[str, str]:
    """What every mod in this manifest requires, by mod id. An optional dependency is left out, so it counts as missing."""
    dependencies = manifest.get("dependencies", {})
    per_mod = [
        {
            entry["modId"]: entry.get("versionRange", "any version")
            for entry in dependencies.get(mod["modId"], [])
            if entry.get("type", "required") == "required"
        }
        for mod in manifest["mods"]
    ]
    required_by_all = set.intersection(*(set(required) for required in per_mod))
    return {name: " and ".join(sorted({required[name] for required in per_mod})) for name in sorted(required_by_all)}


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


def dependency_problems(manifests: Mapping[str, dict[str, Any]], shared: Shared, uses_library: bool) -> list[Problem]:
    if not manifests:
        return [Problem("manifest", "has no fabric.mod.json or neoforge.mods.toml")]
    supported = {manifest["loader"] for manifest in manifests.values()}
    problems = [Problem(f"loader.{loader}", f"has no {loader} edition") for loader in LOADERS if loader not in supported]
    for path, manifest in manifests.items():
        loader = manifest["loader"]
        expected = (expected_fabric if loader == "fabric" else expected_neoforge)(shared, uses_library)
        for dependency, version_range in expected.items():
            actual = manifest["depends"].get(dependency)
            if actual is None:
                problems.append(Problem(f"missing.{loader}.{dependency}", f"{path} does not require {dependency}: expected {version_range}"))
            elif actual != version_range:
                problems.append(Problem(f"depends.{loader}.{dependency}", f"{path} requires {dependency} {actual}: expected {version_range}"))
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


def slug_problems(files: Mapping[str, str], values: Mapping[str, str]) -> list[Problem]:
    problems = []
    if not values.get("project_slug"):
        problems.append(Problem("release.slug", "gradle.properties has no project_slug"))
    if "curseforge_project_slug" in values:
        problems.append(Problem("release.slug_copy", "gradle.properties has curseforge_project_slug: project_slug is the only slug"))
    if "slug" in json.loads(files.get(MODRINTH_CONFIG, "{}")):
        problems.append(Problem("release.slug_copy", f"{MODRINTH_CONFIG} has a slug: project_slug in gradle.properties is the only slug"))
    return problems


def uses_reflection(code: str) -> bool:
    if REFLECTION.search(code):
        return True
    classes = {name for match in CLASS_NAME.finditer(code) for name in match.groups() if name}
    return any(re.search(rf"\b{name}\s*\.get(?:Fields?|Methods?|Constructors?)\(", code) for name in classes)


def code_lines(sources: Mapping[str, str]) -> dict[str, int]:
    """Lines of shipped code that are not blank: written for one loader, or common to all."""
    lines = {"common": 0, **dict.fromkeys(LOADERS, 0)}
    for path, text in sources.items():
        folders = path.split("/")[:2]
        loader = next((loader for loader in LOADERS if loader in folders), "common")
        lines[loader] += sum(1 for line in text.splitlines() if line.strip())
    return lines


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
        if releases.github:
            problems.append(Problem("release.stores", f"{join(releases.github)} released on GitHub, but the mod is not public on Modrinth or CurseForge"))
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


def exception_source(exception: Mapping[str, str], files: Mapping[str, str]) -> str | None:
    """Where the reason is proven: the date Thomas decided it, or the line with the quoted text. None when it is gone."""
    if "decided" in exception:
        return f"decided {exception['decided']}"
    for index, line in enumerate(files.get(exception["path"], "").splitlines(), start=1):
        if exception["quote"] in line:
            return f"{exception['path']}:{index}"
    return None


def apply_exceptions(
    problems: list[Problem], exceptions: Mapping[str, Mapping[str, str]], files: Mapping[str, str], stores: bool
) -> list[Problem]:
    unproven = [key for key, exception in exceptions.items() if exception_source(exception, files) is None]
    exceptions = {key: exception for key, exception in exceptions.items() if key not in unproven}
    kept = [problem for problem in problems if not any(covers(key, problem.id) for key in exceptions)]
    for key in unproven:
        kept.append(Problem(key, f"the reason for the exception {key} is not proven: the quoted text is not in its file"))
    for key in exceptions:
        if not stores and covers("release", key):
            continue
        if not any(covers(key, problem.id) for problem in problems):
            kept.append(Problem(key, f"the exception {key} matches nothing: remove it from {CONFIG.name}"))
    return kept


def inspect(
    name: str,
    files: Mapping[str, str],
    exceptions: Mapping[str, Mapping[str, str]],
    shared: Shared,
    shared_license: str,
    releases: Releases | None = None,
    source_sets: frozenset[str] = frozenset(),
) -> dict[str, Any]:
    """Everything the checks read about one mod, and its problems."""
    values = parse_properties(files.get("gradle.properties", ""))
    manifests = read_manifests(files, values)
    sources = {path: text for path, text in files.items() if is_shipped_source(path, source_sets)}
    uses_library = name != LIBRARY and (
        any(LIBRARY_ID in manifest["depends"] for manifest in manifests.values())
        or any(LIBRARY_PACKAGE in text for text in sources.values())
    )
    loaders = sorted({manifest["loader"] for manifest in manifests.values()})
    reflection = []
    keybinds = []
    for path, text in sources.items():
        splitter = JavaLineSplitter()
        code = "\n".join(splitter.split(line)[0] for line in text.splitlines())
        if uses_reflection(code):
            reflection.append(path)
        for key in sorted(RESERVED_KEYS.intersection(DEFAULT_KEY.findall(code))):
            keybinds.append(Problem(f"keybind.{path}.{key}", f"{path} binds reserved key {key} by default"))
    mod_version = first_value(values, MOD_VERSION_NAMES)
    problems = [
        *version_problems(values, "neoforge" in loaders, shared),
        *dependency_problems(manifests, shared, uses_library),
        *license_problems(files, manifests, shared_license),
        *slug_problems(files, values),
        *(Problem(f"reflection.{path}", f"{path} uses reflection") for path in reflection),
        *keybinds,
    ]
    if releases is not None:
        problems += release_problems(mod_version, files.get("CHANGELOG.md"), releases)
    return {
        "name": name,
        "modVersion": mod_version,
        "versions": {key: first_value(values, version.names) for key, version in VERSIONS.items()},
        "projectSlug": values.get("project_slug"),
        "loaders": loaders,
        "codeLines": code_lines(sources),
        "manifests": manifests,
        "licenseFirstLine": files.get("LICENSE", "").strip().split("\n", 1)[0] or None,
        "reflection": reflection,
        "releases": None if releases is None else {
            place: None if versions is None else sorted(versions, key=number) for place, versions in releases._asdict().items()
        },
        "exceptions": {
            key: {"reason": exception["reason"], "source": exception_source(exception, files)} for key, exception in exceptions.items()
        },
        "problems": [problem._asdict() for problem in apply_exceptions(problems, exceptions, files, releases is not None)],
    }


def fetch(url: str) -> Any:
    return json.loads(fetch_text(url))


def fetch_text(url: str) -> str:
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    try:
        with urllib.request.urlopen(request, timeout=REQUEST_TIMEOUT_SECONDS) as response:
            return response.read().decode("utf-8")
    except (urllib.error.URLError, TimeoutError) as failure:
        raise ValueError(f"cannot read {url}: {failure}") from failure


def release_numbers(names: list[str]) -> frozenset[str]:
    return frozenset(match[1] for match in map(RELEASE_NUMBER.fullmatch, names) if match)


def github_releases(owner: str, repo: str) -> frozenset[str]:
    return github_list(f"repos/{owner}/{repo}/releases", ".[] | select((.draft or .prerelease) | not) | .tag_name")


def github_list(path: str, jq: str) -> frozenset[str]:
    result = subprocess.run(["gh", "api", "--paginate", f"{path}?per_page=100", "--jq", jq], capture_output=True, text=True)
    if result.returncode:
        raise ValueError(f"cannot read {path}: {result.stderr.strip()}")
    return release_numbers(result.stdout.splitlines())


def read_shared(baseline: Mapping[str, str], minimum: Mapping[str, str], owner: str) -> Shared:
    loader = next((entry["version"] for entry in fetch("https://meta.fabricmc.net/v2/versions/loader") if entry["stable"]), None)
    conventions = github_releases(owner, CONVENTIONS)
    library = github_releases(owner, LIBRARY)
    fabric_api = MAVEN_VERSION.findall(fetch_text("https://maven.fabricmc.net/net/fabricmc/fabric-api/fabric-api/maven-metadata.xml"))
    neoforge = fetch("https://maven.neoforged.net/api/maven/versions/releases/net/neoforged/neoforge")["versions"]
    if not (loader and conventions and library and fabric_api and neoforge):
        raise ValueError("a version source answered without versions")
    return Shared(
        minecraft=baseline["minecraftVersion"],
        java=baseline["javaVersion"],
        fabric_loader=loader,
        fabric_api=tuple(fabric_api),
        neoforge=tuple(neoforge),
        conventions=max(conventions, key=number),
        brainagelib=max(library, key=number),
        minimum_fabric_loader=minimum["fabric"],
        minimum_neoforge=minimum["neoforge"],
    )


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
    config = json.loads(CONFIG.read_text(encoding="utf-8"))
    mods = config["mods"]
    unknown = sorted(set(args.mods) - set(mods))
    if unknown:
        parser.error(f"not in {CONFIG.name}: {', '.join(unknown)}")
    owner = fleet["owner"]
    shared_license = LICENSE_FILE.read_text(encoding="utf-8")
    try:
        shared = read_shared(fleet["baseline"], config["minimum"], owner)
        modrinth = modrinth_releases(owner) if args.stores else {}
        results = []
        for name in args.mods or mods:
            mod = mods[name]
            exceptions = mod.get("exceptions", {})
            proofs = frozenset(exception["path"] for exception in exceptions.values() if "path" in exception)
            source_sets = frozenset(mod.get("sourceSets", ()))
            files = read_files(args.workspace / mod.get("folder", name), args.rev, source_sets, proofs)
            releases = None
            if args.stores:
                project = mod.get("curseforgeProject")
                releases = Releases(
                    github_list(f"repos/{owner}/{name}/tags", ".[].name"),
                    github_releases(owner, name),
                    modrinth.get(f"https://github.com/{owner}/{name}".lower()),
                    None if project is None else curseforge_releases(project),
                )
            results.append(inspect(name, files, exceptions, shared, shared_license, releases, source_sets))
        if args.json:
            report = {"generatedAt": datetime.now(UTC).isoformat(timespec="seconds"), "rev": args.rev, "shared": shared.versions(shared.minecraft), "minimum": config["minimum"], "mods": results}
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
