from __future__ import annotations

import copy
import hashlib
import http.server
import io
import json
import os
import shutil
import sqlite3
import struct
import subprocess
import sys
import tempfile
import threading
import unittest
import zlib
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))

import curseforge_session
import curseforge_sync

FIXTURES = Path(__file__).resolve().parent / "test-fixtures/curseforge"


def png_bytes(width: int, height: int, rgba: tuple[int, int, int, int]) -> bytes:
    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xFFFFFFFF)

    row = b"\x00" + bytes(rgba) * width
    header = struct.pack(">IIBBBBB", width, height, 8, 6, 0, 0, 0)
    return b"".join(
        [
            b"\x89PNG\r\n\x1a\n",
            chunk(b"IHDR", header),
            chunk(b"IDAT", zlib.compress(row * height)),
            chunk(b"IEND", b""),
        ]
    )


def write(path: Path, content: str | bytes) -> None:
    path.parent.mkdir(parents=True, exist_ok=True)
    if isinstance(content, bytes):
        path.write_bytes(content)
    else:
        path.write_text(content, encoding="utf-8")


def make_repo(root: Path, *, curseforge_config: dict | None = None, icon: bytes | None = None) -> Path:
    write(
        root / "gradle.properties",
        "mod_id=samplemod\nproject_slug=sample-mod\nmod_description=Sorts samples\n",
    )
    write(
        root / "fabric/src/main/resources/fabric.mod.json",
        json.dumps(
            {
                "schemaVersion": 1,
                "id": "samplemod",
                "name": "Sample Mod",
                "description": "Fabric description",
                "license": "MIT",
                "contact": {"sources": "https://github.com/example/samplemod"},
            }
        ),
    )
    write(
        root / ".modrinth/project.json",
        json.dumps(
            {
                "title": "Sample Mod",
                "categories": ["library"],
                "additional_categories": ["utility"],
                "source_url": "https://github.com/example/samplemod",
                "wiki_url": "https://github.com/example/samplemod#readme",
            }
        ),
    )
    write(
        root / "README.md",
        "# Sample Mod\n\nSee [the guide](docs/guide.md) and ![shot](gallery/pic.png).\n\n"
        "External [link](https://example.com) stays.\n\n```md\n[not rewritten](docs/missing.md)\n```\n",
    )
    write(root / "docs/guide.md", "guide\n")
    write(root / "docs/icon/icon.png", icon or png_bytes(16, 16, (255, 0, 0, 255)))
    write(root / "gallery/pic.png", png_bytes(8, 8, (0, 128, 255, 255)))
    if curseforge_config is not None:
        write(root / ".curseforge/project.json", json.dumps(curseforge_config))
    return root


def recorded_live() -> dict:
    return json.loads((FIXTURES / "recorded-live.json").read_text(encoding="utf-8"))


