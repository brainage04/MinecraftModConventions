#!/usr/bin/env python3
"""Create or update a CurseForge project page from a mod repository's metadata.

usage: scripts/curseforge_sync.py REPO [--dry-run] [--only FIELDS] [--delete-old-pictures]
       scripts/curseforge_sync.py REPO --create
       scripts/curseforge_sync.py --export-json

The slug and summary come from project_slug and mod_description in gradle.properties. The rest
comes from what the Modrinth sync reads: .modrinth/project.json, fabric.mod.json, README.md and
docs/icon/icon.png. CurseForge-only fields live in .curseforge/project.json.

It calls the author site's internal API with the session of the signed-in Chrome profile (see
curseforge_session.py). It deletes only gallery pictures, and only with
--delete-old-pictures. It never uploads a mod file or submits a project for review.
"""

from __future__ import annotations

import argparse
import json
import re
import shutil
import struct
import subprocess
import sys
import time
import urllib.parse
import urllib.request
from dataclasses import dataclass, field
from datetime import datetime, timezone
from pathlib import Path
from typing import Any, Iterable

from curseforge_session import AUTHOR_ORIGIN, USER_AGENT, ChromeSession, SyncError, signed_out

GAME_ID = 432
CLASS_ID = 6
# The classes the account has pages in, with their part of a page's address.
CLASS_PATHS = {CLASS_ID: "mc-mods", 5: "bukkit-plugins"}
MARKDOWN_DESCRIPTION_TYPE = 5
HTML_DESCRIPTION_TYPE = 1
AVATAR_MAX_BYTES = 102400
# GET /_api/image-attachments/validation-settings on 2026-12-22.
GALLERY_MAX_BYTES = 2_097_152
GALLERY_MAX_FILES = 20
IMAGE_CONTENT_TYPES = {
    ".png": "image/png",
    ".jpg": "image/jpeg",
    ".jpeg": "image/jpeg",
    ".webp": "image/webp",
}
RAW_EXTENSIONS = {
    "png", "jpg", "jpeg", "gif", "webp", "svg", "avif", "apng", "bmp", "ico", "mp4", "webm", "mov",
}
SOCIAL_LINK_TYPES = {"discord": 2, "website": 3, "github": 13}
GITHUB_SOURCE_HOST = 3
NO_SOURCE_HOST = 1
DEFAULT_DISCORD_URL = "https://discord.gg/N4zfhBx8Fm"
PROJECT_LIST_LIMIT = 50
ERROR_MAX_CHARS = 1500
PROJECT_STATUS = {
    1: "new", 2: "changes-required", 3: "under-soft-review", 4: "approved", 5: "rejected",
    6: "changes-made", 7: "inactive", 8: "abandoned", 9: "deleted", 10: "under-review",
}
# CurseForge's servers keep separate copies of a page: on 2026-12-22 reads alternated between the old and
# new slug for at least 14 minutes after a save.
DETAIL_READS = 6
REREAD_DEADLINE_SECONDS = 300
REREAD_INTERVAL_SECONDS = 30
# CurseForge's origin answers some reads with a 502 whose body says to wait 60 seconds.
ORIGIN_ERRORS = {502, 503, 504}
ORIGIN_ERROR_WAIT_SECONDS = 60
READ_ATTEMPTS = 3
# Details the save body must repeat unchanged.
PRESERVED_DETAILS = (
    "allowComments", "enableProjectPages", "donationTypeId", "donationIdentifier", "unlisted", "isFreemium",
    "is2FARequired",
)
SAMPLE_SIZE = 32
# CurseForge re-encodes images. On 2026-12-22 the mean channel difference between a local image and its live copy was at
# most 0.66 over seven icons and five screenshots. The two most alike of twenty different screenshots differed by 1.29.
SAMPLE_THRESHOLD = 1.0

# What --only accepts. The other rows in the diff are reported and never written to an existing project.
WRITABLE_FIELDS = (
    "name", "slug", "summary", "description", "icon", "primary_category_id", "sub_category_ids",
    "links", "wiki_url", "source", "gallery",
)
IMAGE_FIELDS = {"icon", "gallery"}
CONFIG_KEYS = {
    "project_id", "primary_category_id", "sub_category_ids", "license_id", "license_body",
    "allow_distribution", "links", "wiki_url", "gallery", "icon",
}

MODRINTH_TO_CURSEFORGE_CATEGORY = {
    "adventure": 422,
    "cursed": 425,
    "decoration": 424,
    "economy": 435,
    "equipment": 434,
    "food": 436,
    "game-mechanics": 422,
    "library": 421,
    "magic": 419,
    "management": 435,
    "minigame": 422,
    "mobs": 411,
    "optimization": 6814,
    "social": 425,
    "storage": 420,
    "technology": 412,
    "transportation": 414,
    "utility": 5191,
    "worldgen": 406,
}

LICENSE_IDS = {
    "All-Rights-Reserved": 1,
    "Unlicense": 2,
    "BSD-2-Clause": 5,
    "BSD-3-Clause": 5,
    "BSD": 5,
    "GPL-2.0-only": 6,
    "GPL-2.0-or-later": 6,
    "GPL-3.0-only": 7,
    "GPL-3.0-or-later": 7,
    "LGPL-2.1-only": 8,
    "LGPL-3.0-only": 9,
    "AGPL-3.0-only": 10,
    "Zlib": 12,
    "Apache-2.0": 14,
    "ISC": 18,
    "MIT": 4,
    "MPL-2.0": 22000,
    "WTFPL": 4184,
}

REPO_PATTERN = re.compile(r"[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+")
URL_SCHEME = re.compile(r"^(?:[A-Za-z][A-Za-z0-9+.-]*:|//)")
PLACEHOLDER = re.compile(r"\$\{([A-Za-z0-9_.-]+)\}")
MARKDOWN_LINK = re.compile(r"(!?\[[^\]]*\]\()\s*(<[^>]+>|[^\s)]+)([^)]*\))")
REFERENCE_LINK = re.compile(r"^(\s*\[[^\]]+\]:\s*)(<[^>]+>|[^\s]+)(.*)$")

PNG_SIGNATURE = b"\x89PNG\r\n\x1a\n"


class EndpointShapeError(SyncError):
    """The author site returned a different JSON shape than expected."""


def read_json_object(path: Path, label: str) -> dict[str, Any]:
    try:
        value = json.loads(path.read_text(encoding="utf-8"))
    except FileNotFoundError as exc:
        raise SyncError(f"Missing {label}: {path}") from exc
    except json.JSONDecodeError as exc:
        raise SyncError(f"Invalid JSON in {label} {path}: {exc}") from exc
    if not isinstance(value, dict):
        raise SyncError(f"Expected a JSON object in {label} {path}")
    return value


def parse_properties(path: Path) -> dict[str, str]:
    if not path.is_file():
        return {}
    result: dict[str, str] = {}
    for raw in path.read_text(encoding="utf-8").splitlines():
        line = raw.strip()
        if not line or line.startswith("#") or "=" not in line:
            continue
        key, value = line.split("=", 1)
        result[key.strip()] = value.strip()
    return result


def expand_placeholders(value: Any, properties: dict[str, str]) -> Any:
    if isinstance(value, str):
        return PLACEHOLDER.sub(lambda match: properties.get(match.group(1), match.group(0)), value)
    if isinstance(value, list):
        return [expand_placeholders(item, properties) for item in value]
    if isinstance(value, dict):
        return {key: expand_placeholders(item, properties) for key, item in value.items()}
    return value


def find_fabric_mod_json(repo: Path) -> Path:
    for relative in (
        "fabric/src/main/resources/fabric.mod.json",
        "src/main/resources/fabric.mod.json",
        "fabric.mod.json",
    ):
        candidate = repo / relative
        if candidate.is_file():
            return candidate
    raise SyncError(
        "Missing fabric.mod.json; expected fabric/src/main/resources/fabric.mod.json, "
        f"src/main/resources/fabric.mod.json or fabric.mod.json in {repo}"
    )


