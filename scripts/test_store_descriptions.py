from __future__ import annotations

import base64
import contextlib
import io
import json
import subprocess
import sys
import tempfile
import unittest
from datetime import date, timedelta
from pathlib import Path
from unittest import mock

sys.path.insert(0, str(Path(__file__).resolve().parent))

import curseforge_sync
import github_fleet
import store_descriptions
from curseforge_sync import SyncError
from test_curseforge_sync import FakeCurseForge, recorded_live

README = "# Sample\n\n[Guide](docs/guide.md)\n"
WANTED = "# Sample\n\n[Guide](https://github.com/brainage04/Sample/blob/HEAD/docs/guide.md)\n"
SLUG = "sample-mod"
SOURCE = "https://github.com/brainage04/Sample"
NEW, APPROVED = 1, 4


class FakeModrinth(store_descriptions.Modrinth):
    """Modrinth at its HTTP boundary."""

    def __init__(self, status: str = "draft", source: str | None = SOURCE) -> None:
        super().__init__("token")
        self.pages = [{"slug": SLUG, "status": status, "body": "Old", "source_url": source}]
        self.drops_saves = False
        self.refuses = False

    @property
    def body(self) -> str:
        return self.pages[0]["body"]

    def request(self, method: str, path: str, body: dict | None = None) -> object:
        if self.refuses:
            raise SyncError("Modrinth answered 429")
        if path == "/user/brainage04/projects":
            return [dict(page) for page in self.pages]
        assert path == f"/project/{SLUG}"
        if method == "PATCH" and not self.drops_saves:
            self.pages[0] |= body or {}
        return dict(self.pages[0])


class FakeAuthorSite(FakeCurseForge):
    def __init__(self, status: int = NEW, slug: str = SLUG, source: str | None = SOURCE, files: tuple = ()) -> None:
        super().__init__(projects=[{**recorded_live()["projects"][0], "id": 123456, "slug": slug}])
        self.page["project"]["status"] = status
        self.page["source"]["sourceHostUrl"] = source
        self.files = list(files)

    def request(self, method: str, path: str) -> dict:
        return self.answer(self.files) if path.startswith("/_api/project-files?") else super().request(method, path)


