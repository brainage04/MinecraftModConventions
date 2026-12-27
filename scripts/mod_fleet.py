#!/usr/bin/env python3
"""Audit and record the owned Minecraft mod fleet.

The policy manifest is deliberately explicit about active projects, intentional
exclusions, and recording eligibility. Repository discovery still reports any
new sibling Minecraft checkout so a newly created mod cannot silently escape
the fleet policy.
"""

from __future__ import annotations

import argparse
import base64
import json
import os
import re
import shutil
import subprocess
import sys
from datetime import UTC, datetime
from pathlib import Path
from typing import Any, Iterable

import film_version

SCRIPT_DIR = Path(__file__).resolve().parent
# Shared with the Gradle checkVanillaIdentity task, so the fleet report and the build flag the same lines.
VANILLA_IDENTITY_PATTERNS = (
    SCRIPT_DIR.parent
    / "gradle-plugin/java-quality-conventions/src/main/resources/io/github/brainage04"
    / "minecraftmodconventions/gradle/quality/vanilla-identity-patterns.txt"
)
VANILLA_IDENTITY_CHECK_PLUGINS = (
    "io.github.brainage04.fabric-mod-conventions",
    "io.github.brainage04.multiloader-mod-conventions",
)
VANILLA_IDENTITY_OPT_OUT = re.compile(r"^//\s*vanilla-identity:(.*)$")
# Shared with the checkVanillaTagIdentities task, which reads the same pattern file.
VANILLA_TAG_PATTERNS = (
    SCRIPT_DIR.parent
    / "gradle-plugin/java-quality-conventions/src/main/resources/io/github/brainage04"
    / "minecraftmodconventions/gradle/quality/vanilla-tag-identity-patterns.txt"
)
VANILLA_TAG_OPT_OUT = re.compile(r"^//\s*vanilla-tag:(.*)$")
# Shared with the checkWorldHeight task, which reads the same pattern file.
WORLD_HEIGHT_PATTERNS = (
    SCRIPT_DIR.parent
    / "gradle-plugin/java-quality-conventions/src/main/resources/io/github/brainage04"
    / "minecraftmodconventions/gradle/quality/world-height-patterns.txt"
)
WORLD_HEIGHT_OPT_OUT = re.compile(r"^//\s*world-height:(.*)$")
# Mirrors VanillaTagIndex by hand: the tag directories of data/minecraft/tags, the classification tags that
# say how a block is mined, enchanted, spawned on or built into a structure instead of what it is, and the
# rule that a tag must name the identity it lists. A change in the Java index needs the same change here.
TAG_REGISTRIES = {
    "block": "block",
    "blocks": "block",
    "item": "item",
    "items": "item",
    "worldgen/biome": "biome",
}
TAG_REFERENCE_PREFIX = {"block": "block tag", "item": "item tag", "biome": "biome tag"}
TAG_CLASSIFICATION_PREFIXES = ("mineable/", "enchantable/", "has_structure/", "spawns_")
TAG_CLASSIFICATION_PARTS = ("spawnable", "carver_replaceables", "_tool")
TAG_CLASSIFICATION_NAMES = {
    "replaceable",
    "replaceable_by_trees",
    "replaceable_by_mushrooms",
    "geode_invalid_blocks",
    "fall_damage_resetting",
    "stronghold_biased_to",
    "enchantment_power_transmitter",
    "breaks_decorated_pots",
    "trimmable_armor",
    "snow_layer_cannot_survive_on",
}
TAG_IDENTITY = re.compile(r"^(Blocks|Items|Biomes)\.([A-Z][A-Z0-9_]*)$")
TAG_IDENTITY_REGISTRY = {"Blocks": "block", "Items": "item", "Biomes": "biome"}
# Every registry constant in a match, so a membership list reports each of its arguments.
TAG_IDENTITY_IN_TEXT = re.compile(r"\b(Blocks|Items|Biomes)\.([A-Z][A-Z0-9_]*)")
SKIPPED_SOURCE_DIRECTORIES = {"build", ".gradle", "run", "node_modules"}
DEFAULT_MANIFEST = SCRIPT_DIR / "mod-fleet.json"
RECORDER_CAPABLE_PLUGINS = (
    "io.github.brainage04.client-gametest-recorder",
    "io.github.brainage04.multiloader-mod-conventions",
)
REUSABLE_WORKFLOW_PATTERN = re.compile(
    r"brainage04/MinecraftModConventions/\.github/workflows/[^@\s]+@v([0-9]+(?:\.[0-9]+)*)"
)


def load_json(path: Path) -> dict[str, Any]:
    with path.open(encoding="utf-8") as stream:
        value = json.load(stream)
    if not isinstance(value, dict):
        raise ValueError(f"Expected a JSON object in {path}")
    return value


def properties(path: Path) -> dict[str, str]:
    if not path.is_file():
        return {}
    return parse_properties(path.read_text(encoding="utf-8"))


def parse_properties(content: str) -> dict[str, str]:
    result: dict[str, str] = {}
    for raw_line in content.splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        result[key.strip()] = value.strip()
    return result


def text_files(root: Path, patterns: Iterable[str]) -> list[Path]:
    files: list[Path] = []
    for pattern in patterns:
        files.extend(path for path in root.glob(pattern) if path.is_file())
    return sorted(set(files))


def combined_text(paths: Iterable[Path]) -> str:
    chunks: list[str] = []
    for path in paths:
        try:
            chunks.append(path.read_text(encoding="utf-8"))
        except UnicodeDecodeError:
            continue
    return "\n".join(chunks)