def github_repository(repo: Path, mod: dict[str, Any]) -> str:
    contact = mod.get("contact") if isinstance(mod.get("contact"), dict) else {}
    for key in ("sources", "homepage"):
        value = contact.get(key)
        if isinstance(value, str):
            match = re.search(r"https?://github\.com/([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)", value)
            if match:
                return match.group(1).removesuffix(".git")
    try:
        remote = subprocess.run(
            ["git", "-C", str(repo), "remote", "get-url", "origin"],
            check=False,
            capture_output=True,
            text=True,
            timeout=10,
        )
    except (OSError, subprocess.TimeoutExpired):
        remote = None
    if remote and remote.returncode == 0:
        match = re.search(r"github\.com[:/]([A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+)", remote.stdout.strip())
        if match:
            return match.group(1).removesuffix(".git")
    return repo.name


def percent_decode(text: str) -> str:
    return urllib.parse.unquote(text)


def absolutize_readme(body: str, repo_slug: str, repo_root: Path, readme_dir: Path) -> str:
    if not REPO_PATTERN.fullmatch(repo_slug):
        raise SyncError(f"GitHub repository must be owner/name, got: {repo_slug}")
    root = repo_root.resolve()
    base_dir = readme_dir.resolve()

    def absolute(url: str) -> str:
        if not url or url.startswith("#") or URL_SCHEME.search(url):
            return url
        suffix_start = min((index for index in (url.find("#"), url.find("?")) if index >= 0), default=-1)
        path = url if suffix_start < 0 else url[:suffix_start]
        suffix = "" if suffix_start < 0 else url[suffix_start:]
        from_dir = root if path.startswith("/") else base_dir
        relative_path = path.lstrip("/") if path.startswith("/") else path
        target = (from_dir / relative_path).resolve()
        if not target.is_relative_to(root):
            raise SyncError(f"README link leaves the repository: {url}")
        on_disk = (from_dir / percent_decode(relative_path)).resolve()
        if not on_disk.is_relative_to(root):
            raise SyncError(f"README link leaves the repository: {url}")
        if not on_disk.exists():
            raise SyncError(f"README link points to a path that does not exist: {url}")
        relative = target.relative_to(root).as_posix()
        repo_url = f"https://github.com/{repo_slug}"
        if not relative:
            return repo_url + suffix
        if on_disk.is_dir():
            return f"{repo_url}/tree/HEAD/{relative}{suffix}"
        extension = relative.rsplit(".", 1)[1].lower() if "." in relative else ""
        if extension in RAW_EXTENSIONS:
            return f"https://raw.githubusercontent.com/{repo_slug}/HEAD/{relative}{suffix}"
        return f"{repo_url}/blob/HEAD/{relative}{suffix}"

    def rewrite_line(line: str) -> str:
        def replace_link(match: re.Match[str]) -> str:
            prefix, raw_url, tail = match.groups()
            angle = raw_url.startswith("<") and raw_url.endswith(">")
            url = raw_url[1:-1] if angle else raw_url
            if not url or url.startswith("#") or URL_SCHEME.search(url):
                return match.group(0)
            rewritten = absolute(url)
            return f"{prefix}{'<' + rewritten + '>' if angle else rewritten}{tail}"

        line = MARKDOWN_LINK.sub(replace_link, line)
        reference = REFERENCE_LINK.match(line)
        if reference:
            prefix, raw_url, tail = reference.groups()
            angle = raw_url.startswith("<") and raw_url.endswith(">")
            url = raw_url[1:-1] if angle else raw_url
            if url and not url.startswith("#") and not URL_SCHEME.search(url):
                rewritten = absolute(url)
                line = f"{prefix}{'<' + rewritten + '>' if angle else rewritten}{tail}"
        return line

    output: list[str] = []
    fence: str | None = None
    for line in body.splitlines(keepends=True):
        stripped = line.lstrip()
        marker = stripped[:3]
        if marker in ("```", "~~~"):
            if fence is None:
                fence = marker
            elif fence == marker:
                fence = None
            output.append(line)
            continue
        if fence is not None:
            output.append(line)
            continue
        output.append(rewrite_line(line))
    return "".join(output)


def to_curseforge_categories(modrinth_categories: list[str], additional: list[str]) -> tuple[int, list[int]]:
    ordered = [*modrinth_categories, *additional]
    if not ordered:
        ordered = ["utility"]
    mapped: list[int] = []
    for category in ordered:
        if category not in MODRINTH_TO_CURSEFORGE_CATEGORY:
            raise SyncError(
                f"Unknown reader category {category!r}; add primary_category_id and sub_category_ids "
                "to .curseforge/project.json"
            )
        category_id = MODRINTH_TO_CURSEFORGE_CATEGORY[category]
        if category_id not in mapped:
            mapped.append(category_id)
    primary = mapped[0]
    return primary, [category_id for category_id in mapped[1:] if category_id != primary]


def to_curseforge_license(mod_license: Any) -> int:
    if isinstance(mod_license, list):
        if len(mod_license) == 1:
            mod_license = mod_license[0]
        else:
            raise SyncError("fabric.mod.json has multiple licenses; set license_id in .curseforge/project.json")
    if not isinstance(mod_license, str) or mod_license not in LICENSE_IDS:
        raise SyncError(
            f"Unknown fabric.mod.json license {mod_license!r}; set license_id in .curseforge/project.json"
        )
    return LICENSE_IDS[mod_license]


def github_url(value: str) -> str:
    return value.rstrip("/")


def is_github_repository_url(url: str) -> bool:
    return bool(re.fullmatch(r"https://github\.com/[A-Za-z0-9_.-]+/[A-Za-z0-9_.-]+(?:\.git)?", url.rstrip("/")))


@dataclass
class DesiredGalleryItem:
    path: Path
    title: str
    description: str
    content: bytes = field(init=False)

    def __post_init__(self) -> None:
        self.content = self.path.read_bytes()


@dataclass
class DesiredProject:
    repo: Path
    repo_slug: str
    project_id: int | None
    name: str
    slug: str
    summary: str
    description: str
    description_type: int
    primary_category_id: int
    sub_category_ids: list[int]
    license_id: int
    license_body: str
    allow_distribution: bool
    links: list[dict[str, Any]]
    wiki_url: str
    source_url: str
    source: dict[str, Any]
    icon_path: Path
    icon_content: bytes
    gallery: list[DesiredGalleryItem]


@dataclass
class LiveProject:
    project_id: int
    name: str
    slug: str
    summary: str
    description: str
    description_type: int
    primary_category_id: int
    sub_category_ids: list[int]
    license_id: int
    license_body: str
    allow_distribution: bool
    links: list[dict[str, Any]]
    wiki_url: str
    source: dict[str, Any]
    avatar_url: str
    gallery: list[dict[str, Any]]
    raw_project: dict[str, Any] = field(default_factory=dict)


def _category_list(value: Any, label: str) -> list[int]:
    if not isinstance(value, list) or not all(isinstance(item, int) and not isinstance(item, bool) for item in value):
        raise SyncError(f"{label} must be a list of integers in .curseforge/project.json")
    return list(value)


def _link_list(value: Any, label: str) -> list[dict[str, Any]]:
    if not isinstance(value, list):
        raise SyncError(f"{label} must be a list in .curseforge/project.json")
    links: list[dict[str, Any]] = []
    for item in value:
        if not isinstance(item, dict) or not isinstance(item.get("url"), str) or not isinstance(item.get("type"), int):
            raise SyncError(f"{label} items must be objects with url and integer type")
        links.append({"url": item["url"], "type": item["type"]})
    return links