class StoreDescriptionsTest(unittest.TestCase):
    def setUp(self) -> None:
        temporary = tempfile.TemporaryDirectory()
        self.addCleanup(temporary.cleanup)
        self.origin = Path(temporary.name) / "Sample"
        (self.origin / "docs").mkdir(parents=True)
        (self.origin / "docs/guide.md").write_text("Guide")
        (self.origin / "README.md").write_text(README)
        subprocess.run(["git", "init", "--quiet", str(self.origin)], check=True)
        self.commit("Readme")
        self.is_public = True
        self.release_error: str | None = None
        environment = {
            "GIT_CONFIG_COUNT": "1",
            "GIT_CONFIG_KEY_0": f"url.{self.origin.as_uri()}.insteadOf",
            "GIT_CONFIG_VALUE_0": "https://github.com/brainage04/Sample.git",
        }
        for patch in (
            mock.patch.dict("os.environ", environment),
            mock.patch.object(github_fleet, "github", self.github),
            mock.patch.object(store_descriptions, "REREAD_DEADLINE_SECONDS", 0),
        ):
            patch.start()
            self.addCleanup(patch.stop)

    def commit(self, message: str) -> None:
        git = ["git", "-C", str(self.origin), "-c", "user.name=t", "-c", "user.email=t@example.com"]
        subprocess.run([*git, "add", "--all"], check=True)
        subprocess.run([*git, "commit", "--quiet", "--message", message], check=True)

    def github(self, *arguments: str) -> str:
        """The GitHub command at its process boundary, for an account with one repo."""
        if arguments[0] == "repo":
            wants_public = arguments[arguments.index("--visibility") + 1] == "public" if "--visibility" in arguments else False
            return json.dumps([{"name": "Sample"}] if self.is_public or not wants_public else [])
        if arguments == ("api", "repos/brainage04/Sample/releases/latest"):
            if self.release_error:
                raise github_fleet.GitHubError(self.release_error)
            return json.dumps({"tag_name": "v1.0.0"})
        self.assertEqual(arguments, ("api", "repos/brainage04/Sample/contents/gradle.properties"))
        return json.dumps({"content": base64.b64encode(f"project_slug={SLUG}\n".encode()).decode()})

    def run_sync(self, modrinth: FakeModrinth, site: FakeAuthorSite, *argv: str) -> tuple[list[str], str]:
        out = io.StringIO()
        with contextlib.redirect_stdout(out):
            problems = store_descriptions.run(
                store_descriptions.parse_args(list(argv)), modrinth, lambda: curseforge_sync.CurseForgeClient(site)
            )
        return problems, out.getvalue()

    def assert_untouched(self, modrinth: FakeModrinth, site: FakeAuthorSite) -> None:
        self.assertEqual((modrinth.body, site.writes), ("Old", []))

    def test_drafts_get_the_readme_with_absolute_links_and_a_second_run_writes_nothing(self) -> None:
        modrinth, site = FakeModrinth(), FakeAuthorSite()
        self.assertEqual(self.run_sync(modrinth, site)[0], [])
        self.assertEqual(modrinth.body, WANTED)
        self.assertEqual(site.page["description"], {"Description": WANTED, "DescriptionType": 5})
        self.assertEqual([list(body) for _method, _path, body in site.writes], [["description"]])
        self.assertEqual(self.run_sync(modrinth, site), ([], "Checked 1 mods\n"))
        self.assertEqual(len(site.writes), 1)

    def test_a_dry_run_writes_nothing(self) -> None:
        modrinth, site = FakeModrinth(), FakeAuthorSite()
        self.assertIn("Sample: CurseForge would be updated", self.run_sync(modrinth, site, "--dry-run")[1])
        self.assert_untouched(modrinth, site)

    def test_a_page_others_can_see_keeps_its_text_and_shows_the_difference_until_it_is_named(self) -> None:
        for status, site, shown in (
            ("processing", FakeAuthorSite(files=({"id": 1},)), "in review"),
            ("approved", FakeAuthorSite(APPROVED), "approved"),
        ):
            modrinth = FakeModrinth(status)
            site.page["description"] = {"Description": '<h1>Sample</h1><p>A &lt;b&gt; <a href="https://old">x</a></p>', "DescriptionType": 1}
            problems, text = self.run_sync(modrinth, site)
            self.assertEqual(problems, [])
            self.assertIn(f"Sample: Modrinth is {status}, so this difference is not written", text)
            self.assertIn(f"Sample: CurseForge is {shown}, so this difference is not written", text)
            for line in ("-Old", "-A <b> (https://old) x", "+[Guide](https://github.com/brainage04/Sample/blob/HEAD/docs/guide.md)"):
                self.assertIn(f"    {line}\n", text)
            self.assert_untouched(modrinth, site)
        self.run_sync(modrinth, site, "--published", "Sample")
        self.assertEqual((modrinth.body, site.page["description"]["Description"]), (WANTED, WANTED))

    def test_a_difference_in_formatting_alone_is_shown_too(self) -> None:
        site = FakeAuthorSite(APPROVED)
        (self.origin / "README.md").write_text("# Sample\n\nUse `/a <b>`\n")
        self.commit("Add a command")
        site.page["description"] = {"Description": "<p><b>rendered</b></p>", "DescriptionType": 1}
        text = self.run_sync(FakeModrinth(), site)[1]
        self.assertIn("    -'<p><b>rendered</b></p>'\n    +'<p>rendered</p>'\n", text)
        site.page["description"] = {"Description": "<p>rendered</p>", "DescriptionType": 5}
        self.assertIn("    -<p>rendered</p>\n    +rendered\n", self.run_sync(FakeModrinth(), site)[1])
        modrinth = FakeModrinth("approved")
        modrinth.pages[0]["body"] = "# Sample\n\nUse `/a <b>`"
        self.assertIn("    -'Use `/a <b>`'\n    +'Use `/a <b>`\\n'\n", self.run_sync(modrinth, site)[1])

    def test_a_misspelled_published_repo_stops_before_any_write(self) -> None:
        modrinth, site = FakeModrinth(), FakeAuthorSite()
        with self.assertRaisesRegex(SyncError, "called Smaple"):
            self.run_sync(modrinth, site, "--published", "Smaple")
        self.assert_untouched(modrinth, site)

    def test_a_private_repo_is_left_out(self) -> None:
        self.is_public = False
        modrinth, site = FakeModrinth(), FakeAuthorSite()
        self.assertEqual(self.run_sync(modrinth, site), ([], "Checked 0 mods\n"))
        self.assert_untouched(modrinth, site)

    def test_a_clone_url_is_the_repo_too(self) -> None:
        modrinth, site = FakeModrinth(source=SOURCE + ".git"), FakeAuthorSite(source=SOURCE + "/")
        self.assertEqual(self.run_sync(modrinth, site)[0], [])
        self.assertEqual((modrinth.body, site.page["description"]["Description"]), (WANTED, WANTED))

    def test_a_page_of_another_repo_with_the_same_slug_is_never_written(self) -> None:
        for source in ("https://github.com/brainage04/Other", "https://github.com/somebody/Sample", None):
            modrinth, site = FakeModrinth(source=source), FakeAuthorSite(source=source)
            problems, _text = self.run_sync(modrinth, site, "--published", "Sample")
            self.assertEqual(
                problems,
                [f"Sample: the {store} page {SLUG} links to another source" for store in ("Modrinth", "CurseForge")],
            )
            self.assert_untouched(modrinth, site)

    def test_a_page_on_one_store_is_written_and_the_missing_one_is_named(self) -> None:
        modrinth, site = FakeModrinth(), FakeAuthorSite()
        modrinth.pages = []
        self.assertEqual(self.run_sync(modrinth, site)[0], ["Sample: no page on Modrinth"])
        self.assertEqual(site.page["description"]["Description"], WANTED)
        modrinth, site = FakeModrinth(), FakeAuthorSite(slug="other")
        self.assertEqual(self.run_sync(modrinth, site)[0], ["Sample: no page on CurseForge"])
        self.assertEqual(modrinth.body, WANTED)
        modrinth.pages = []
        problems = ["Sample: no page on Modrinth", "Sample: no page on CurseForge"]
        self.assertEqual(self.run_sync(modrinth, site)[0], problems)

    def test_a_mod_without_a_release_is_named_once_a_day_and_is_no_problem(self) -> None:
        self.release_error = "gh: Not Found (HTTP 404)"
        modrinth, site = FakeModrinth(), FakeAuthorSite(slug="other")
        modrinth.pages = []
        named = "Sample: no page on Modrinth or CurseForge yet, and no release\nChecked 1 mods\n"
        for _ in range(2):
            self.assertEqual(self.run_sync(modrinth, site), ([], named))
        with tempfile.TemporaryDirectory() as folder, mock.patch.dict("os.environ", STATE_DIRECTORY=folder):
            self.assertEqual(self.run_sync(modrinth, site, "--dry-run"), ([], named))
            self.assertEqual(self.run_sync(modrinth, site), ([], named))
            self.assertEqual(self.run_sync(modrinth, site), ([], "Checked 1 mods\n"))
            with mock.patch.object(store_descriptions, "date", wraps=date) as clock:
                clock.today.return_value = date.today() + timedelta(days=1)
                self.assertEqual(self.run_sync(modrinth, site), ([], named))
        self.release_error = "HTTP 503"
        problems, text = self.run_sync(modrinth, site)
        self.assertEqual((problems, text), (["brainage04/Sample's releases can't be read: HTTP 503"], "Checked 1 mods\n"))

    def test_a_store_that_refuses_does_not_stop_the_other(self) -> None:
        modrinth, site = FakeModrinth(), FakeAuthorSite()
        modrinth.refuses = True
        self.assertEqual(self.run_sync(modrinth, site)[0], ["Modrinth stopped: Modrinth answered 429"])
        self.assertEqual(site.page["description"]["Description"], WANTED)

    def test_a_broken_readme_link_is_named_and_nothing_is_written(self) -> None:
        (self.origin / "docs/guide.md").rename(self.origin / "docs/other.md")
        self.commit("Break the link")
        modrinth, site = FakeModrinth(), FakeAuthorSite()
        self.assertEqual(
            self.run_sync(modrinth, site)[0],
            ["Sample: README link points to a path that does not exist: docs/guide.md"],
        )
        self.assert_untouched(modrinth, site)

    def test_a_save_that_does_not_stick_or_resets_another_setting_is_a_problem(self) -> None:
        modrinth, site = FakeModrinth(), FakeAuthorSite()
        modrinth.drops_saves = True
        original = site.json_request

        def save(method: str, path: str, value: dict) -> dict:
            site.page["project"].update(unlisted=False)
            return original(method, path, value)

        site.json_request = save
        self.assertEqual(
            self.run_sync(modrinth, site)[0],
            [
                "Sample: Modrinth still shows the old description after the save",
                "Sample: CurseForge after the save: unlisted: has false, was true",
            ],
        )

    def test_a_curseforge_save_that_is_dropped_is_a_problem(self) -> None:
        site = FakeAuthorSite()
        site.json_request = lambda _method, _path, value: site.answer({key: {"isSaved": True} for key in value})
        (problem,) = self.run_sync(FakeModrinth(), site)[0]
        self.assertRegex(problem, "^Sample: CurseForge after the save: description: has ")

    def test_a_page_that_can_not_be_read_again_does_not_hide_a_dropped_save(self) -> None:
        site = FakeAuthorSite()
        client = curseforge_sync.CurseForgeClient(site)
        live = client.load_project(123456)
        sent = {"description": {"description": "new", "descriptionType": live.description_type}}
        answers = [SyncError("HTTP 503"), live]
        sync = store_descriptions.Sync(dry_run=False, published=set())
        with mock.patch.object(client, "load_project", side_effect=answers):
            sync.await_saves(client, [("First", live, sent), ("Second", live, sent)])
        first, second = sync.problems
        self.assertEqual(first, "First: CurseForge after the save: can't be read again: HTTP 503")
        self.assertRegex(second, "^Second: CurseForge after the save: description: has ")


if __name__ == "__main__":
    unittest.main()