def discover_minecraft_repositories(workspace: Path) -> set[str]:
    discovered: set[str] = set()
    for child in workspace.iterdir():
        if not child.is_dir() or not (child / ".git").exists():
            continue
        values = properties(child / "gradle.properties")
        if "minecraft_version" in values:
            discovered.add(child.name)
    return discovered

def discover_github_minecraft_repositories(
    owner: str,
    policy_names: set[str],
    ignored: set[str],
) -> dict[str, Any]:
    if shutil.which("gh") is None:
        raise ValueError("GitHub inventory requested, but the gh CLI is not installed")

    list_result = subprocess.run(
        [
            "gh",
            "repo",
            "list",
            owner,
            "--limit",
            "1000",
            "--json",
            "name,isPrivate,isFork,isArchived,defaultBranchRef",
        ],
        check=False,
        capture_output=True,
        text=True,
    )
    if list_result.returncode != 0:
        raise ValueError("Unable to read authenticated GitHub inventory: " + list_result.stderr.strip())

    repositories = json.loads(list_result.stdout)
    owned_names = {repository["name"] for repository in repositories}
    minecraft_candidates: set[str] = set()
    for name in sorted(owned_names - policy_names - ignored):
        file_result = subprocess.run(
            ["gh", "api", f"repos/{owner}/{name}/contents/gradle.properties"],
            check=False,
            capture_output=True,
            text=True,
        )
        if file_result.returncode != 0:
            if "HTTP 404" in file_result.stderr:
                continue
            raise ValueError(f"Unable to inspect {owner}/{name}: {file_result.stderr.strip()}")
        payload = json.loads(file_result.stdout)
        encoded = str(payload.get("content", "")).replace("\n", "")
        try:
            content = base64.b64decode(encoded, validate=True).decode("utf-8")
        except (ValueError, UnicodeDecodeError) as exception:
            raise ValueError(f"Unable to decode {owner}/{name}/gradle.properties") from exception
        if "minecraft_version" in parse_properties(content):
            minecraft_candidates.add(name)

    return {
        "repositoryCount": len(repositories),
        "ownedNames": sorted(owned_names),
        "minecraftCandidates": sorted(minecraft_candidates),
        "missingPolicyRepositories": sorted(policy_names - owned_names),
    }


def audit_repository(entry: dict[str, Any], workspace: Path, baseline: dict[str, str]) -> dict[str, Any]:
    name = required_text(entry, "name")
    root = workspace / entry.get("path", name)
    managed = bool(entry.get("managed", True))
    deviations: list[str] = []
    values = properties(root / "gradle.properties")

    if not root.is_dir():
        return {
            "name": name,
            "path": str(root),
            "visibility": entry.get("visibility", "unknown"),
            "platform": entry.get("platform", "unknown"),
            "status": entry.get("status", "unknown"),
            "managed": managed,
            "compliance": "missing",
            "deviations": ["Local checkout is missing"],
            "recording": recording_audit(entry, "", "", ""),
        }

    build_files = text_files(root, ["build.gradle", "build.gradle.kts", "*/build.gradle", "*/build.gradle.kts"])
    workflow_files = text_files(root, [".github/workflows/*.yml", ".github/workflows/*.yaml"])
    settings_files = text_files(root, ["settings.gradle", "settings.gradle.kts"])
    gametest_files = text_files(
        root,
        [
            "src/gametest/**/*.java",
            "src/gametest/**/*.kt",
            "src/gametest/**/*.json",
            "fabric/src/gametest/**/*.java",
            "fabric/src/gametest/**/*.kt",
            "fabric/src/gametest/**/*.json",
        ],
    )
    build_text = combined_text(build_files)
    workflow_text = combined_text(workflow_files)
    settings_text = combined_text(settings_files)
    gametest_text = combined_text(gametest_files)

    actual = {
        "minecraftVersion": values.get("minecraft_version"),
        "loaderVersion": values.get("loader_version", values.get("fabric_version")),
        "fabricApiVersion": values.get("fabric_api_version"),
        "javaVersion": values.get("java_version"),
        "conventionsVersion": values.get("minecraftmodconventions_version"),
    }
    workflow_versions = sorted(set(REUSABLE_WORKFLOW_PATTERN.findall(workflow_text)))

    if managed:
        expected_properties = {
            "minecraftVersion": "minecraftVersion",
            "loaderVersion": "loaderVersion",
            "fabricApiVersion": "fabricApiVersion",
            "javaVersion": "javaVersion",
            "conventionsVersion": "conventionsVersion",
        }
        for actual_key, baseline_key in expected_properties.items():
            expected = baseline[baseline_key]
            found = actual[actual_key]
            if found != expected:
                deviations.append(f"{actual_key} expected {expected}, found {found or '<missing>'}")

        if "io.github.brainage04." not in build_text:
            deviations.append("No MinecraftModConventions plugin is applied")
        if "MinecraftModConventionsGitHubReleases" in settings_text or "ivy {" in settings_text:
            deviations.append("Settings still declare a GitHub-release Ivy repository (plugins are on Maven Central)")
        if "mavenCentral()" not in settings_text:
            deviations.append("Settings omit Maven Central from pluginManagement")
        if "includeBuild(\"../MinecraftModConventions\")" not in settings_text and "includeBuild('../MinecraftModConventions')" not in settings_text:
            deviations.append("Settings omit the local MinecraftModConventions composite build")
        if not workflow_versions:
            deviations.append("No reusable MinecraftModConventions workflow is referenced")
        elif workflow_versions != [baseline["conventionsVersion"]]:
            deviations.append(
                "Reusable workflow versions expected v%s, found %s"
                % (baseline["conventionsVersion"], ", ".join("v" + version for version in workflow_versions))
            )

    compliance = "intentional-exclusion" if not managed else ("compliant" if not deviations else "noncompliant")
    return {
        "name": name,
        "path": str(root),
        "visibility": entry.get("visibility", "unknown"),
        "platform": entry.get("platform", "unknown"),
        "status": entry.get("status", "unknown"),
        "managed": managed,
        "compliance": compliance,
        "versions": actual,
        "workflowVersions": workflow_versions,
        "deviations": deviations,
        "recording": recording_audit(entry, build_text, gametest_text, workflow_text),
    }