def _gallery_items(repo: Path, config: dict[str, Any]) -> list[DesiredGalleryItem]:
    configured = config.get("gallery")
    if configured is not None:
        if not isinstance(configured, list):
            raise SyncError("gallery must be a list in .curseforge/project.json")
        items: list[DesiredGalleryItem] = []
        for entry in configured:
            if not isinstance(entry, dict) or not isinstance(entry.get("path"), str):
                raise SyncError("gallery entries must be objects with a path in .curseforge/project.json")
            path = (repo / entry["path"]).resolve()
            if not path.is_relative_to(repo.resolve()) or not path.is_file():
                raise SyncError(f"gallery image does not exist in the repository: {entry['path']}")
            if path.suffix.lower() not in IMAGE_CONTENT_TYPES:
                raise SyncError(f"unsupported gallery image extension: {entry['path']}")
            items.append(
                DesiredGalleryItem(
                    path=path,
                    title=str(entry.get("title") or path.name),
                    description=str(entry.get("description") or path.name),
                )
            )
        return items
    directory = repo / "gallery"
    if not directory.is_dir():
        return []
    items = []
    for entry in sorted(directory.iterdir(), key=lambda candidate: candidate.name):
        path = entry.resolve()
        if path.suffix.lower() not in IMAGE_CONTENT_TYPES:
            continue
        if not path.is_relative_to(repo.resolve()) or not path.is_file():
            raise SyncError(f"gallery image is not a file in the repository: {entry.relative_to(repo)}")
        items.append(DesiredGalleryItem(path=path, title=entry.name, description=entry.name))
    return items


def _gallery_from_config(repo: Path, config: dict[str, Any]) -> list[DesiredGalleryItem]:
    items = _gallery_items(repo, config)
    names = [_file_key(item.path.name) for item in items]
    if len(set(names)) != len(names):
        raise SyncError("gallery file names must differ in more than case and punctuation, which CurseForge drops")
    return items


def _required_property(properties: dict[str, str], key: str, repo: Path) -> str:
    value = properties.get(key, "")
    if not value:
        raise SyncError(f"Missing {key} in {repo / 'gradle.properties'}")
    return value


def desired_project_from_repo(
    repo: Path,
    *,
    project_id: int | None = None,
    curseforge_config_path: Path | None = None,
) -> DesiredProject:
    repo = repo.resolve()
    properties = parse_properties(repo / "gradle.properties")
    fabric_mod_path = find_fabric_mod_json(repo)
    fabric_mod = expand_placeholders(read_json_object(fabric_mod_path, "fabric.mod.json"), properties)
    modrinth_config_path = repo / ".modrinth/project.json"
    modrinth_config = read_json_object(modrinth_config_path, ".modrinth/project.json") if modrinth_config_path.is_file() else {}
    config_path = curseforge_config_path or (repo / ".curseforge/project.json")
    curseforge_config = (
        read_json_object(config_path, ".curseforge/project.json") if config_path.is_file() else {}
    )
    unknown = sorted(set(curseforge_config) - CONFIG_KEYS)
    if unknown:
        raise SyncError(f"Unknown keys in {config_path}: {', '.join(unknown)}")

    repo_slug = github_repository(repo, fabric_mod)
    name = str(modrinth_config.get("title") or fabric_mod.get("name") or "")
    if not name or "${" in name:
        raise SyncError(f"Missing or unresolved project name in {fabric_mod_path}: {name!r}")
    slug = _required_property(properties, "project_slug", repo)
    summary = _required_property(properties, "mod_description", repo)
    readme = repo / "README.md"
    if not readme.is_file():
        raise SyncError(f"Missing README.md in {repo}")
    description = absolutize_readme(
        readme.read_text(encoding="utf-8"),
        repo_slug,
        repo,
        readme.parent,
    )
    if ("primary_category_id" in curseforge_config) != ("sub_category_ids" in curseforge_config):
        raise SyncError(f"Set primary_category_id and sub_category_ids together in {config_path}")
    if "primary_category_id" in curseforge_config:
        primary_category_id = int(curseforge_config["primary_category_id"])
        sub_category_ids = _category_list(
            curseforge_config["sub_category_ids"], "sub_category_ids"
        )
    else:
        categories = modrinth_config.get("categories")
        additional = modrinth_config.get("additional_categories")
        categories = list(categories) if isinstance(categories, list) else []
        additional = list(additional) if isinstance(additional, list) else []
        primary_category_id, sub_category_ids = to_curseforge_categories(categories, additional)

    license_id = (
        int(curseforge_config["license_id"])
        if "license_id" in curseforge_config
        else to_curseforge_license(fabric_mod.get("license"))
    )
    license_body = str(curseforge_config.get("license_body", ""))
    allow_distribution = curseforge_config.get("allow_distribution", True)
    if not isinstance(allow_distribution, bool):
        raise SyncError(f"allow_distribution must be true or false in {config_path}")

    contact = fabric_mod.get("contact") if isinstance(fabric_mod.get("contact"), dict) else {}
    github_default = f"https://github.com/{repo_slug}" if REPO_PATTERN.fullmatch(repo_slug) else ""
    source_url = str(
        modrinth_config.get("source_url")
        or contact.get("sources")
        or contact.get("homepage")
        or github_default
        or ""
    )
    discord_url = str(modrinth_config.get("discord_url") or DEFAULT_DISCORD_URL)
    wiki_url = ""
    if "wiki_url" in curseforge_config:
        wiki_url = str(curseforge_config["wiki_url"])
    elif "wiki_url" in modrinth_config:
        wiki_url = str(modrinth_config["wiki_url"])
    elif isinstance(contact.get("wiki"), str):
        wiki_url = str(contact["wiki"])
    links: list[dict[str, Any]] = []
    if is_github_repository_url(source_url):
        links.append({"url": github_url(source_url), "type": SOCIAL_LINK_TYPES["github"]})
    if discord_url:
        links.append({"url": discord_url, "type": SOCIAL_LINK_TYPES["discord"]})
    for link in _link_list(curseforge_config.get("links", []), "links"):
        if not any(existing["url"] == link["url"] and existing["type"] == link["type"] for existing in links):
            links.append(link)
    if is_github_repository_url(source_url):
        source = {
            "sourceHost": GITHUB_SOURCE_HOST,
            "sourceHostUrl": github_url(source_url),
        }
    else:
        source = {
            "sourceHost": NO_SOURCE_HOST,
            "sourceHostUrl": None,
        }

    icon_relative = curseforge_config.get("icon", "docs/icon/icon.png")
    if not isinstance(icon_relative, str):
        raise SyncError("icon must be a path string in .curseforge/project.json")
    icon_path = (repo / icon_relative).resolve()
    if not icon_path.is_relative_to(repo) or not icon_path.is_file():
        raise SyncError(f"Missing CurseForge icon: {icon_relative} in {repo}")
    icon_content = icon_path.read_bytes()
    validate_icon_png(icon_content, icon_path)

    gallery = _gallery_from_config(repo, curseforge_config)
    resolved_project_id = int(project_id if project_id is not None else curseforge_config.get("project_id", 0) or 0)
    return DesiredProject(
        repo=repo,
        repo_slug=repo_slug,
        project_id=resolved_project_id or None,
        name=name,
        slug=slug,
        summary=summary,
        description=description,
        description_type=MARKDOWN_DESCRIPTION_TYPE,
        primary_category_id=primary_category_id,
        sub_category_ids=sub_category_ids,
        license_id=license_id,
        license_body=license_body,
        allow_distribution=allow_distribution,
        links=links,
        wiki_url=wiki_url,
        source_url=source_url,
        source=source,
        icon_path=icon_path,
        icon_content=icon_content,
        gallery=gallery,
    )


def validate_icon_png(content: bytes, path: Path) -> tuple[int, int]:
    if len(content) < 33 or content[:8] != PNG_SIGNATURE:
        raise SyncError(f"CurseForge icon is not a PNG file: {path}")
    if content[12:16] != b"IHDR":
        raise SyncError(f"CurseForge icon has no PNG IHDR chunk: {path}")
    width, height = struct.unpack(">II", content[16:24])
    if width <= 0 or height <= 0:
        raise SyncError(f"CurseForge icon has invalid dimensions: {path}")
    return width, height


