from __future__ import annotations

import contextlib
import io
import json
import subprocess
import sys
import tempfile
import unittest
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))

import curseforge_sync
import store_descriptions
from curseforge_sync import SyncError
from test_curseforge_sync import FakeCurseForge, recorded_live

README = "# Sample\n\n[Guide](docs/guide.md)\n"
WANTED = "# Sample\n\n[Guide](https://github.com/brainage04/Sample/blob/HEAD/docs/guide.md)\n"
SLUG = "sample-mod"
DRAFT, APPROVED = 1, 4


class FakeModrinth(store_descriptions.Modrinth):
    """Modrinth at its HTTP boundary."""

    def __init__(self, status: str = "draft", source: str = "https://github.com/brainage04/Sample") -> None:
        super().__init__("token")
        self.page = {"slug": SLUG, "status": status, "body": "Old", "source_url": source}
        self.drops_saves = False

    def request(self, method: str, path: str, body: dict | None = None) -> object:
        if method == "PATCH":
            assert path == f"/project/{SLUG}" and body is not None
            if not self.drops_saves:
                self.page |= body
            return None
        return dict(self.page) if path == f"/project/{SLUG}" else [dict(self.page)]


def curseforge(status: int = DRAFT, slug: str = SLUG) -> FakeCurseForge:
    projects = recorded_live()["projects"]
    site = FakeCurseForge(projects=[{**projects[0], "id": 123456, "slug": slug}])
    site.page["project"]["status"] = status
    return site


class StoreDescriptionsTest(unittest.TestCase):
    def setUp(self) -> None:
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.origin = Path(temporary.name) / "Sample"
        (self.origin / "docs").mkdir(parents=True)
        (self.origin / "docs/guide.md").write_text("Guide")
        (self.origin / "README.md").write_text(README)
        git = ["git", "-C", str(self.origin), "-c", "user.name=t", "-c", "user.email=t@example.com"]
        for command in (["init", "--quiet"], ["add", "."], ["commit", "--quiet", "--message", "Readme"]):
            subprocess.run([*git, *command], check=True)
        self.public = ["Sample"]
        environment = {
            "GIT_CONFIG_COUNT": "1",
            "GIT_CONFIG_KEY_0": f"url.{self.origin.as_uri()}.insteadOf",
            "GIT_CONFIG_VALUE_0": "https://github.com/brainage04/Sample.git",
        }
        for patch in (
            mock.patch.dict("os.environ", environment),
            mock.patch.object(
                store_descriptions, "github", lambda *_: json.dumps([{"name": name} for name in self.public])
            ),
            mock.patch.object(store_descriptions, "REREAD_DEADLINE_SECONDS", 0),
        ):
            patch.start()
            self.addCleanup(patch.stop)

    def run_sync(self, modrinth: FakeModrinth, site: FakeCurseForge, *argv: str) -> tuple[int, str, str]:
        out, err = io.StringIO(), io.StringIO()
        with contextlib.redirect_stdout(out), contextlib.redirect_stderr(err):
            code = store_descriptions.run(
                store_descriptions.parse_args(list(argv)), modrinth, curseforge_sync.CurseForgeClient(site)
            )
        return code, out.getvalue(), err.getvalue()

    def test_drafts_get_the_readme_with_absolute_links_and_a_second_run_writes_nothing(self) -> None:
        modrinth, site = FakeModrinth(), curseforge()
        self.assertEqual(self.run_sync(modrinth, site)[0], 0)
        self.assertEqual(modrinth.page["body"], WANTED)
        self.assertEqual(site.page["description"], {"Description": WANTED, "DescriptionType": 5})
        self.assertEqual([list(body) for _method, _path, body in site.writes], [["description"]])
        self.assertEqual(self.run_sync(modrinth, site)[1], "Checked 1 mods\n")
        self.assertEqual(len(site.writes), 1)

    def test_a_dry_run_writes_nothing(self) -> None:
        modrinth, site = FakeModrinth(), curseforge()
        self.assertIn("Sample: CurseForge would be updated", self.run_sync(modrinth, site, "--dry-run")[1])
        self.assertEqual((modrinth.page["body"], site.writes), ("Old", []))

    def test_a_page_others_can_see_is_only_reported_until_it_is_named(self) -> None:
        for status in ("processing", "approved"):
            modrinth, site = FakeModrinth(status), curseforge(APPROVED)
            text = self.run_sync(modrinth, site)[1]
            self.assertIn(f"Modrinth differs from the README, not written because the page is {status}", text)
            self.assertIn("CurseForge differs from the README, not written because the page is approved", text)
            self.assertEqual((modrinth.page["body"], site.writes), ("Old", []))
        self.run_sync(modrinth, site, "--published", "Sample")
        self.assertEqual((modrinth.page["body"], site.page["description"]["Description"]), (WANTED, WANTED))

    def test_a_misspelled_published_repo_stops_before_any_write(self) -> None:
        modrinth, site = FakeModrinth(), curseforge()
        with self.assertRaisesRegex(SyncError, "called Smaple"):
            self.run_sync(modrinth, site, "--published", "Smaple")
        self.assertEqual((modrinth.page["body"], site.writes), ("Old", []))

    def test_a_private_repo_is_left_out(self) -> None:
        self.public = []
        modrinth, site = FakeModrinth(), curseforge()
        self.assertEqual(self.run_sync(modrinth, site)[:2], (0, "Checked 0 mods\n"))
        self.assertEqual((modrinth.page["body"], site.writes), ("Old", []))

    def test_a_broken_readme_link_or_a_missing_page_fails_the_run(self) -> None:
        code, _out, err = self.run_sync(FakeModrinth(), curseforge(slug="other"))
        self.assertEqual((code, err), (1, f"Sample: CurseForge has no page with the slug {SLUG}\n"))
        code, _out, err = self.run_sync(FakeModrinth(source="https://github.com/somebody/Sample"), curseforge())
        self.assertEqual((code, err), (1, f"{SLUG}: its Modrinth page names no repo of brainage04 as its source\n"))
        (self.origin / "docs/guide.md").rename(self.origin / "docs/other.md")
        subprocess.run(
            ["git", "-C", str(self.origin), "-c", "user.name=t", "-c", "user.email=t@example.com", "commit", "--quiet",
             "--all", "--message", "Break the link"],
            check=True,
        )
        modrinth = FakeModrinth()
        code, _out, err = self.run_sync(modrinth, curseforge())
        self.assertEqual((code, modrinth.page["body"]), (1, "Old"))
        self.assertIn("Sample: README link points to a path that does not exist: docs/guide.md", err)

    def test_a_save_that_does_not_stick_is_an_error(self) -> None:
        modrinth = FakeModrinth()
        modrinth.drops_saves = True
        with self.assertRaisesRegex(SyncError, "Modrinth still shows the old description"):
            self.run_sync(modrinth, curseforge())
        client = curseforge_sync.CurseForgeClient(curseforge())
        with self.assertRaisesRegex(SyncError, "CurseForge still shows the old description of 123456"):
            store_descriptions.await_descriptions(client, {123456: (WANTED, 5)})


if __name__ == "__main__":
    unittest.main()