def recording_audit(
    entry: dict[str, Any],
    build_text: str,
    gametest_text: str,
    workflow_text: str,
) -> dict[str, Any]:
    policy = entry.get("recording", {})
    enabled = bool(policy.get("enabled", False))
    plugin_applied = any(plugin_id in build_text for plugin_id in RECORDER_CAPABLE_PLUGINS)
    client_entrypoint = "fabric-client-gametest" in gametest_text
    handshake = "ClientGameTestRecorder.startRecording" in gametest_text
    workflow_wired = "reusable-client-gametests.yml" in workflow_text
    ready = enabled and plugin_applied and client_entrypoint and handshake and workflow_wired
    missing: list[str] = []
    if enabled:
        if not plugin_applied:
            missing.append("recorder plugin")
        if not client_entrypoint:
            missing.append("fabric-client-gametest entrypoint")
        if not handshake:
            missing.append("recording handshake")
        if not workflow_wired:
            missing.append("reusable client GameTest workflow")
    return {
        "enabled": enabled,
        "ready": ready,
        "profile": policy.get("profile", "showcase"),
        "trace": bool(policy.get("trace", False)),
        "reason": policy.get("reason"),
        "missing": missing,
    }


def audit_fleet(
    manifest: dict[str, Any],
    workspace: Path,
    overrides: dict[str, str],
    include_github: bool = False,
) -> dict[str, Any]:
    baseline = dict(manifest["baseline"])
    baseline.update({key: value for key, value in overrides.items() if value is not None})
    entries = manifest.get("repositories", [])
    audits = [audit_repository(entry, workspace, baseline) for entry in entries]

    policy_names = {required_text(entry, "name") for entry in entries}
    ignored = set(manifest.get("ignoredRepositories", {}))
    discovered = discover_minecraft_repositories(workspace)
    github_inventory = None
    github_candidates: set[str] = set()
    if include_github:
        github_inventory = discover_github_minecraft_repositories(
            required_text(manifest, "owner"),
            policy_names,
            ignored,
        )
        github_candidates.update(github_inventory["minecraftCandidates"])
    unmanaged = sorted((discovered | github_candidates) - policy_names - ignored)
    missing = sorted(policy_names - discovered)

    return {
        "generatedAt": datetime.now(UTC).isoformat(),
        "workspace": str(workspace),
        "owner": manifest.get("owner"),
        "baseline": baseline,
        "repositoryCount": len(audits),
        "repositories": audits,
        "unmanagedCandidates": unmanaged,
        "missingCheckouts": missing,
        "githubInventory": github_inventory,
    }


def pattern_file(path: Path, required_group: str | None = None) -> list[re.Pattern[str]]:
    """The hit patterns of a pattern file, with Java's `(?<name>` turned into Python's `(?P<name>`."""
    fragments: dict[str, str] = {}
    hits: list[re.Pattern[str]] = []
    for raw_line in path.read_text(encoding="utf-8").splitlines():
        line = raw_line.strip()
        if not line or line.startswith("#"):
            continue
        definition = re.fullmatch(r"([a-z]\w*)\s*=\s*(.+)", line)
        if definition is None:
            raise ValueError(f"Malformed line in {path}: {line}")

        def expand(reference: re.Match[str]) -> str:
            if reference.group(1) not in fragments:
                raise ValueError(f"Undefined {{{reference.group(1)}}} in {path}")
            return "(?:" + fragments[reference.group(1)] + ")"

        regex = re.sub(r"\{([a-z]\w*)}", expand, definition.group(2))
        if definition.group(1) == "hit":
            pattern = re.compile(re.sub(r"\(\?<(\w+)>", r"(?P<\1>", regex))
            if required_group is not None and required_group not in pattern.groupindex:
                raise ValueError(f"Hit pattern of {path} has no (?<{required_group}>...) group: {line}")
            hits.append(pattern)
        else:
            fragments[definition.group(1)] = regex
    return hits


def vanilla_identity_patterns(path: Path = VANILLA_IDENTITY_PATTERNS) -> list[re.Pattern[str]]:
    return pattern_file(path)


def vanilla_tag_patterns(path: Path = VANILLA_TAG_PATTERNS) -> list[re.Pattern[str]]:
    return pattern_file(path, "identity")


def world_height_patterns(path: Path = WORLD_HEIGHT_PATTERNS) -> list[re.Pattern[str]]:
    return pattern_file(path)


class JavaLineSplitter:
    """Splits Java lines into code (comments removed, literal contents blanked) and the `//` comment."""

    def __init__(self) -> None:
        self.in_block_comment = False
        self.in_text_block = False

    def split(self, line: str) -> tuple[str, str]:
        code: list[str] = []
        index = 0
        while index < len(line):
            if self.in_block_comment:
                if line.startswith("*/", index):
                    self.in_block_comment = False
                    code.append(" ")
                    index += 2
                else:
                    index += 1
            elif self.in_text_block:
                if line.startswith('"""', index):
                    self.in_text_block = False
                    code.append('"""')
                    index += 3
                else:
                    index += 2 if line[index] == "\\" else 1
            elif line.startswith('"""', index):
                self.in_text_block = True
                code.append('"""')
                index += 3
            elif line[index] in "\"'":
                quote = line[index]
                index += 1
                while index < len(line) and line[index] != quote:
                    index += 2 if line[index] == "\\" else 1
                code.append(quote * 2)
                index += 1
            elif line.startswith("//", index):
                return "".join(code), line[index:].strip()
            elif line.startswith("/*", index):
                self.in_block_comment = True
                index += 2
            else:
                code.append(line[index])
                index += 1
        return "".join(code), ""