def validate_avatar_upload(content: bytes, path: Path) -> None:
    validate_icon_png(content, path)
    if len(content) > AVATAR_MAX_BYTES:
        raise SyncError(
            f"CurseForge avatar upload must be a PNG no larger than {AVATAR_MAX_BYTES} bytes; "
            f"{path} is {len(content)} bytes"
        )


# ---------------------------------------------------------------------------
# Image comparison for the icon and gallery diff.
# ---------------------------------------------------------------------------

def _sample_image(content: bytes) -> bytes:
    ffmpeg = shutil.which("ffmpeg")
    if ffmpeg is None:
        raise SyncError("ffmpeg is required to compare the icon and gallery images")
    result = subprocess.run(
        [ffmpeg, "-v", "error", "-i", "pipe:0", "-vf", f"format=rgba,scale={SAMPLE_SIZE}:{SAMPLE_SIZE}", "-frames:v", "1",
         "-f", "rawvideo", "-pix_fmt", "rgba", "pipe:1"],
        input=content, capture_output=True, timeout=30, check=False,
    )
    if result.returncode != 0 or len(result.stdout) != SAMPLE_SIZE * SAMPLE_SIZE * 4:
        raise SyncError(f"ffmpeg could not read an image: {result.stderr.decode(errors='replace')[:300]}")
    return result.stdout


def images_match(left: bytes, right: bytes) -> bool:
    if left == right:
        return True
    left_sample, right_sample = _sample_image(left), _sample_image(right)
    return sum(abs(a - b) for a, b in zip(left_sample, right_sample)) / len(left_sample) <= SAMPLE_THRESHOLD


# ---------------------------------------------------------------------------
# Diff and write bodies.
# ---------------------------------------------------------------------------

@dataclass
class DiffRow:
    field: str
    live: Any
    desired: Any
    changed: bool
    note: str = ""

    @property
    def writable(self) -> bool:
        return self.field in WRITABLE_FIELDS


def _short(value: Any, limit: int = 140) -> str:
    if isinstance(value, str):
        text = value
    else:
        text = json.dumps(value, ensure_ascii=False, sort_keys=True)
    text = text.replace("\n", "\\n")
    if len(text) > limit:
        text = text[: limit - 3] + "..."
    return text


def _text_difference(live: str, desired: str) -> str:
    live_lines = live.splitlines()
    desired_lines = desired.splitlines()
    for index in range(max(len(live_lines), len(desired_lines))):
        left = live_lines[index] if index < len(live_lines) else "<missing>"
        right = desired_lines[index] if index < len(desired_lines) else "<missing>"
        if left != right:
            return f"differs at line {index + 1}"
    return "differs"


def diff_project(
    desired: DesiredProject,
    live: LiveProject,
    *,
    live_avatar: bytes | None,
    live_gallery_images: dict[int, bytes],
) -> list[DiffRow]:
    rows: list[DiffRow] = []

    def add(name: str, live_value: Any, desired_value: Any, note: str = "") -> None:
        rows.append(DiffRow(name, live_value, desired_value, live_value != desired_value, note))

    add("name", live.name, desired.name)
    add("slug", live.slug, desired.slug)
    add("summary", live.summary, desired.summary)
    description_note = (
        "matches"
        if live.description == desired.description and live.description_type == desired.description_type
        else f"type {live.description_type} -> {desired.description_type}"
        if live.description == desired.description
        else _text_difference(live.description, desired.description)
    )
    rows.append(
        DiffRow(
            "description",
            f"{len(live.description)} chars",
            f"{len(desired.description)} chars",
            (live.description, live.description_type) != (desired.description, desired.description_type),
            description_note,
        )
    )
    add("primary_category_id", live.primary_category_id, desired.primary_category_id)
    add("sub_category_ids", live.sub_category_ids, desired.sub_category_ids)
    add("license_id", live.license_id, desired.license_id)
    add("license_body", live.license_body, desired.license_body)
    add("allow_distribution", live.allow_distribution, desired.allow_distribution)
    add("links", live.links, desired.links)
    add("wiki_url", live.wiki_url, desired.wiki_url)
    live_source = {
        "sourceHost": live.source.get("sourceHost"),
        "sourceHostUrl": live.source.get("sourceHostUrl"),
    }
    desired_source = {
        "sourceHost": desired.source.get("sourceHost"),
        "sourceHostUrl": desired.source.get("sourceHostUrl"),
    }
    add("source", live_source, desired_source)
    width, height = validate_icon_png(desired.icon_content, desired.icon_path)
    icon_note = f"local {width}x{height}, {len(desired.icon_content)} bytes"
    if len(desired.icon_content) > AVATAR_MAX_BYTES:
        icon_note += f", over the {AVATAR_MAX_BYTES}-byte upload limit"
    if live_avatar is None:
        icon_changed = True
        icon_note += "; no live avatar"
    else:
        icon_changed = not images_match(desired.icon_content, live_avatar)
        icon_note += "; matches live avatar" if not icon_changed else "; differs from live avatar"
    rows.append(
        DiffRow(
            "icon",
            live.avatar_url or "",
            str(desired.icon_path.relative_to(desired.repo)) if desired.icon_path.is_relative_to(desired.repo) else str(desired.icon_path),
            icon_changed,
            icon_note,
        )
    )

    live_gallery_titles = [str(item.get("title", "")) for item in live.gallery]
    desired_gallery_titles = [item.title for item in desired.gallery]
    gallery_plan = plan_gallery(desired, live, live_gallery_images)
    rows.append(
        DiffRow(
            "gallery",
            live_gallery_titles,
            desired_gallery_titles,
            bool(gallery_plan.missing or gallery_plan.retitled or gallery_plan.ambiguous or gallery_plan.misplaced),
            gallery_plan.note,
        )
    )
    return rows


@dataclass
class GalleryPlan:
    missing: list[DesiredGalleryItem]
    retitled: list[tuple[DesiredGalleryItem, dict[str, Any]]]
    extra: list[dict[str, Any]]
    ambiguous: list[str] = field(default_factory=list)
    misplaced: list[str] = field(default_factory=list)

    @property
    def note(self) -> str:
        return "; ".join(
            f"{label} {', '.join(names)}"
            for label, names in (
                ("add", [item.title for item in self.missing]),
                ("change the text of", [item.title for item, _live in self.retitled]),
                ("only on CurseForge, deleted by --delete-old-pictures:", [str(entry["title"]) for entry in self.extra]),
                ("several copies on CurseForge, remove the extra ones on the site:", self.ambiguous),
                ("wrong order, remove these on the site and run this again:", self.misplaced),
            )
            if names
        )


def _file_key(name: str) -> str:
    return re.sub(r"[^a-z0-9]+", "-", name.lower())


def plan_gallery(desired: DesiredProject, live: LiveProject, live_images: dict[int, bytes]) -> GalleryPlan:
    """Pairs images by file name: CurseForge serves pic.jpg as .../pic-jpg.jpg. Looks alone never pair two images.

    CurseForge lists images in upload order and gives new ones displayIndex 0, so an upload always lands last.
    """
    remaining = list(live.gallery)
    position = {int(entry["id"]): index for index, entry in enumerate(live.gallery)}
    last = -1
    in_order = True
    plan = GalleryPlan([], [], [])
    for item in desired.gallery:
        name = _file_key(item.path.name)
        matches = [
            entry
            for entry in remaining
            if name in (_file_key(Path(entry["url"]).stem), _file_key(Path(entry["url"]).name))
            and images_match(item.content, live_images[int(entry["id"])])
        ]
        same_text = [
            entry for entry in matches if (entry["title"], entry.get("description")) == (item.title, item.description)
        ]
        if len(matches) > 1 and not same_text:
            plan.ambiguous.append(item.path.name)
            remaining = [entry for entry in remaining if entry not in matches]
            continue
        match = next(iter(same_text or matches), None)
        if match is None:
            plan.missing.append(item)
            in_order = False
            continue
        remaining.remove(match)
        in_order = in_order and position[int(match["id"])] > last
        last = position[int(match["id"])]
        if not in_order:
            plan.misplaced.append(item.path.name)
        if (match["title"], match.get("description")) != (item.title, item.description):
            plan.retitled.append((item, match))
    plan.extra = remaining
    return plan