class FakeCurseForge:
    """The author API at its HTTP boundary: recorded responses, plus what a save changes."""

    def __init__(self, dropped: tuple[str, ...] = (), stale_reads: int = 0, projects: list | None = None) -> None:
        recorded = recorded_live()
        self.projects = recorded.pop("projects") if projects is None else projects
        self.page = recorded
        self.old = copy.deepcopy(recorded)
        self.dropped = dropped
        self.stale_reads = stale_reads
        self.writes: list[tuple[str, str, object]] = []
        self.images: dict[str, bytes] = {
            recorded["project"]["avatarUrl"]: png_bytes(16, 16, (255, 0, 0, 255)),
            recorded["gallery"][0]["url"]: png_bytes(8, 8, (0, 0, 0, 255)),
        }

    @staticmethod
    def answer(value: object, status: int = 200) -> dict:
        return {"status": status, "url": "", "contentType": "application/json", "mitigated": "", "text": json.dumps(value)}

    def request(self, method: str, path: str) -> dict:
        if method == "DELETE":
            self.writes.append((method, path, None))
            self.page["gallery"] = [
                item for item in self.page["gallery"]
                if path != f"/_api/image-attachments/123456/{item['id']}/{item['type']}"
            ]
            return self.answer({"success": True})
        assert method == "GET"
        if path.startswith("/_api/projects?"):
            return self.answer(self.projects)
        page = self.page
        if path == "/_api/projects/123456" and self.stale_reads > 0:
            self.stale_reads -= 1
            page = self.old
        for prefix, key in (
            ("/_api/projects/description/", "description"),
            ("/_api/projects/social-links/", "social"),
            ("/_api/project-license/license/", "license"),
            ("/_api/project-source/source/", "source"),
            ("/_api/image-attachments/", "gallery"),
            ("/_api/projects/", "project"),
        ):
            if path == prefix + "123456":
                return self.answer(page[key])
        if path == "/_api/projects/6/categories":
            return self.answer({"categories": [{"value": 421, "name": "API and Library"}, {"value": 435, "name": "Server Utility"}]})
        if path == "/_api/project-license/license-types":
            return self.answer({"licenseTypes": [{"id": 4, "label": "MIT License"}]})
        if path == "/_api/projects/5/categories":
            return self.answer({"categories": [{"value": 115, "name": "Admin Tools"}]})
        raise AssertionError(path)

    def json_request(self, method: str, path: str, value: dict) -> dict:
        if path == "/_api/projects/description/preview":
            self.previewed = value["description"]
            return self.answer({"Description": "<p>rendered</p>", "DescriptionType": 5}, 201)
        self.writes.append((method, path, value))
        if path == "/_api/projects":
            return self.answer({"id": 123456}, 201)
        if path == "/_api/image-attachments/123456":
            self.page["gallery"] = [value if item["id"] == value["id"] else item for item in self.page["gallery"]]
            return self.answer(None)
        for key, new in value.get("details", {}).items():
            if key == "links":
                self.page["social"]["links"] = new
            elif key not in self.dropped:
                self.page["project"][key] = new
        if "source" in value:
            self.page["source"] |= {key: value["source"][key] for key in ("sourceHost", "sourceHostUrl")}
        if "description" in value:
            self.page["description"] = {
                "Description": value["description"]["description"],
                "DescriptionType": value["description"]["descriptionType"],
            }
        return self.answer({section: {"isSaved": True, "errorMessage": None} for section in value})

    def upload(self, path: str, field_name: str, files: list, fields: dict) -> dict:
        self.writes.append(("POST", path, field_name))
        if path == "/_api/projects/123456/upload-avatar" and fields.get("id") != "123456":
            return self.answer({"statusCode": 400, "message": ["id must be a string"]}, 400)
        if path.endswith("/upload-avatar"):
            url = "https://media.forgecdn.net/avatars/0/0/new.png"
            self.images[url] = files[0][2]
            return self.answer(url)
        for index, (name, _type, content) in enumerate(files):
            url = f"https://media.forgecdn.net/attachments/1/{index}/{name}"
            self.images[url] = content
            self.page["gallery"].append(
                {"id": 100 + len(self.page["gallery"]), "title": name, "description": name, "url": url, "type": 1}
            )
        return self.answer({"results": [{"fileName": name, "success": True} for name, _t, _c in files]})