def scan_vanilla_identity(lines: list[str], patterns: list[re.Pattern[str]]) -> list[dict[str, Any]]:
    """Mirrors VanillaIdentityScanner.scan: a reasoned marker clears its own line and the next."""
    return scan_patterns(lines, patterns, VANILLA_IDENTITY_OPT_OUT)


def scan_patterns(
    lines: list[str], patterns: list[re.Pattern[str]], marker: re.Pattern[str]
) -> list[dict[str, Any]]:
    """Mirrors the scanners: a line is a hit when a pattern matches it and no marker with a reason covers it."""
    splitter = JavaLineSplitter()
    findings: list[dict[str, Any]] = []
    previous: bool | None = None
    for number, line in enumerate(lines, start=1):
        code, comment = splitter.split(line)
        current = opt_out_reason(comment, marker)
        if any(pattern.search(code) for pattern in patterns) and current is not True and previous is not True:
            findings.append({
                "line": number,
                "source": line.strip(),
                "missingReason": current is not None or previous is not None,
            })
        previous = current
    return findings


def opt_out_reason(comment: str, marker: re.Pattern[str]) -> bool | None:
    found = marker.match(comment)
    return None if found is None else bool(found.group(1).strip())


def without_namespace(value: str) -> str | None:
    """The id inside the vanilla namespace, or None for another namespace, whose tags only it knows."""
    return value[len("minecraft:"):] if value.startswith("minecraft:") else None


def resolve_tag(
    tag: str, raw_tags: dict[str, list[str]], done: dict[str, set[str]], visiting: set[str]
) -> set[str]:
    if tag in done:
        return done[tag]
    if tag in visiting:
        return set()
    visiting.add(tag)
    ids: set[str] = set()
    for value in raw_tags.get(tag, []):
        if value.startswith("#"):
            nested = without_namespace(value[1:])
            if nested is not None:
                ids |= resolve_tag(nested, raw_tags, done, visiting)
        else:
            identifier = without_namespace(value)
            if identifier is not None:
                ids.add(identifier)
    visiting.discard(tag)
    done[tag] = ids
    return ids


def is_classification_tag(tag: str) -> bool:
    """Mirrors VanillaTagIndex.isClassificationTag: how it is mined, spawned on or built, not what it is."""
    return (
        tag in TAG_CLASSIFICATION_NAMES
        or tag.startswith(TAG_CLASSIFICATION_PREFIXES)
        or any(part in tag for part in TAG_CLASSIFICATION_PARTS)
    )


def singular(word: str) -> str:
    return word[:-1] if word.endswith("s") and len(word) > 3 else word


def names_the_identity(tag: str, identifier: str) -> bool:
    """Mirrors VanillaTagIndex.namesTheIdentity: `beds` ends `red_bed`, `beacon_base_blocks` does not."""
    path = tag.rsplit("/", 1)[-1]
    if path.startswith("is_"):
        path = path[len("is_"):]
    return singular(identifier).endswith(singular(path))


def vanilla_tag_index(data_root: Path) -> dict[tuple[str, str], list[str]]:
    """Mirrors VanillaTagIndex: (registry, id) to the sorted tag paths listing it, from a data/minecraft/tags tree."""
    raw: dict[str, dict[str, list[str]]] = {}
    for directory, registry in TAG_REGISTRIES.items():
        for path in sorted((data_root / directory).rglob("*.json")):
            tag = path.relative_to(data_root / directory).with_suffix("").as_posix()
            values = json.loads(path.read_text(encoding="utf-8")).get("values", [])
            entries: list[str] = []
            for value in values:
                if isinstance(value, str):
                    entries.append(value)
                elif isinstance(value, dict) and isinstance(value.get("id"), str):
                    entries.append(value["id"])
            raw.setdefault(registry, {})[tag] = entries
    members: dict[tuple[str, str], list[str]] = {}
    for registry, tags in raw.items():
        done: dict[str, set[str]] = {}
        for tag in tags:
            resolve_tag(tag, tags, done, set())
        for tag, ids in done.items():
            if is_classification_tag(tag):
                continue
            for identifier in ids:
                if not names_the_identity(tag, identifier):
                    continue
                members.setdefault((registry, identifier), []).append(tag)
    for tags in members.values():
        tags.sort()
    return members


def tag_references(index: dict[tuple[str, str], list[str]], identity: str) -> list[str]:
    """Mirrors VanillaTagIndex.reference: the tags to ask about for `Blocks.RED_BED`, such as block tag #minecraft:beds."""
    match = TAG_IDENTITY.fullmatch(identity)
    if match is None:
        return []
    registry = TAG_IDENTITY_REGISTRY[match.group(1)]
    return [
        TAG_REFERENCE_PREFIX[registry] + " #minecraft:" + tag
        for tag in index.get((registry, match.group(2).lower()), [])
    ]