def create_project_body(desired: DesiredProject, avatar_url: str) -> dict[str, Any]:
    return {
        "name": desired.name,
        "slug": desired.slug,
        "classId": CLASS_ID,
        "gameId": GAME_ID,
        "primaryCategoryId": desired.primary_category_id,
        "subCategoryIds": desired.sub_category_ids,
        "summary": desired.summary,
        "avatarUrl": avatar_url,
        "isExperimental": False,
        "allowDistribution": desired.allow_distribution,
        "licenseBody": desired.license_body,
        "licenseId": desired.license_id,
        "description": desired.description,
        "descriptionType": desired.description_type,
        "links": desired.links,
    }


def save_project_body(
    desired: DesiredProject | LiveProject, live: LiveProject, fields: set[str], avatar_url: str
) -> dict[str, Any]:
    """The PUT body for these fields. The details section always carries the live value of every other field."""
    project = live.raw_project
    body: dict[str, Any] = {}
    if fields - {"description", "source", "gallery"}:

        def pick(name: str) -> Any:
            return getattr(desired if name in fields else live, name)

        body["details"] = {
            "summary": pick("summary"),
            "slug": pick("slug"),
            "name": pick("name"),
            "avatarUrl": avatar_url,
            "primaryCategoryId": pick("primary_category_id"),
            "subCategoryIds": pick("sub_category_ids"),
            "allowComments": project["allowComments"],
            "enableProjectPages": project["enableProjectPages"],
            "wikiUrl": pick("wiki_url"),
            "donationTypeId": project.get("donationTypeId"),
            "donationIdentifier": project.get("donationIdentifier") or "",
            "links": pick("links"),
            "unlisted": project["unlisted"],
            "isFreemium": project["isFreemium"],
            "is2FARequired": project["is2FARequired"],
        }
    if "description" in fields:
        body["description"] = {
            "description": desired.description,
            "descriptionType": desired.description_type,
        }
    if "source" in fields:
        body["source"] = {
            "sourceHost": desired.source["sourceHost"],
            "sourceHostUrl": desired.source["sourceHostUrl"],
            "packagerMode": live.source["packagerMode"],
            "cfSourceRepoType": live.source["sourceRepoType"],
            "repoToRestoreRawName": None,
        }
    return body


def format_diff(live: LiveProject, rows: list[DiffRow]) -> str:
    lines = [f"CurseForge project {live.project_id} {live.name} ({live.slug})"]
    for row in rows:
        marker = "same" if not row.changed else "changed" if row.writable else "differs, not written by this command"
        note = f" ({row.note})" if row.note else ""
        if row.field == "description":
            lines.append(f"  {row.field}: live {row.live} -> desired {row.desired} [{marker}]{note}")
        else:
            lines.append(
                f"  {row.field}: live {_short(row.live)} -> desired {_short(row.desired)} [{marker}]{note}"
            )
    return "\n".join(lines)


# ---------------------------------------------------------------------------
# Recorded-response validation (live page snapshot).
# ---------------------------------------------------------------------------

def _expect_object(value: Any, path: str, keys: Iterable[str]) -> dict[str, Any]:
    if not isinstance(value, dict):
        raise EndpointShapeError(f"Unexpected response shape from GET {path}: expected a JSON object")
    missing = [key for key in keys if key not in value]
    if missing:
        raise EndpointShapeError(
            f"Unexpected response shape from GET {path}: missing {', '.join(missing)}"
        )
    return value


def _expect_list(value: Any, path: str) -> list[Any]:
    if not isinstance(value, list):
        raise EndpointShapeError(f"Unexpected response shape from GET {path}: expected a JSON array")
    return value


def details_from_recorded(project: Any, social: Any) -> dict[str, Any]:
    """The LiveProject fields that a details save writes back."""
    project = _expect_object(
        project,
        "/_api/projects/<id>",
        (
            "id", "name", "slug", "summary", "primaryCategoryId", "subCategoryIds", "avatarUrl", "unlisted",
            "allowComments", "enableProjectPages", "isFreemium", "is2FARequired", "status",
        ),
    )
    links = _expect_object(social, "/_api/projects/social-links/<id>", ("links",))["links"]
    return {
        "name": str(project["name"]),
        "slug": str(project["slug"]),
        "summary": str(project["summary"]),
        "primary_category_id": int(project["primaryCategoryId"]),
        "sub_category_ids": [int(value) for value in project["subCategoryIds"]],
        "links": [{"url": str(link["url"]), "type": int(link["type"])} for link in links],
        "wiki_url": str(project.get("wikiUrl") or ""),
        "raw_project": project,
    }


def live_from_recorded(responses: dict[str, Any]) -> LiveProject:
    """Build a LiveProject from recorded GET responses (no personal data in tests)."""
    if "projects" in responses:
        projects = _expect_list(responses.get("projects"), "/_api/projects")
        if projects and not all(isinstance(item, dict) and "id" in item and "slug" in item for item in projects):
            raise EndpointShapeError("Unexpected response shape from GET /_api/projects: entries lack id or slug")
    details = details_from_recorded(responses["project"], responses["social"])
    project = details["raw_project"]
    description = _expect_object(
        responses.get("description"),
        "/_api/projects/description/<id>",
        ("Description", "DescriptionType"),
    )
    license_data = _expect_object(
        responses.get("license"),
        "/_api/project-license/license/<id>",
        ("licenseId", "allowDistribution"),
    )
    source = _expect_object(
        responses.get("source"),
        "/_api/project-source/source/<id>",
        ("sourceHost", "sourceHostUrl", "packagerMode", "sourceRepoType"),
    )
    gallery = _expect_list(responses.get("gallery"), "/_api/image-attachments/<id>")
    for item in gallery:
        if not isinstance(item, dict) or "id" not in item or "title" not in item or "url" not in item or "type" not in item:
            raise EndpointShapeError(
                "Unexpected response shape from GET /_api/image-attachments/<id>: entries lack id, title, url or type"
            )
    return LiveProject(
        project_id=int(project["id"]),
        description=str(description["Description"]),
        description_type=int(description["DescriptionType"]),
        license_id=int(license_data["licenseId"]),
        license_body=str(license_data.get("licenseBody") or ""),
        allow_distribution=bool(license_data["allowDistribution"]),
        source=source,
        avatar_url=str(project["avatarUrl"] or ""),
        gallery=gallery,
        **details,
    )


def find_project_id(
    projects: list[dict[str, Any]],
    desired: DesiredProject,
) -> int | None:
    if desired.project_id:
        for project in projects:
            if int(project.get("id", 0)) == desired.project_id:
                return desired.project_id
        raise SyncError(
            f"CurseForge project id {desired.project_id} from .curseforge/project.json is not a "
            "Minecraft mod or plugin in the signed-in account"
        )
    def key(value: Any) -> str:
        return re.sub(r"[^a-z0-9]", "", str(value).lower())

    by_slug = {int(project["id"]) for project in projects if project["slug"] == desired.slug}
    by_name = {int(project["id"]) for project in projects if key(project["name"]) == key(desired.name)}
    matches = by_slug | by_name
    if len(matches) > 1 or by_slug - by_name:
        raise SyncError(
            f"CurseForge projects {', '.join(map(str, sorted(matches)))} use the slug {desired.slug} or the name "
            f"{desired.name}, and they do not agree; set project_id in .curseforge/project.json"
        )
    return matches.pop() if matches else None