class CurseForgeSyncTest(unittest.TestCase):
    def setUp(self) -> None:
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.tmp = Path(temporary.name)
        for name, value in (("REREAD_INTERVAL_SECONDS", 0), ("REREAD_DEADLINE_SECONDS", 0)):
            patch = mock.patch.object(curseforge_sync, name, value)
            patch.start()
            self.addCleanup(patch.stop)

    def run_command(self, site: FakeCurseForge, *argv: str) -> str:
        out = io.StringIO()
        with mock.patch.object(curseforge_sync, "fetch_public_bytes", lambda url: site.images[url]):
            curseforge_sync.run(curseforge_sync.parse_args(list(argv)), curseforge_sync.CurseForgeClient(site), out)
        return out.getvalue()

    def test_shared_fields_come_from_gradle_properties_and_modrinth_metadata(self) -> None:
        desired = curseforge_sync.desired_project_from_repo(make_repo(self.tmp / "mod"))
        self.assertEqual(
            (desired.name, desired.slug, desired.summary, desired.primary_category_id, desired.sub_category_ids),
            ("Sample Mod", "sample-mod", "Sorts samples", 421, [5191]),
        )
        self.assertEqual(desired.license_id, 4)
        self.assertIn("[the guide](https://github.com/example/samplemod/blob/HEAD/docs/guide.md)", desired.description)
        self.assertIn("(https://raw.githubusercontent.com/example/samplemod/HEAD/gallery/pic.png)", desired.description)
        self.assertIn("[not rewritten](docs/missing.md)", desired.description)

    def test_missing_slug_or_summary_fails_without_a_fallback(self) -> None:
        for key in ("project_slug", "mod_description"):
            repo = make_repo(self.tmp / key)
            properties = repo / "gradle.properties"
            lines = [line for line in properties.read_text().splitlines() if not line.startswith(key)]
            properties.write_text("\n".join([*lines, "curseforge_project_slug=old-slug"]))
            with self.assertRaisesRegex(curseforge_sync.SyncError, f"Missing {key}"):
                curseforge_sync.desired_project_from_repo(repo)

    def test_curseforge_config_refuses_a_second_slug(self) -> None:
        repo = make_repo(self.tmp / "mod", curseforge_config={"slug": "other", "license_id": 4})
        with self.assertRaisesRegex(curseforge_sync.SyncError, "Unknown keys .*slug"):
            curseforge_sync.desired_project_from_repo(repo)

    def test_dry_run_prints_the_diff_and_writes_nothing(self) -> None:
        site = FakeCurseForge()
        text = self.run_command(site, str(make_repo(self.tmp / "mod")), "--dry-run")
        self.assertIn("slug: live samplemod -> desired sample-mod [changed]", text)
        self.assertIn("only on CurseForge, deleted by --delete-old-pictures: old.png", text)
        self.assertIn("Would write: description, gallery, links, slug, source, sub_category_ids, summary, wiki_url", text)
        self.assertEqual(site.writes, [])

    def test_update_writes_every_changed_field_and_deletes_nothing(self) -> None:
        site = FakeCurseForge()
        config = {"gallery": [{"path": "gallery/pic.png", "title": "Shot", "description": "A shot"}]}
        text = self.run_command(site, str(make_repo(self.tmp / "mod", curseforge_config=config)))
        self.assertIn("Wrote and reread: description, gallery", text)
        self.assertEqual([item["title"] for item in site.page["gallery"]], ["old.png", "Shot"])
        details = site.writes[0][2]["details"]
        self.assertEqual((details["unlisted"], details["allowComments"]), (True, True))
        self.assertNotIn("license", site.writes[0][2])

    def test_only_keeps_the_live_value_of_other_fields(self) -> None:
        site = FakeCurseForge()
        self.run_command(site, str(make_repo(self.tmp / "mod")), "--only", "slug")
        ((_method, _path, body),) = site.writes
        self.assertEqual(list(body), ["details"])
        self.assertEqual((body["details"]["slug"], body["details"]["summary"]), ("sample-mod", "Old summary"))

    def test_a_readme_with_angle_brackets_is_saved_as_html(self) -> None:
        site = FakeCurseForge()
        repo = make_repo(self.tmp / "mod")
        write(repo / "README.md", "- `/home <name>`\n\n<details>\n<summary>More</summary>\n\nText\n\n</details>\n")
        self.run_command(site, str(repo), "--only", "description")
        self.assertEqual(site.previewed, "- `/home <name>`\n\n### More\n\nText\n\n")
        self.assertEqual(site.page["description"], {"Description": "<p>rendered</p>", "DescriptionType": 1})

    def test_source_link_keeps_the_packager_off(self) -> None:
        site = FakeCurseForge()
        self.run_command(site, str(make_repo(self.tmp / "mod")), "--only", "source")
        ((_method, _path, body),) = site.writes
        self.assertEqual(
            body,
            {
                "source": {
                    "sourceHost": 3, "sourceHostUrl": "https://github.com/example/samplemod", "packagerMode": 1,
                    "cfSourceRepoType": 1, "repoToRestoreRawName": None,
                }
            },
        )

    def test_save_that_curseforge_did_not_keep_fails(self) -> None:
        site = FakeCurseForge(dropped=("slug",))
        with self.assertRaisesRegex(curseforge_sync.SyncError, "slug: has samplemod, sent sample-mod"):
            self.run_command(site, str(make_repo(self.tmp / "mod")), "--only", "slug,summary")

    def test_stale_rereads_are_retried_until_the_new_page_appears(self) -> None:
        site = FakeCurseForge()
        original = site.json_request

        def save(method: str, path: str, value: dict) -> dict:
            site.stale_reads = 3
            return original(method, path, value)

        site.json_request = save
        with mock.patch.object(curseforge_sync, "REREAD_DEADLINE_SECONDS", 60):
            text = self.run_command(site, str(make_repo(self.tmp / "mod")), "--only", "slug")
        self.assertIn("Wrote and reread: slug", text)
        self.assertEqual(site.stale_reads, 0)

    def test_a_stale_copy_never_decides_a_field_outside_the_save(self) -> None:
        for old, new in (("samplemod", "sample-mod"), ("sample-mod", "renamed-by-hand")):
            with self.subTest(new=new):
                site = FakeCurseForge(stale_reads=4)
                site.old["project"]["slug"], site.page["project"]["slug"] = old, new
                with self.assertRaisesRegex(curseforge_sync.SyncError, "different copies .*slug.*nothing was written"):
                    self.run_command(site, str(make_repo(self.tmp / new)), "--only", "summary")
                self.assertEqual(site.writes, [])

    def test_a_field_about_to_be_replaced_may_have_stale_copies(self) -> None:
        site = FakeCurseForge(stale_reads=4)
        site.page["project"]["slug"] = "half-saved"
        self.run_command(site, str(make_repo(self.tmp / "mod")), "--only", "slug")
        self.assertEqual(site.page["project"]["slug"], "sample-mod")

    def test_a_save_that_resets_an_untouched_field_fails(self) -> None:
        site = FakeCurseForge()
        original = site.json_request

        def save(method: str, path: str, value: dict) -> dict:
            answer = original(method, path, value)
            site.page["project"]["unlisted"] = False
            return answer

        site.json_request = save
        with self.assertRaisesRegex(curseforge_sync.SyncError, "unlisted: has false, sent true"):
            self.run_command(site, str(make_repo(self.tmp / "mod")), "--only", "summary")

    def test_an_icon_curseforge_did_not_keep_fails(self) -> None:
        site = FakeCurseForge(dropped=("avatarUrl",))
        repo = make_repo(self.tmp / "mod", icon=png_bytes(16, 16, (255, 0, 0, 40)))
        with self.assertRaisesRegex(curseforge_sync.SyncError, "icon: .*differs from live avatar"):
            self.run_command(site, str(repo), "--only", "icon")

    def test_a_project_of_another_class_is_never_selected(self) -> None:
        repo = str(make_repo(self.tmp / "mod"))
        for name, class_id in (("a Bukkit plugin", 5), ("a resource pack", 12)):
            projects = recorded_live()["projects"]
            for project in projects:
                project["classId"] = class_id
            site = FakeCurseForge(projects=projects)
            with self.subTest(name):
                with self.assertRaisesRegex(curseforge_sync.SyncError, "No CurseForge project matches"):
                    self.run_command(site, repo)
                with self.assertRaisesRegex(curseforge_sync.SyncError, "not a Minecraft mod"):
                    self.run_command(site, repo, "--project-id", "123456")
        self.assertEqual(json.loads(self.run_command(site, "--export-json"))["projects"], [])

    def test_a_bukkit_plugin_is_listed_with_its_own_address_and_categories(self) -> None:
        site = FakeCurseForge(projects=recorded_live()["projects"][:1])
        site.projects[0]["classId"] = 5
        site.page["project"] |= {"classId": 5, "primaryCategoryId": 115, "subCategoryIds": []}
        page = json.loads(self.run_command(site, "--export-json"))["projects"][0]
        self.assertEqual(page["url"], "https://www.curseforge.com/minecraft/bukkit-plugins/samplemod")
        self.assertEqual(page["categories"], ["Admin Tools"])

    def test_gallery_refuses_files_outside_the_repo_and_repeated_names(self) -> None:
        write(self.tmp / "private.png", png_bytes(8, 8, (1, 2, 3, 255)))
        linked = make_repo(self.tmp / "linked")
        (linked / "gallery/private.png").symlink_to(self.tmp / "private.png")
        with self.assertRaisesRegex(curseforge_sync.SyncError, "not a file in the repository: gallery/private.png"):
            curseforge_sync.desired_project_from_repo(linked)
        config = {"gallery": [{"path": "gallery/pic.png"}, {"path": "gallery/other/pic.png"}]}
        repeated = make_repo(self.tmp / "repeated", curseforge_config=config)
        write(repeated / "gallery/other/pic.png", png_bytes(8, 8, (1, 2, 3, 255)))
        with self.assertRaisesRegex(curseforge_sync.SyncError, "differ in more than case and punctuation"):
            curseforge_sync.desired_project_from_repo(repeated)

    def test_gallery_image_over_the_upload_limit_is_refused(self) -> None:
        repo = make_repo(self.tmp / "mod")
        image = repo / "gallery/pic.png"
        image.write_bytes(image.read_bytes() + b"\x00" * curseforge_sync.GALLERY_MAX_BYTES)
        site = FakeCurseForge()
        self.run_command(site, str(repo), "--dry-run")
        self.run_command(site, str(repo), "--only", "summary")
        writes = len(site.writes)
        with self.assertRaisesRegex(curseforge_sync.SyncError, "at most 2097152 bytes; gallery/pic.png"):
            self.run_command(site, str(repo), "--only", "summary,gallery")
        self.assertEqual(len(site.writes), writes)

    def test_category_overrides_go_together(self) -> None:
        repo = make_repo(self.tmp / "mod", curseforge_config={"sub_category_ids": [414]})
        with self.assertRaisesRegex(curseforge_sync.SyncError, "together"):
            curseforge_sync.desired_project_from_repo(repo)

    def test_an_origin_error_is_retried_for_reads_only(self) -> None:
        site = FakeCurseForge()
        answers = [site.answer({"cloudflare_error": True}, 502), site.answer([])]
        site.request = mock.Mock(side_effect=answers)
        site.json_request = mock.Mock(return_value=site.answer({"cloudflare_error": True}, 502))
        client = curseforge_sync.CurseForgeClient(site)
        with mock.patch.object(curseforge_sync, "ORIGIN_ERROR_WAIT_SECONDS", 0):
            self.assertEqual(client.list_projects(), [])
            with self.assertRaisesRegex(curseforge_sync.SyncError, "HTTP 502"):
                client.save_project(123456, {"details": {}})
        self.assertEqual(site.json_request.call_count, 1)

    def test_a_missing_project_needs_the_create_flag(self) -> None:
        repo = str(make_repo(self.tmp / "mod"))
        site = FakeCurseForge(projects=[])
        with self.assertRaisesRegex(curseforge_sync.SyncError, "--create"):
            self.run_command(site, repo)
        self.assertEqual(site.writes, [])
        self.run_command(site, repo, "--create")
        method, path, body = site.writes[1]
        self.assertEqual((method, path, body["slug"], body["licenseId"]), ("POST", "/_api/projects", "sample-mod", 4))
        with self.assertRaisesRegex(curseforge_sync.SyncError, "already exists"):
            self.run_command(FakeCurseForge(), repo, "--create")

    def test_export_lists_the_live_pages(self) -> None:
        site = FakeCurseForge(projects=recorded_live()["projects"][:1])
        export = json.loads(self.run_command(site, "--export-json"))
        (page,) = export["projects"]
        self.assertEqual(
            (page["repo"], page["slug"], page["status"], page["categories"], page["licence"], page["galleryCount"]),
            ("Sample Mod", "samplemod", "new", ["API and Library", "Server Utility"], "MIT License", 1),
        )
        self.assertEqual(site.writes, [])

    def test_signed_out_and_blocked_responses_name_the_cause(self) -> None:
        response = json.loads((FIXTURES / "signed-out.json").read_text(encoding="utf-8"))
        with self.assertRaisesRegex(curseforge_session.SignedOutError, "in Chrome and rerun"):
            curseforge_sync.parse_json_response(response, "GET /_api/projects")
        blocked = {"status": 403, "url": "", "contentType": "text/html", "mitigated": "challenge", "text": "<html>Just a moment"}
        with self.assertRaisesRegex(curseforge_sync.SyncError, "HTTP 403, cf-mitigated: challenge\n<html>Just a moment"):
            curseforge_sync.parse_json_response(blocked, "GET /_api/projects")

    def test_changed_endpoint_shape_names_the_missing_field(self) -> None:
        site = FakeCurseForge()
        del site.page["project"]["summary"]
        with self.assertRaisesRegex(curseforge_sync.EndpointShapeError, "missing summary"):
            self.run_command(site, str(make_repo(self.tmp / "mod")), "--dry-run")

    def test_a_slug_held_by_another_project_stops_the_command(self) -> None:
        site = FakeCurseForge()
        repo = make_repo(self.tmp / "mod")
        properties = repo / "gradle.properties"
        properties.write_text(properties.read_text().replace("project_slug=sample-mod", "project_slug=other-mod"))
        with self.assertRaisesRegex(curseforge_sync.SyncError, "123456, 654321 use the slug"):
            self.run_command(site, str(repo))
        site.projects = [project for project in site.projects if project["id"] == 654321]
        with self.assertRaisesRegex(curseforge_sync.SyncError, "projects 654321 use the slug other-mod"):
            self.run_command(site, str(repo))
        site.projects = [{**site.projects[0], "id": 123456, "name": "Original Mod", "slug": "other-mod"}]
        config = repo / ".modrinth/project.json"
        config.write_text(config.read_text().replace('"title": "Sample Mod"', '"title": "Other Mod"'))
        with self.assertRaisesRegex(curseforge_sync.SyncError, "projects 123456 use the slug other-mod"):
            self.run_command(site, str(repo))
        self.assertEqual(site.writes, [])

    def test_old_pictures_are_deleted_only_when_asked_and_after_the_new_ones_are_up(self) -> None:
        site = FakeCurseForge()
        repo = str(make_repo(self.tmp / "mod"))
        self.run_command(site, repo, "--only", "gallery")
        self.assertEqual([item["title"] for item in site.page["gallery"]], ["old.png", "pic.png"])
        text = self.run_command(site, repo, "--only", "gallery", "--delete-old-pictures")
        self.assertEqual([item["title"] for item in site.page["gallery"]], ["pic.png"])
        self.assertIn("Deleted old pictures: old.png (77)", text)
        self.assertEqual([write[0] for write in site.writes], ["POST", "DELETE"])

    def test_one_command_uploads_and_then_deletes(self) -> None:
        site = FakeCurseForge()
        self.run_command(site, str(make_repo(self.tmp / "mod")), "--only", "gallery", "--delete-old-pictures")
        self.assertEqual([item["title"] for item in site.page["gallery"]], ["pic.png"])
        self.assertEqual([write[0] for write in site.writes], ["POST", "DELETE"])

    def test_a_dry_run_never_deletes(self) -> None:
        site = FakeCurseForge()
        self.run_command(site, str(make_repo(self.tmp / "mod")), "--dry-run", "--delete-old-pictures")
        self.assertEqual(site.writes, [])

    def test_nothing_is_deleted_while_the_page_lacks_a_picture_of_the_repo(self) -> None:
        site = FakeCurseForge()
        desired = curseforge_sync.desired_project_from_repo(make_repo(self.tmp / "mod"))
        with mock.patch.object(curseforge_sync, "fetch_public_bytes", lambda url: site.images[url]):
            with self.assertRaisesRegex(curseforge_sync.SyncError, "Nothing deleted, .*add pic.png"):
                curseforge_sync.delete_old_pictures(curseforge_sync.CurseForgeClient(site), 123456, desired)
        self.assertEqual(site.writes, [])

    def test_a_refused_or_ineffective_delete_fails(self) -> None:
        for success, message in ((False, "refused to delete gallery image old.png"), (True, "lists the pictures .77")):
            with self.subTest(message):
                site = FakeCurseForge()
                original = site.request
                site.request = lambda method, path: (
                    site.answer({"success": success}) if method == "DELETE" else original(method, path)
                )
                with self.assertRaisesRegex(curseforge_sync.SyncError, message):
                    self.run_command(
                        site, str(make_repo(self.tmp / str(success))), "--only", "gallery", "--delete-old-pictures"
                    )

    def test_deleting_needs_the_gallery_among_the_fields(self) -> None:
        with mock.patch("sys.stderr", io.StringIO()) as stderr, self.assertRaises(SystemExit):
            curseforge_sync.parse_args(["mod", "--only", "summary", "--delete-old-pictures"])
        self.assertIn("needs gallery in --only", stderr.getvalue())

    def test_a_repo_without_pictures_never_empties_the_page(self) -> None:
        site = FakeCurseForge()
        config = self.tmp / "config.json"
        write(config, '{"gallery": []}')
        with self.assertRaisesRegex(curseforge_sync.SyncError, "would empty the page"):
            self.run_command(
                site, str(make_repo(self.tmp / "mod")), "--only", "gallery", "--delete-old-pictures",
                "--curseforge-config", str(config),
            )
        self.assertEqual([item["title"] for item in site.page["gallery"]], ["old.png"])

    def test_two_live_copies_of_an_image_are_never_guessed_between(self) -> None:
        site = FakeCurseForge()
        repo = make_repo(self.tmp / "mod")
        url = "https://media.forgecdn.net/attachments/0/0/pic-png.jpg"
        site.images[url] = (repo / "gallery/pic.png").read_bytes()
        first = {**site.page["gallery"][0], "url": url}
        site.page["gallery"] = [first, {**first, "id": 78, "title": "second.png"}]
        with self.assertRaisesRegex(curseforge_sync.SyncError, "several copies of pic.png"):
            self.run_command(site, str(repo), "--only", "gallery")
        self.assertEqual(site.writes, [])
        self.run_command(site, str(repo), "--only", "summary")
        self.assertEqual(site.page["project"]["summary"], "Sorts samples")

    def test_an_error_never_prints_a_cookie_the_server_repeats(self) -> None:
        session = mock.Mock()
        session.request.return_value = FakeCurseForge.answer("reflected abc" + " " * (curseforge_sync.ERROR_MAX_CHARS - 80) + "abc", 500)
        session.redact = lambda text: text.replace("abc", "[cookie]")
        stderr = io.StringIO()
        with mock.patch.object(curseforge_sync, "ChromeSession", return_value=session), mock.patch("sys.stderr", stderr):
            self.assertEqual(curseforge_sync.main(["--export-json"]), 1)
        self.assertIn("reflected [cookie]", stderr.getvalue())
        self.assertNotIn("abc", stderr.getvalue())

    def test_a_similar_image_with_another_file_name_is_uploaded_not_retitled(self) -> None:
        site = FakeCurseForge()
        repo = make_repo(self.tmp / "mod")
        site.images[site.page["gallery"][0]["url"]] = (repo / "gallery/pic.png").read_bytes()
        self.run_command(site, str(repo), "--only", "gallery")
        self.assertEqual([item["title"] for item in site.page["gallery"]], ["old.png", "pic.png"])

    def test_a_description_save_that_resets_another_setting_fails(self) -> None:
        for change, message in (
            (lambda page: page["project"].update(unlisted=False), "unlisted: has false, was true"),
            (lambda page: page["gallery"][0].update(title="reset"), "gallery image 77: has"),
            (lambda page: page["gallery"][0].update(isFeatured=True), "gallery image 77: .*isFeatured"),
            (lambda page: page["gallery"][0].update(url="https://media.forgecdn.net/avatars/0/0/sample.png"), "gallery image 77: .*url"),
        ):
            with self.subTest(message):
                site = FakeCurseForge()
                original = site.json_request

                def save(method: str, path: str, value: dict) -> dict:
                    change(site.page)
                    return original(method, path, value)

                site.json_request = save
                with self.assertRaisesRegex(curseforge_sync.SyncError, message):
                    self.run_command(site, str(make_repo(self.tmp / str(abs(hash(message))))), "--only", "description")

    def gallery_repo(self, *names: str) -> Path:
        repo = make_repo(self.tmp / "mod")
        readme = repo / "README.md"
        readme.write_text(readme.read_text().replace("gallery/pic.png", f"gallery/{names[0]}"))
        (repo / "gallery/pic.png").unlink()
        for index, name in enumerate(names):
            write(repo / "gallery" / name, png_bytes(8, 8, (40 * index, 255 - 40 * index, 7, 255)))
        return repo

    def test_the_file_order_is_the_order_on_the_page(self) -> None:
        site = FakeCurseForge()
        site.page["gallery"] = []
        repo = self.gallery_repo("10-last.png", "02-second.png", "01-first.png")
        self.run_command(site, str(repo), "--only", "gallery")
        self.assertEqual([item["title"] for item in site.page["gallery"]], ["01-first.png", "02-second.png", "10-last.png"])

    def test_a_picture_that_would_land_after_a_later_one_is_refused_before_any_write(self) -> None:
        site = FakeCurseForge()
        site.page["gallery"] = []
        repo = self.gallery_repo("01-first.png", "03-third.png")
        self.run_command(site, str(repo), "--only", "gallery")
        writes = len(site.writes)
        write(repo / "gallery/04-fourth.png", png_bytes(8, 8, (9, 9, 200, 255)))
        self.run_command(site, str(repo), "--only", "gallery")
        self.assertGreater(len(site.writes), writes)
        writes = len(site.writes)
        write(repo / "gallery/02-second.png", png_bytes(8, 8, (200, 9, 9, 255)))
        self.assertIn("wrong order", self.run_command(site, str(repo), "--dry-run"))
        with self.assertRaisesRegex(curseforge_sync.SyncError, "remove 03-third.png, 04-fourth.png on the site"):
            self.run_command(site, str(repo), "--only", "gallery")
        self.assertEqual(len(site.writes), writes)

    def test_pictures_already_in_the_wrong_order_are_refused(self) -> None:
        site = FakeCurseForge()
        site.page["gallery"] = []
        repo = self.gallery_repo("01-first.png", "02-second.png")
        self.run_command(site, str(repo), "--only", "gallery")
        site.page["gallery"].reverse()
        with self.assertRaisesRegex(curseforge_sync.SyncError, "remove 02-second.png on the site"):
            self.run_command(site, str(repo), "--only", "gallery")

    def test_a_changed_caption_edits_the_image_instead_of_uploading_it_again(self) -> None:
        site = FakeCurseForge()
        config = {"gallery": [{"path": "gallery/pic.png", "title": "New title", "description": "New text"}]}
        repo = make_repo(self.tmp / "mod", curseforge_config=config)
        site.page["gallery"][0]["url"] = "https://media.forgecdn.net/attachments/0/0/pic-png.jpg"
        site.images[site.page["gallery"][0]["url"]] = (repo / "gallery/pic.png").read_bytes()
        self.run_command(site, str(repo), "--only", "gallery")
        ((method, path, value),) = site.writes
        self.assertEqual((method, path, value["id"], value["title"]), ("PUT", "/_api/image-attachments/123456", 77, "New title"))

    def test_a_save_that_changes_the_licence_fails(self) -> None:
        site = FakeCurseForge()
        original = site.json_request

        def save(method: str, path: str, value: dict) -> dict:
            site.page["license"]["allowDistribution"] = False
            return original(method, path, value)

        site.json_request = save
        with self.assertRaisesRegex(curseforge_sync.SyncError, "allow_distribution: has false, was true"):
            self.run_command(site, str(make_repo(self.tmp / "mod")), "--only", "summary")

    def test_creation_fails_when_a_sent_setting_was_not_kept(self) -> None:
        site = FakeCurseForge(projects=[])
        site.page["license"]["licenseId"] = 1
        with self.assertRaisesRegex(curseforge_sync.SyncError, "was created with"):
            self.run_command(site, str(make_repo(self.tmp / "mod")), "--create")

    def test_distribution_must_be_a_boolean(self) -> None:
        repo = make_repo(self.tmp / "mod", curseforge_config={"allow_distribution": "false"})
        with self.assertRaisesRegex(curseforge_sync.SyncError, "true or false"):
            curseforge_sync.desired_project_from_repo(repo)

    def test_find_project_id_by_id_slug_and_normalized_name(self) -> None:
        projects = recorded_live()["projects"]
        desired = curseforge_sync.desired_project_from_repo(make_repo(self.tmp / "mod"))
        self.assertEqual(curseforge_sync.find_project_id(projects, desired), 123456)
        desired.project_id = 654321
        self.assertEqual(curseforge_sync.find_project_id(projects, desired), 654321)
        desired.project_id = None
        desired.name = "Unrelated"
        self.assertIsNone(curseforge_sync.find_project_id(projects, desired))

    def test_avatar_upload_limit_and_png_validation(self) -> None:
        with self.assertRaisesRegex(curseforge_sync.SyncError, "not a PNG"):
            curseforge_sync.validate_avatar_upload(b"not a png", Path("icon.png"))
        big = png_bytes(400, 400, (255, 0, 0, 255)) + b"\x00" * 102401
        with self.assertRaisesRegex(curseforge_sync.SyncError, "102400"):
            curseforge_sync.validate_avatar_upload(big, Path("icon.png"))