def scan_vanilla_tags(
    lines: list[str], patterns: list[re.Pattern[str]], index: dict[tuple[str, str], list[str]]
) -> list[dict[str, Any]]:
    """Mirrors VanillaTagIdentityScanner.scan, including which identity each hit compares with."""
    splitter = JavaLineSplitter()
    findings: list[dict[str, Any]] = []
    previous: bool | None = None
    for number, line in enumerate(lines, start=1):
        code, comment = splitter.split(line)
        current = opt_out_reason(comment, VANILLA_TAG_OPT_OUT)
        constants: list[str] = []
        for pattern in patterns:
            for match in pattern.finditer(code):
                for token, name in TAG_IDENTITY_IN_TEXT.findall(match.group(0)):
                    for tag in tag_references(index, f"{token}.{name}"):
                        if tag not in constants:
                            constants.append(tag)
        if constants and current is not True and previous is not True:
            findings.append({
                "line": number,
                "source": line.strip(),
                "missingReason": current is not None or previous is not None,
                "constants": constants,
            })
        previous = current
    return findings


def mod_source_files(root: Path) -> list[Path]:
    """Java files of every `main` and `client` source set below root (GameTests excluded)."""
    files: list[Path] = []
    for source_set in ("main", "client"):
        for path in root.glob(f"**/src/{source_set}/java/**/*.java"):
            relative = path.relative_to(root).parts
            if not SKIPPED_SOURCE_DIRECTORIES.intersection(relative):
                files.append(path)
    return sorted(set(files))


def scan_fleet(workspace: Path, finder: Any) -> list[dict[str, Any]]:
    """Scans every checkout under workspace with finder(lines) and records which apply a conventions plugin."""
    repositories: list[dict[str, Any]] = []
    for child in sorted(workspace.iterdir()):
        if not child.is_dir() or not (child / ".git").exists():
            continue
        build_text = combined_text(text_files(child, ("build.gradle", "build.gradle.kts")))
        hits: list[dict[str, Any]] = []
        for path in mod_source_files(child):
            try:
                lines = path.read_text(encoding="utf-8").splitlines()
            except UnicodeDecodeError:
                continue
            for finding in finder(lines):
                hits.append({"path": str(path.relative_to(child)), **finding})
        repositories.append({
            "name": child.name,
            "checked": any(plugin in build_text for plugin in VANILLA_IDENTITY_CHECK_PLUGINS),
            "hits": hits,
        })
    return repositories


def vanilla_identity_fleet(workspace: Path) -> list[dict[str, Any]]:
    patterns = vanilla_identity_patterns()
    return scan_fleet(workspace, lambda lines: scan_vanilla_identity(lines, patterns))


def vanilla_tags_fleet(workspace: Path, tag_data: Path) -> list[dict[str, Any]]:
    patterns = vanilla_tag_patterns()
    index = vanilla_tag_index(tag_data)
    return scan_fleet(workspace, lambda lines: scan_vanilla_tags(lines, patterns, index))


def world_height_fleet(workspace: Path) -> list[dict[str, Any]]:
    patterns = world_height_patterns()
    return scan_fleet(workspace, lambda lines: scan_patterns(lines, patterns, WORLD_HEIGHT_OPT_OUT))


def vanilla_identity_markdown(workspace: Path, repositories: list[dict[str, Any]]) -> str:
    hit_count = sum(len(repo["hits"]) for repo in repositories)
    with_hits = [repo for repo in repositories if repo["hits"]]
    lines = [
        "# Hardcoded vanilla dimension identities",
        "",
        f"{hit_count} lines in {len(with_hits)} of {len(repositories)} checkouts under `{workspace}`, "
        "from the `main` and `client` source sets (GameTests excluded), with the patterns of the "
        "`checkVanillaIdentity` build check. *Checked* means the build applies a conventions plugin "
        "that runs the check, once it uses a release that has it.",
        "",
        "| Repository | Checked | Location | Line |",
        "|---|---|---|---|",
    ]
    for repo in with_hits:
        for hit in repo["hits"]:
            note = " *(opt-out without a reason)*" if hit["missingReason"] else ""
            lines.append(
                f"| {repo['name']} | {'yes' if repo['checked'] else 'no'} | `{hit['path']}:{hit['line']}` "
                f"| `{escape_table(hit['source'])}`{note} |"
            )
    clean = [repo["name"] for repo in repositories if not repo["hits"]]
    lines.extend(["", "No hits: " + (", ".join(clean) if clean else "none") + "."])
    return "\n".join(lines) + "\n"


def vanilla_tags_markdown(workspace: Path, repositories: list[dict[str, Any]], tag_data: Path) -> str:
    hit_count = sum(len(repo["hits"]) for repo in repositories)
    with_hits = [repo for repo in repositories if repo["hits"]]
    lines = [
        "# Vanilla tag identities",
        "",
        f"{hit_count} lines in {len(with_hits)} of {len(repositories)} checkouts under `{workspace}`, "
        "from the `main` and `client` source sets (GameTests excluded), with the patterns of the "
        f"`checkVanillaTagIdentities` build check and the vanilla tags of `{tag_data}`. *Checked* means the "
        "build applies a conventions plugin that runs the check, once it uses a release that has it.",
        "",
        "| Repository | Checked | Location | Tag | Line |",
        "|---|---|---|---|---|",
    ]
    for repo in with_hits:
        for hit in repo["hits"]:
            note = " *(opt-out without a reason)*" if hit["missingReason"] else ""
            lines.append(
                f"| {repo['name']} | {'yes' if repo['checked'] else 'no'} | `{hit['path']}:{hit['line']}` "
                f"| {escape_table(', '.join(hit['constants']))} | `{escape_table(hit['source'])}`{note} |"
            )
    clean = [repo["name"] for repo in repositories if not repo["hits"]]
    lines.extend(["", "No hits: " + (", ".join(clean) if clean else "none") + "."])
    return "\n".join(lines) + "\n"