def check_response(result: dict[str, Any], request: str) -> str:
    if result["status"] == 401:
        raise signed_out(f"HTTP 401 from {request}")
    if not 200 <= result["status"] < 300:
        blocked = f", cf-mitigated: {result['mitigated']}" if result["mitigated"] else ""
        raise SyncError(f"CurseForge {request} failed: HTTP {result['status']}{blocked}\n{result['text']}")
    return result["text"]


def parse_json_response(result: dict[str, Any], request: str) -> Any:
    text = check_response(result, request)
    try:
        return json.loads(text)
    except json.JSONDecodeError:
        raise EndpointShapeError(
            f"Unexpected response shape from {request}: expected JSON, got {result['contentType']}"
        ) from None


PROJECT_LIST_PATH = "/_api/projects?" + urllib.parse.urlencode(
    {"filter": "{}", "range": f"[0,{PROJECT_LIST_LIMIT - 1}]", "sort": '["id","DESC"]'}
)


class CurseForgeClient:
    def __init__(self, session: Any) -> None:
        self.session = session

    def _get(self, path: str) -> Any:
        for attempt in range(READ_ATTEMPTS):
            result = self.session.request("GET", path)
            if result["status"] not in ORIGIN_ERRORS or attempt == READ_ATTEMPTS - 1:
                break
            time.sleep(ORIGIN_ERROR_WAIT_SECONDS)
        return parse_json_response(result, f"GET {path}")

    def list_projects(self) -> list[dict[str, Any]]:
        value = _expect_list(self._get(PROJECT_LIST_PATH), "/_api/projects")
        if not all(isinstance(item, dict) and {"id", "slug", "name", "gameId", "classId"} <= set(item) for item in value):
            raise EndpointShapeError(
                "Unexpected response shape from GET /_api/projects: entries lack id, slug, name, gameId or classId"
            )
        if len(value) == PROJECT_LIST_LIMIT:
            raise SyncError(f"The account has {PROJECT_LIST_LIMIT} or more projects; raise PROJECT_LIST_LIMIT")
        return [item for item in value if item["gameId"] == GAME_ID and item["classId"] in CLASS_PATHS]

    def load_project(self, project_id: int) -> LiveProject:
        return live_from_recorded(
            {
                "project": self._get(f"/_api/projects/{project_id}"),
                "description": self._get(f"/_api/projects/description/{project_id}"),
                "license": self._get(f"/_api/project-license/license/{project_id}"),
                "source": self._get(f"/_api/project-source/source/{project_id}"),
                "social": self._get(f"/_api/projects/social-links/{project_id}"),
                "gallery": self._get(f"/_api/image-attachments/{project_id}"),
            }
        )

    def has_files(self, project_id: int) -> bool:
        filters = json.dumps({"projectId": project_id})
        query = urllib.parse.urlencode({"filter": filters, "range": "[0,0]", "sort": '["id","DESC"]'})
        return bool(_expect_list(self._get(f"/_api/project-files?{query}"), "/_api/project-files"))

    def category_names(self) -> dict[int, str]:
        names = {}
        for class_id in CLASS_PATHS:
            path = f"/_api/projects/{class_id}/categories"
            value = _expect_object(self._get(path), path, ("categories",))
            names |= {int(item["value"]): str(item["name"]) for item in value["categories"]}
        return names

    def license_names(self) -> dict[int, str]:
        path = "/_api/project-license/license-types"
        value = _expect_object(self._get(path), path, ("licenseTypes",))
        return {int(item["id"]): str(item["label"]) for item in value["licenseTypes"]}

    def load_details(self, project_id: int) -> dict[str, Any]:
        return details_from_recorded(
            self._get(f"/_api/projects/{project_id}"), self._get(f"/_api/projects/social-links/{project_id}")
        )

    def upload_avatar(self, project_id: int | None, icon_path: Path, content: bytes) -> str:
        validate_avatar_upload(content, icon_path)
        path = f"/_api/projects/{project_id or f'game/{GAME_ID}'}/upload-avatar"
        fields = {"id": str(project_id)} if project_id else {}
        text = check_response(
            self.session.upload(path, "file", [(icon_path.name, "image/png", content)], fields), f"POST {path}"
        ).strip()
        url = text.strip('"')
        if not url.startswith("https://"):
            raise EndpointShapeError(f"Unexpected response shape from POST {path}: expected an avatar URL")
        return url

    def create_project(self, body: dict[str, Any]) -> int:
        value = parse_json_response(self.session.json_request("POST", "/_api/projects", body), "POST /_api/projects")
        return int(_expect_object(value, "/_api/projects", ("id",))["id"])

    def save_project(self, project_id: int, body: dict[str, Any]) -> None:
        path = f"/_api/projects/{project_id}/save"
        value = parse_json_response(self.session.json_request("PUT", path, body), f"PUT {path}")
        for section in body:
            result = _expect_object(_expect_object(value, path, (section,))[section], path, ("isSaved",))
            if result["isSaved"] is not True:
                raise SyncError(
                    f"CurseForge refused to save section {section!r}: {result.get('errorMessage') or 'no reason given'}"
                )

    def upload_gallery(self, project_id: int, items: list[DesiredGalleryItem]) -> None:
        path = f"/_api/image-attachments/image/{project_id}"
        files = [(item.path.name, IMAGE_CONTENT_TYPES[item.path.suffix.lower()], item.content) for item in items]
        value = parse_json_response(self.session.upload(path, "files", files, {}), f"POST {path}")
        for entry in _expect_list(_expect_object(value, path, ("results",))["results"], path):
            if not entry.get("success"):
                raise SyncError(f"CurseForge refused gallery image {entry.get('fileName')}: {entry.get('error')}")

    def preview_html(self, markdown: str) -> str:
        path = "/_api/projects/description/preview"
        body = {"description": markdown, "descriptionType": MARKDOWN_DESCRIPTION_TYPE}
        value = parse_json_response(self.session.json_request("POST", path, body), f"POST {path}")
        return str(_expect_object(value, path, ("Description",))["Description"])

    def delete_gallery_image(self, project_id: int, attachment: dict[str, Any]) -> None:
        path = f"/_api/image-attachments/{project_id}/{attachment['id']}/{attachment['type']}"
        value = parse_json_response(self.session.request("DELETE", path), f"DELETE {path}")
        if _expect_object(value, path, ("success",))["success"] is not True:
            raise SyncError(f"CurseForge refused to delete gallery image {attachment['title']}")

    def edit_gallery_text(self, project_id: int, attachment: dict[str, Any]) -> None:
        path = f"/_api/image-attachments/{project_id}"
        check_response(self.session.json_request("PUT", path, attachment), f"PUT {path}")


def fetch_public_bytes(url: str) -> bytes:
    if not url.startswith("https://"):
        raise SyncError(f"Expected an https image URL, got {url}")
    request = urllib.request.Request(url, headers={"User-Agent": USER_AGENT})
    try:
        with urllib.request.urlopen(request, timeout=30) as response:
            return response.read()
    except OSError as exc:
        raise SyncError(f"Could not download {url}: {exc}") from exc


def render_description(client: CurseForgeClient, markdown: str) -> tuple[str, int]:
    """The text and type to save. A save escapes every < in Markdown, so `/home <name>` would show as
    `/home &lt;name&gt;`. A README with one is sent as the HTML that CurseForge's own preview makes of it. CurseForge does
    not render <details>: its summary becomes a heading."""
    if "<" not in markdown:
        return markdown, MARKDOWN_DESCRIPTION_TYPE
    markdown = re.sub(r"<details>\s*<summary>(.*?)</summary>", r"### \1", markdown, flags=re.DOTALL)
    markdown = markdown.replace("</details>\n", "")
    return client.preview_html(markdown), HTML_DESCRIPTION_TYPE