@unittest.skipUnless(shutil.which("openssl"), "openssl encrypts the made-up cookies")
class ChromeSessionTest(unittest.TestCase):
    PASSWORD = b"made-up-wallet-password"

    def setUp(self) -> None:
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.profile = Path(temporary.name)
        wallet = self.profile / "bin/kwallet-query"
        write(wallet, f"#!/bin/sh\necho {self.PASSWORD.decode()}\n")
        wallet.chmod(0o755)
        patch = mock.patch.dict(os.environ, {"PATH": f"{wallet.parent}:{os.environ['PATH']}"})
        patch.start()
        self.addCleanup(patch.stop)

    def database(self, rows: list[tuple[str, str, bytes]], password: bytes = PASSWORD) -> None:
        key = hashlib.pbkdf2_hmac("sha1", password, b"saltysalt", 1, 16)
        connection = sqlite3.connect(self.profile / "Cookies")
        connection.execute("CREATE TABLE meta (key TEXT, value TEXT)")
        connection.execute("INSERT INTO meta VALUES ('version', '24')")
        connection.execute(
            "CREATE TABLE cookies (host_key TEXT, name TEXT, path TEXT, encrypted_value BLOB, "
            "top_frame_site_key TEXT, has_expires INTEGER, expires_utc INTEGER)"
        )
        for host, name, value in rows:
            encrypted = subprocess.run(
                ["openssl", "enc", "-aes-128-cbc", "-K", key.hex(), "-iv", "20" * 16],
                input=hashlib.sha256(host.encode()).digest() + value, capture_output=True, check=True,
            ).stdout
            connection.execute("INSERT INTO cookies VALUES (?, ?, '/', ?, '', 0, 0)", (host, name, b"v11" + encrypted))
        connection.commit()
        connection.close()

    def test_sends_only_curseforge_cookies_and_does_not_follow_a_redirect(self) -> None:
        seen: list[tuple[str, str | None]] = []

        class Handler(http.server.BaseHTTPRequestHandler):
            def do_GET(self) -> None:
                seen.append((self.path, self.headers["Cookie"]))
                self.send_response(302)
                self.send_header("Location", "/elsewhere")
                self.end_headers()

            def log_message(self, *_args: object) -> None:
                pass

        server = http.server.HTTPServer(("127.0.0.1", 0), Handler)
        self.addCleanup(server.server_close)
        threading.Thread(target=server.serve_forever, daemon=True).start()
        self.addCleanup(server.shutdown)
        self.database(
            [(".curseforge.com", "a", b"one"), ("authors.curseforge.com", "b", b"long-enough-secret"),
             ("sso.curseforge.com", "c", b"three"), (".example.com", "d", b"four")]
        )
        with mock.patch.object(curseforge_session, "AUTHOR_ORIGIN", f"http://127.0.0.1:{server.server_port}"):
            session = curseforge_session.ChromeSession(self.profile)
            result = session.request("GET", "/_api/projects")
        self.assertEqual(session.redact("sent long-enough-secret and one"), "sent [cookie] and [cookie]")
        self.assertEqual(seen, [("/_api/projects", "a=one; b=long-enough-secret")])
        self.assertEqual((result["status"], result["url"]), (302, "/elsewhere"))

    def test_errors_never_contain_the_cookie(self) -> None:
        for rows, password, expected in (
            ([(".curseforge.com", "a", b"bad\nvalue")], self.PASSWORD, "not allowed in a header"),
            ([(".curseforge.com", "a", b"hidden")], b"another password", "does not decrypt"),
            ([], self.PASSWORD, "Not signed in"),
        ):
            with self.subTest(expected):
                (self.profile / "Cookies").unlink(missing_ok=True)
                self.database(rows, password)
                with self.assertRaisesRegex(curseforge_sync.SyncError, expected) as context:
                    curseforge_session.ChromeSession(self.profile)
                self.assertNotRegex(str(context.exception), "value|hidden|password")


if __name__ == "__main__":
    unittest.main()