def world_height_markdown(workspace: Path, repositories: list[dict[str, Any]]) -> str:
    hit_count = sum(len(repo["hits"]) for repo in repositories)
    with_hits = [repo for repo in repositories if repo["hits"]]
    lines = [
        "# Hardcoded world heights",
        "",
        f"{hit_count} lines in {len(with_hits)} of {len(repositories)} checkouts under `{workspace}`, "
        "from the `main` and `client` source sets (GameTests excluded), with the patterns of the "
        "`checkWorldHeight` build check. *Checked* means the build applies a conventions plugin that runs "
        "the check, once it uses a release that has it.",
        "",
        "| Repository | Checked | Location | Line |",
        "|---|---|---|---|",
    ]
    for repo in with_hits:
        for hit in repo["hits"]:
            note = " *(opt-out without a reason)*" if hit["missingReason"] else ""
            lines.append(
                f"| {repo['name']} | {'yes' if repo['checked'] else 'no'} | `{hit['path']}:{hit['line']}` "
                f"| `{escape_table(hit['source'])}`{note} |"
            )
    clean = [repo["name"] for repo in repositories if not repo["hits"]]
    lines.extend(["", "No hits: " + (", ".join(clean) if clean else "none") + "."])
    return "\n".join(lines) + "\n"


def markdown_report(audit: dict[str, Any], recording_results: list[dict[str, Any]] | None = None) -> str:
    lines = [
        "# Minecraft mod fleet report",
        "",
        f"Generated: {audit['generatedAt']}",
        "",
        "| Repository | Visibility | Platform | Status | Compliance | Recording | Deviations |",
        "| --- | --- | --- | --- | --- | --- | --- |",
    ]
    for repo in audit["repositories"]:
        recording = repo["recording"]
        if recording["enabled"]:
            recording_label = "ready" if recording["ready"] else "missing " + ", ".join(recording["missing"])
        else:
            recording_label = "excluded: " + str(recording.get("reason") or "policy")
        deviations = "; ".join(repo["deviations"]) or "none"
        lines.append(
            "| {name} | {visibility} | {platform} | {status} | {compliance} | {recording} | {deviations} |".format(
                name=escape_table(repo["name"]),
                visibility=escape_table(repo["visibility"]),
                platform=escape_table(repo["platform"]),
                status=escape_table(repo["status"]),
                compliance=escape_table(repo["compliance"]),
                recording=escape_table(recording_label),
                deviations=escape_table(deviations),
            )
        )

    github_inventory = audit.get("githubInventory")
    if github_inventory:
        lines.extend(
            [
                "",
                f"Authenticated GitHub inventory: {github_inventory['repositoryCount']} repositories; "
                f"{len(github_inventory['minecraftCandidates'])} unclassified Minecraft candidates.",
            ]
        )
        if github_inventory["missingPolicyRepositories"]:
            lines.extend(["", "## Policy repositories missing from GitHub", ""])
            lines.extend(f"- {name}" for name in github_inventory["missingPolicyRepositories"])

    if audit["unmanagedCandidates"]:
        lines.extend(["", "## Unmanaged Minecraft repository candidates", ""])
        lines.extend(f"- {name}" for name in audit["unmanagedCandidates"])
    if audit["missingCheckouts"]:
        lines.extend(["", "## Missing local checkouts", ""])
        lines.extend(f"- {name}" for name in audit["missingCheckouts"])

    if recording_results is not None:
        lines.extend(["", "## Recording execution", "", "| Repository | Result | Video | Log |", "| --- | --- | --- | --- |"])
        for result in recording_results:
            lines.append(
                "| {name} | {status} | {video} | {log} |".format(
                    name=escape_table(result["name"]),
                    status=escape_table(result["status"]),
                    video=escape_table(result.get("video") or ""),
                    log=escape_table(result.get("log") or ""),
                )
            )
    lines.append("")
    return "\n".join(lines)