def load_page(client: CurseForgeClient, project_id: int, desired: DesiredProject) -> tuple[LiveProject, list[DiffRow]]:
    live = client.load_project(project_id)
    avatar = fetch_public_bytes(live.avatar_url) if live.avatar_url else None
    images = {int(item["id"]): fetch_public_bytes(item["url"]) for item in live.gallery}
    return live, diff_project(desired, live, live_avatar=avatar, live_gallery_images=images)


def load_settled_project(
    client: CurseForgeClient, project_id: int, fields: set[str]
) -> LiveProject:
    """The live page with stale copies resolved.

    A save carries every details field, so writing back a stale read would undo a recent change. A field in
    `fields` is about to be replaced, so its copies may differ. Any other field must read the same every time.
    """
    live = client.load_project(project_id)
    others = [client.load_details(project_id) for _ in range(DETAIL_READS - 1)]
    for name in ("name", "slug", "summary", "primary_category_id", "sub_category_ids", "links", "wiki_url"):
        values = [getattr(live, name), *(details[name] for details in others)]
        if name not in fields and any(value != values[0] for value in values):
            raise SyncError(
                f"CurseForge serves different copies of project {project_id} ({name}); nothing was written. "
                "Rerun in a few minutes"
            )
    for key in ("avatarUrl", *PRESERVED_DETAILS):
        if any(details["raw_project"].get(key) != live.raw_project.get(key) for details in others):
            raise SyncError(
                f"CurseForge serves different copies of project {project_id} ({key}); nothing was written. "
                "Rerun in a few minutes"
            )
    return live


def _unsaved(sent: dict[str, Any], live: LiveProject, avatar_checked_as_image: bool) -> list[str]:
    held = save_project_body(live, live, set(WRITABLE_FIELDS), live.avatar_url)
    return [
        f"{key}: has {_short(held[section][key])}, sent {_short(value)}"
        for section, values in sent.items()
        for key, value in values.items()
        if held[section][key] != value and not (key == "avatarUrl" and avatar_checked_as_image)
    ]


def _changed_outside_save(before: LiveProject, live: LiveProject, sent: dict[str, Any], retitled: set[int]) -> list[str]:
    def snapshot(page: LiveProject) -> dict[str, Any]:
        values: dict[str, Any] = {
            name: getattr(page, name) for name in ("license_id", "license_body", "allow_distribution")
        }
        if "source" not in sent:
            values["source"] = page.source
        if "description" not in sent:
            values |= {"description": page.description, "description_type": page.description_type}
        if "details" not in sent:
            values |= save_project_body(page, page, {"summary"}, page.avatar_url)["details"]
        values |= {
            f"gallery image {item['id']}": {
                key: item.get(key)
                for key in ("url", "type", "isFeatured", "displayIndex", *(() if item["id"] in retitled else ("title", "description")))
            }
            for item in page.gallery
            if item["id"] in known
        }
        return values

    known = {item["id"] for item in before.gallery}
    old, new = snapshot(before), snapshot(live)
    return [
        f"{name}: has {_short(new.get(name))}, was {_short(value)}" for name, value in old.items() if new.get(name) != value
    ]


def save_faults(
    before: LiveProject, live: LiveProject, sent: dict[str, Any], fields: set[str], retitled: set[int]
) -> list[str]:
    """What a read after a save shows wrong: a sent value that is missing, or another value that changed."""
    wrong = _unsaved(sent, live, "icon" in fields) + _changed_outside_save(before, live, sent, retitled)
    if "gallery" not in fields and len(live.gallery) != len(before.gallery):
        wrong.append(f"gallery: has {len(live.gallery)} images, had {len(before.gallery)}")
    return wrong


def verify_saved(
    client: CurseForgeClient,
    before: LiveProject,
    desired: DesiredProject,
    fields: set[str],
    sent: dict[str, Any],
    retitled: set[int],
) -> None:
    """Rereads until one read shows what the save sent and leaves the rest alone. isSaved: true does not prove a save."""
    project_id = before.project_id
    deadline = time.monotonic() + REREAD_DEADLINE_SECONDS
    while True:
        live, rows = load_page(client, project_id, desired)
        wrong = save_faults(before, live, sent, fields, retitled)
        wrong += [f"{row.field}: {row.note}" for row in rows if row.field in fields & IMAGE_FIELDS and row.changed]
        if not wrong:
            return
        if time.monotonic() >= deadline:
            raise SyncError(
                f"CurseForge project {project_id} still differs {REREAD_DEADLINE_SECONDS} seconds after the save:\n  "
                + "\n  ".join(wrong)
            )
        time.sleep(REREAD_INTERVAL_SECONDS)


def set_gallery_text(
    client: CurseForgeClient, project_id: int, items: list[DesiredGalleryItem], known_ids: set[int]
) -> None:
    """CurseForge titles an upload with its file name; this sets the repo's titles and descriptions."""
    deadline = time.monotonic() + REREAD_DEADLINE_SECONDS
    names = {item.path.name for item in items}
    while True:
        gallery = client.load_project(project_id).gallery
        uploaded = {item["title"]: item for item in gallery if int(item["id"]) not in known_ids}
        if names <= set(uploaded):
            break
        if time.monotonic() >= deadline:
            raise SyncError(f"CurseForge does not list {', '.join(sorted(names - set(uploaded)))} after the upload")
        time.sleep(REREAD_INTERVAL_SECONDS)
    for item in items:
        attachment = uploaded[item.path.name]
        if (attachment["title"], attachment.get("description")) != (item.title, item.description):
            client.edit_gallery_text(project_id, {**attachment, "title": item.title, "description": item.description})


def check_gallery_limits(desired: DesiredProject) -> None:
    if len(desired.gallery) > GALLERY_MAX_FILES:
        raise SyncError(f"CurseForge takes at most {GALLERY_MAX_FILES} gallery images, the repo has {len(desired.gallery)}")
    for item in desired.gallery:
        if len(item.content) > GALLERY_MAX_BYTES:
            raise SyncError(
                f"CurseForge takes gallery images of at most {GALLERY_MAX_BYTES} bytes; "
                f"{item.path.relative_to(desired.repo)} is {len(item.content)}"
            )


def update_project(client: CurseForgeClient, project_id: int, desired: DesiredProject, fields: set[str]) -> None:
    if "gallery" in fields:
        check_gallery_limits(desired)
    live = load_settled_project(client, project_id, fields)
    plan = GalleryPlan([], [], [])
    if "gallery" in fields:
        images = {int(item["id"]): fetch_public_bytes(item["url"]) for item in live.gallery}
        plan = plan_gallery(desired, live, images)
        if plan.ambiguous:
            raise SyncError(f"CurseForge has several copies of {', '.join(plan.ambiguous)}; remove the extra ones on the site")
        if plan.misplaced:
            raise SyncError(
                f"CurseForge would show the pictures in the wrong order; remove {', '.join(plan.misplaced)} on the site and run this again"
            )
        if len(live.gallery) + len(plan.missing) > GALLERY_MAX_FILES:
            raise SyncError(
                f"CurseForge takes at most {GALLERY_MAX_FILES} gallery images: the page has {len(live.gallery)} and "
                f"{len(plan.missing)} are new; remove some of {', '.join(str(entry['title']) for entry in plan.extra) or 'them'} on the site"
            )
    avatar_url = live.avatar_url
    if "icon" in fields:
        avatar_url = client.upload_avatar(project_id, desired.icon_path, desired.icon_content)
    body = save_project_body(desired, live, fields, avatar_url)
    if body:
        client.save_project(project_id, body)
    for item, attachment in plan.retitled:
        client.edit_gallery_text(project_id, {**attachment, "title": item.title, "description": item.description})
    if plan.missing:
        client.upload_gallery(project_id, plan.missing)
        set_gallery_text(client, project_id, plan.missing, {int(item["id"]) for item in live.gallery})
    retitled = {attachment["id"] for _item, attachment in plan.retitled}
    verify_saved(client, live, desired, fields, body, retitled)