def run_recordings(
    manifest: dict[str, Any],
    audit: dict[str, Any],
    workspace: Path,
    output: Path,
    includes: set[str],
    dry_run: bool,
    fail_fast: bool,
    resume: bool,
) -> list[dict[str, Any]]:
    output.mkdir(parents=True, exist_ok=True)
    (output / "logs").mkdir(exist_ok=True)
    (output / "metadata").mkdir(exist_ok=True)
    (output / "recordings").mkdir(exist_ok=True)
    (output / ".work").mkdir(exist_ok=True)

    previous_results: dict[str, dict[str, Any]] = {}
    previous_report = output / "fleet-report.json"
    if resume and previous_report.is_file():
        previous_payload = load_json(previous_report)
        for previous in previous_payload.get("recordingResults", []):
            video = Path(str(previous.get("video", "")))
            metadata = Path(str(previous.get("metadata", "")))
            if previous.get("status") == "passed" and video.is_file() and metadata.is_file():
                previous_results[str(previous.get("name"))] = previous

    entries = {required_text(entry, "name"): entry for entry in manifest["repositories"]}
    audits = {repo["name"]: repo for repo in audit["repositories"]}
    results: list[dict[str, Any]] = []
    # Asked once, so that a release during the first films does not stop the later ones.
    newest: str | None = None

    for name, entry in entries.items():
        policy = entry.get("recording", {})
        if not policy.get("enabled", False):
            continue
        if name in previous_results:
            results.append(previous_results[name])
            print(f"[{name}] reusing completed recording {previous_results[name]['video']}")
            continue
        if includes and name not in includes:
            continue
        repo_audit = audits[name]
        if not repo_audit["recording"]["ready"]:
            result = {
                "name": name,
                "status": "not-ready",
                "error": "Missing " + ", ".join(repo_audit["recording"]["missing"]),
            }
            results.append(result)
            print(f"[{name}] {result['error']}", file=sys.stderr)
            if fail_fast:
                break
            continue

        work_dir = output / ".work" / slug(name)
        if work_dir.exists():
            shutil.rmtree(work_dir)
        work_dir.mkdir(parents=True)
        log_path = output / "logs" / f"{slug(name)}.log"
        root = workspace / entry.get("path", name)
        env = os.environ.copy()
        env.update(
            {
                "GTR_RECORDING_DIR": str(work_dir.resolve()),
                "GTR_RECORDING_RUN_DIR": str((work_dir / "run").resolve()),
                "GTR_RECORDING_NAME": slug(name),
                "GTR_RECORDING_PROFILE": str(policy.get("profile", "showcase")),
                "GTR_RECORDING_TRACE": "true" if policy.get("trace", False) else "false",
                "CLIENT_GAMETEST_PROFILE": str(policy.get("profile", "showcase")),
            }
        )

        try:
            for preparation in policy.get("prepare", []):
                command = [str(part) for part in preparation["command"]]
                cwd = workspace / preparation.get("cwd", entry.get("path", name))
                if dry_run:
                    print(f"[{name}] prepare: {command} (cwd={cwd})")
                else:
                    run_streaming(command, cwd, env, log_path)

            command = ["./gradlew", "--no-daemon", str(policy.get("task", ":fabric:recordClientGameTest"))]
            if dry_run:
                print(f"[{name}] record: {command} (cwd={root})")
                results.append({"name": name, "status": "dry-run", "log": str(log_path)})
                continue

            newest = newest or film_version.newest_release()
            film_version.require_version(root, newest)
            run_streaming(command, root, env, log_path)
            videos = sorted(work_dir.glob("*.mp4"))
            metadata_files = sorted(work_dir.glob("*.json"))
            if len(videos) != 1:
                raise RuntimeError(f"Expected exactly one recorded video, found {len(videos)} in {work_dir}")
            if len(metadata_files) != 1:
                raise RuntimeError(f"Expected exactly one metadata file, found {len(metadata_files)} in {work_dir}")

            destination_video = output / "recordings" / videos[0].name
            destination_metadata = output / "metadata" / metadata_files[0].name
            shutil.copy2(videos[0], destination_video)
            copy_metadata(metadata_files[0], destination_metadata, destination_video, output)
            shutil.rmtree(work_dir)
            result = {
                "name": name,
                "status": "passed",
                "video": str(destination_video),
                "metadata": str(destination_metadata),
                "log": str(log_path),
            }
            results.append(result)
            print(f"[{name}] recording saved to {destination_video}")
        except Exception as exception:  # keep the remaining fleet runnable after one scenario fails
            result = {
                "name": name,
                "status": "failed",
                "error": str(exception),
                "workDirectory": str(work_dir),
                "log": str(log_path),
            }
            results.append(result)
            print(f"[{name}] {exception}", file=sys.stderr)
            if fail_fast:
                break
    return results


def copy_metadata(source: Path, destination: Path, video: Path, output: Path) -> None:
    data = load_json(source)
    data["video"] = str(video.resolve())
    data["recordingDirectory"] = str(output.resolve())
    data["keptRunDirectory"] = None
    data["fleetCollectedAt"] = datetime.now(UTC).isoformat()
    destination.write_text(json.dumps(data, indent=2) + "\n", encoding="utf-8")


def run_streaming(command: list[str], cwd: Path, env: dict[str, str], log_path: Path) -> None:
    print(f"[{cwd.name}] running: {' '.join(command)}")
    with log_path.open("a", encoding="utf-8") as log:
        log.write(f"$ {' '.join(command)}\n")
        process = subprocess.Popen(
            command,
            cwd=cwd,
            env=env,
            stdout=subprocess.PIPE,
            stderr=subprocess.STDOUT,
            text=True,
            bufsize=1,
        )
        assert process.stdout is not None
        for line in process.stdout:
            print(line, end="")
            log.write(line)
        status = process.wait()
    if status != 0:
        raise RuntimeError(f"Command failed with status {status}: {' '.join(command)}")


def write_report(output: Path, audit: dict[str, Any], recording_results: list[dict[str, Any]] | None = None) -> None:
    output.mkdir(parents=True, exist_ok=True)
    payload = dict(audit)
    if recording_results is not None:
        payload["recordingResults"] = recording_results
    (output / "fleet-report.json").write_text(json.dumps(payload, indent=2) + "\n", encoding="utf-8")
    (output / "fleet-report.md").write_text(markdown_report(audit, recording_results), encoding="utf-8")


def required_text(mapping: dict[str, Any], key: str) -> str:
    value = mapping.get(key)
    if not isinstance(value, str) or not value.strip():
        raise ValueError(f"Expected non-empty text field {key}")
    return value.strip()


def escape_table(value: Any) -> str:
    return str(value).replace("|", "\\|").replace("\n", " ")


def slug(value: str) -> str:
    return re.sub(r"[^A-Za-z0-9._-]+", "-", value).strip("-").lower()


def default_output() -> Path:
    timestamp = datetime.now(UTC).strftime("%Y%m%d-%H%M%S")
    return Path.home() / "Downloads" / f"minecraft-mod-gametest-recordings-{timestamp}"


def baseline_overrides(args: argparse.Namespace) -> dict[str, str]:
    return {
        "minecraftVersion": args.minecraft_version,
        "loaderVersion": args.loader_version,
        "fabricApiVersion": args.fabric_api_version,
        "javaVersion": args.java_version,
        "conventionsVersion": args.conventions_version,
    }


def add_shared_arguments(parser: argparse.ArgumentParser) -> None:
    parser.add_argument("--manifest", type=Path, default=DEFAULT_MANIFEST)
    parser.add_argument(
        "--private-manifest",
        type=Path,
        help="JSON file outside this public repository whose repositories are added to the manifest's",
    )
    parser.add_argument("--workspace", type=Path, default=SCRIPT_DIR.parents[1])
    parser.add_argument("--minecraft-version")
    parser.add_argument("--loader-version")
    parser.add_argument("--fabric-api-version")
    parser.add_argument("--java-version")
    parser.add_argument("--conventions-version")
    parser.add_argument(
        "--github",
        action="store_true",
        help="Reconcile the manifest with every authenticated public/private repository using gh",
    )


def parse_args(argv: list[str]) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__)
    subparsers = parser.add_subparsers(dest="command", required=True)

    audit_parser = subparsers.add_parser("audit", help="Audit every manifest repository")
    add_shared_arguments(audit_parser)
    audit_parser.add_argument("--output", type=Path)
    audit_parser.add_argument("--strict", action="store_true", help="Fail for managed deviations or unmanaged candidates")

    list_parser = subparsers.add_parser("list", help="List recording policy")
    add_shared_arguments(list_parser)

    identity_parser = subparsers.add_parser(
        "vanilla-identity",
        help="List hardcoded vanilla dimension identities in every checkout's main and client sources",
    )
    identity_parser.add_argument("--workspace", type=Path, default=SCRIPT_DIR.parents[1])
    identity_parser.add_argument("--output", type=Path, help="Also write the Markdown report here")

    tags_parser = subparsers.add_parser(
        "vanilla-tags",
        help="List comparisons with one vanilla block, item or biome that a vanilla tag lists",
    )
    tags_parser.add_argument("--workspace", type=Path, default=SCRIPT_DIR.parents[1])
    tags_parser.add_argument(
        "--tag-data",
        type=Path,
        required=True,
        help="A data/minecraft/tags directory of a decompiled Minecraft tree",
    )
    tags_parser.add_argument("--output", type=Path, help="Also write the Markdown report here")

    height_parser = subparsers.add_parser(
        "world-height",
        help="List hardcoded overworld build limits in every checkout's main and client sources",
    )
    height_parser.add_argument("--workspace", type=Path, default=SCRIPT_DIR.parents[1])
    height_parser.add_argument("--output", type=Path, help="Also write the Markdown report here")

    record_parser = subparsers.add_parser("record", help="Audit and record every eligible repository")
    add_shared_arguments(record_parser)
    record_parser.add_argument("--output", type=Path, default=None)
    record_parser.add_argument("--include", action="append", default=[], metavar="REPOSITORY")
    record_parser.add_argument("--dry-run", action="store_true")
    record_parser.add_argument("--fail-fast", action="store_true")
    record_parser.add_argument(
        "--resume",
        action="store_true",
        help="Reuse valid passed artifacts in an existing --output report and rerun the remainder",
    )
    return parser.parse_args(argv)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv or sys.argv[1:])
    workspace = args.workspace.expanduser().resolve()
    if args.command == "vanilla-identity":
        report = vanilla_identity_markdown(workspace, vanilla_identity_fleet(workspace))
        print(report, end="")
        if args.output:
            args.output.expanduser().resolve().write_text(report, encoding="utf-8")
        return 0

    if args.command == "vanilla-tags":
        tag_data = args.tag_data.expanduser().resolve()
        if not tag_data.is_dir():
            print(f"--tag-data {tag_data} is not a directory", file=sys.stderr)
            return 2
        report = vanilla_tags_markdown(workspace, vanilla_tags_fleet(workspace, tag_data), tag_data)
        print(report, end="")
        if args.output:
            args.output.expanduser().resolve().write_text(report, encoding="utf-8")
        return 0

    if args.command == "world-height":
        report = world_height_markdown(workspace, world_height_fleet(workspace))
        print(report, end="")
        if args.output:
            args.output.expanduser().resolve().write_text(report, encoding="utf-8")
        return 0

    manifest = load_json(args.manifest.resolve())
    if args.private_manifest:
        manifest["repositories"] += load_json(args.private_manifest.expanduser().resolve())["repositories"]
    audit = audit_fleet(manifest, workspace, baseline_overrides(args), args.github)

    if args.command == "list":
        for repo in audit["repositories"]:
            recording = repo["recording"]
            detail = "record" if recording["enabled"] else "skip: " + str(recording.get("reason") or "policy")
            print(f"{repo['name']}: {detail}")
        return 0

    if args.command == "audit":
        print(markdown_report(audit))
        if args.output:
            write_report(args.output.expanduser().resolve(), audit)
        failures = any(
            repo["managed"] and repo["compliance"] in {"noncompliant", "missing"}
            for repo in audit["repositories"]
        )
        failures = failures or bool(audit["unmanagedCandidates"])
        github_inventory = audit.get("githubInventory")
        if github_inventory:
            failures = failures or bool(github_inventory["missingPolicyRepositories"])
        return 1 if args.strict and failures else 0

    output = (args.output or default_output()).expanduser().resolve()
    includes = set(args.include)
    known = {repo["name"] for repo in audit["repositories"]}
    unknown = sorted(includes - known)
    if unknown:
        raise ValueError("Unknown --include repositories: " + ", ".join(unknown))
    results = run_recordings(
        manifest,
        audit,
        workspace,
        output,
        includes,
        args.dry_run,
        args.fail_fast,
        args.resume,
    )
    write_report(output, audit, results)
    print(f"Fleet report: {output / 'fleet-report.md'}")
    return 1 if any(result["status"] in {"failed", "not-ready"} for result in results) else 0


if __name__ == "__main__":
    try:
        raise SystemExit(main())
    except (OSError, ValueError) as exception:
        print(f"error: {exception}", file=sys.stderr)
        raise SystemExit(2)