def delete_old_pictures(client: CurseForgeClient, project_id: int, desired: DesiredProject) -> list[str]:
    """Deletes the pictures the repo does not have, once the page shows every picture the repo has."""
    if not desired.gallery:
        raise SyncError("The repo has no gallery pictures, so --delete-old-pictures would empty the page")
    deadline = time.monotonic() + REREAD_DEADLINE_SECONDS
    while True:
        live = client.load_project(project_id)
        plan = plan_gallery(desired, live, {int(item["id"]): fetch_public_bytes(item["url"]) for item in live.gallery})
        if not (plan.missing or plan.ambiguous or plan.misplaced):
            break
        if time.monotonic() >= deadline:
            raise SyncError(f"Nothing deleted, the page does not show the repo's gallery: {plan.note}")
        time.sleep(REREAD_INTERVAL_SECONDS)
    if not plan.extra:
        return []
    for attachment in plan.extra:
        client.delete_gallery_image(project_id, attachment)
    kept = [item["id"] for item in live.gallery if item not in plan.extra]
    deadline = time.monotonic() + REREAD_DEADLINE_SECONDS
    # A deleted picture stays in the list for some seconds.
    while (listed := [item["id"] for item in client.load_project(project_id).gallery]) != kept:
        if time.monotonic() >= deadline:
            raise SyncError(f"CurseForge lists the pictures {listed} after the delete, expected {kept}")
        time.sleep(REREAD_INTERVAL_SECONDS)
    return [f"{item['title']} ({item['id']})" for item in plan.extra]


def create_project(client: CurseForgeClient, desired: DesiredProject) -> int:
    check_gallery_limits(desired)
    avatar_url = client.upload_avatar(None, desired.icon_path, desired.icon_content)
    project_id = client.create_project(create_project_body(desired, avatar_url))
    update_project(client, project_id, desired, set(WRITABLE_FIELDS))
    live = client.load_project(project_id)
    sent = {
        "license_id": desired.license_id, "license_body": desired.license_body,
        "allow_distribution": desired.allow_distribution, "game": GAME_ID, "class": CLASS_ID,
    }
    held = {
        "license_id": live.license_id, "license_body": live.license_body,
        "allow_distribution": live.allow_distribution, "game": live.raw_project.get("gameId"),
        "class": live.raw_project.get("classId"),
    }
    if held != sent:
        raise SyncError(f"CurseForge project {project_id} was created with {_short(held)}, sent {_short(sent)}")
    return project_id


def page_url(live: LiveProject) -> str:
    return f"https://www.curseforge.com/minecraft/{CLASS_PATHS[live.raw_project['classId']]}/{live.slug}"


def export_projects(client: CurseForgeClient) -> dict[str, Any]:
    """Every project's live page. ModCheckSite reads this; its repo field is the project name, which is the repo name."""
    categories = client.category_names()
    licenses = client.license_names()
    link_names = {number: name for name, number in SOCIAL_LINK_TYPES.items()}
    projects = []
    for entry in client.list_projects():
        live = client.load_project(int(entry["id"]))
        links = {link_names.get(link["type"], f"type-{link['type']}"): link["url"] for link in live.links}
        for kind, url in (("source", live.source.get("sourceHostUrl")), ("wiki", live.wiki_url)):
            if url:
                links[kind] = url
        status = live.raw_project["status"]
        projects.append(
            {
                "repo": live.name,
                "id": live.project_id,
                "name": live.name,
                "slug": live.slug,
                "url": page_url(live),
                "status": PROJECT_STATUS.get(status, f"status-{status}"),
                "summary": live.summary,
                "description": live.description,
                "categories": [categories[item] for item in (live.primary_category_id, *live.sub_category_ids)],
                "licence": licenses[live.license_id],
                "links": links,
                "icon": live.avatar_url,
                "galleryCount": len(live.gallery),
                "latestVersion": None,
            }
        )
    return {"collectedAt": datetime.now(timezone.utc).isoformat(timespec="seconds"), "projects": projects}


def _field_set(value: str) -> set[str]:
    fields = set(value.split(","))
    unknown = fields - set(WRITABLE_FIELDS)
    if unknown:
        raise argparse.ArgumentTypeError(
            f"unknown fields: {', '.join(sorted(unknown))}; choose from {', '.join(WRITABLE_FIELDS)}"
        )
    return fields


def parse_args(argv: list[str] | None = None) -> argparse.Namespace:
    parser = argparse.ArgumentParser(description=__doc__, formatter_class=argparse.RawDescriptionHelpFormatter)
    parser.add_argument("repo", type=Path, nargs="?", help="mod repository root")
    mode = parser.add_mutually_exclusive_group()
    mode.add_argument("--dry-run", action="store_true", help="print the field-by-field diff and write nothing")
    mode.add_argument("--create", action="store_true", help="create the project; fails when it already exists")
    mode.add_argument("--export-json", action="store_true", help="print every project's live page as JSON; reads only")
    parser.add_argument(
        "--only", type=_field_set, default=set(WRITABLE_FIELDS), metavar="FIELDS",
        help="comma-separated fields to write: " + ", ".join(WRITABLE_FIELDS),
    )
    parser.add_argument(
        "--delete-old-pictures", action="store_true",
        help="after the save, delete the gallery pictures that the repo does not have",
    )
    parser.add_argument("--project-id", type=int, help="CurseForge project id (overrides .curseforge/project.json)")
    parser.add_argument(
        "--curseforge-config", type=Path, help="CurseForge-only JSON file (default <repo>/.curseforge/project.json)"
    )
    args = parser.parse_args(argv)
    if args.export_json == (args.repo is not None):
        parser.error("pass either REPO or --export-json")
    if args.delete_old_pictures and "gallery" not in args.only:
        parser.error("--delete-old-pictures needs gallery in --only")
    return args


def run(args: argparse.Namespace, client: CurseForgeClient, out: Any) -> None:
    if args.export_json:
        json.dump(export_projects(client), out, indent=2, ensure_ascii=False)
        out.write("\n")
        return
    desired = desired_project_from_repo(
        args.repo, project_id=args.project_id, curseforge_config_path=args.curseforge_config
    )
    mods = [project for project in client.list_projects() if project["classId"] == CLASS_ID]
    project_id = find_project_id(mods, desired)
    desired.description, desired.description_type = render_description(client, desired.description)
    if args.create:
        if project_id is not None:
            raise SyncError(f"CurseForge project {project_id} already exists for {desired.name}")
        print(f"Created CurseForge project {create_project(client, desired)}", file=out)
        print("Not checked: isExperimental, sent as false. CurseForge does not return it", file=out)
        return
    if project_id is None:
        raise SyncError(f"No CurseForge project matches {desired.name}; rerun with --create to make one")
    live, rows = load_page(client, project_id, desired)
    print(format_diff(live, rows), file=out)
    changed = {row.field for row in rows if row.changed} & args.only
    if args.dry_run:
        print(f"Would write: {', '.join(sorted(changed)) or 'nothing'}", file=out)
        return
    if changed:
        update_project(client, project_id, desired, changed)
    print(f"Wrote and reread: {', '.join(sorted(changed)) or 'nothing'}", file=out)
    if args.delete_old_pictures:
        deleted = delete_old_pictures(client, project_id, desired)
        print(f"Deleted old pictures: {', '.join(deleted) or 'none'}", file=out)


def main(argv: list[str] | None = None) -> int:
    args = parse_args(argv)
    try:
        session = ChromeSession()
    except SyncError as exc:
        print(f"curseforge_sync: {exc}", file=sys.stderr)
        return 1
    try:
        run(args, CurseForgeClient(session), sys.stdout)
    except SyncError as exc:
        print(f"curseforge_sync: {session.redact(str(exc))[:ERROR_MAX_CHARS]}", file=sys.stderr)
        return 1
    return 0


if __name__ == "__main__":
    raise SystemExit(main())
