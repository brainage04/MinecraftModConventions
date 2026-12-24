from __future__ import annotations

import base64
import io
import json
import shutil
import subprocess
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest.mock import patch

import conventions_check
import github_fleet
import release_guard

TAGS = ["v3.9.0", "v3.10.0", "v3.8.7", "v3.11.0"]


class ReleaseGuardTest(unittest.TestCase):
    """Replaces only the gh command. A repo without gradle.properties is not a mod."""

    def setUp(self) -> None:
        self.public = {"First": "3.10.0", "Website": None}
        self.private = {"Hidden": "3.10.0"}
        self.text = "3.11.0"
        # What the template's workflow holds at each of its commits. main has the right pin before and after a release.
        call = "    uses: brainage04/MinecraftModConventions/.github/workflows/reusable-publish-github.yml@"
        self.template = {"right": f"{call}v3.11.0\n", "wrong": f"{call}v3.10.0\n", "main": f"{call}v3.11.0\n"}
        self.checkout = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.checkout)
        replaced = patch.object(release_guard, "OWN_CHECKOUT", self.checkout)
        replaced.start()
        self.addCleanup(replaced.stop)
        self.name_template("right")
        # The called workflow's inputs are test_conventions_check.py's business.
        replaced = patch.object(conventions_check, "call_problems", return_value=[])
        replaced.start()
        self.addCleanup(replaced.stop)
        for module in (github_fleet, release_guard):
            replaced = patch.object(module, "github", self.github)
            replaced.start()
            self.addCleanup(replaced.stop)

    def github(self, *arguments: str) -> str:
        path = arguments[1]
        if arguments[0] == "repo":
            names = self.public if "public" in arguments else self.public | self.private
            return json.dumps([{"name": name} for name in names])
        if "/git/ref/tags/" in path:
            return json.dumps({"object": {"type": "tag", "sha": "1"}})
        if "/git/tags/" in path:
            return json.dumps({"message": self.text})
        if "matching-refs" in path:
            return json.dumps([{"ref": f"refs/tags/{tag}"} for tag in TAGS])
        if path.startswith(f"repos/{release_guard.TEMPLATE}/contents/.github/workflows/"):
            jobs = "jobs:\n  build:\n" + self.template[path.partition("?ref=")[2] or "main"]
            return json.dumps({"content": base64.b64encode(jobs.encode()).decode()})
        version = (self.public | self.private)[path.split("/")[2]]
        if version is None:
            raise github_fleet.GitHubError("gh: Not Found (HTTP 404)")
        if version == "unreadable":
            raise github_fleet.GitHubError("gh: Server Error (HTTP 502)")
        content = base64.b64encode(f"minecraftmodconventions_version={version}\n".encode()).decode()
        return json.dumps({"content": content})

    def name_template(self, commit: str, folder: Path | None = None) -> None:
        path = (folder or self.checkout) / release_guard.TEMPLATE_REF
        path.parent.mkdir(exist_ok=True)
        path.write_text(f"{commit}\n")

    def run_guard(self, *arguments: str) -> tuple[int, str]:
        output = io.StringIO()
        with redirect_stdout(output), redirect_stderr(output):
            return release_guard.main(["v3.11.0", *arguments]), output.getvalue()

    def test_the_version_before_is_compared_by_number(self) -> None:
        self.assertEqual(release_guard.version_before("v3.11.0", TAGS), "3.10.0")

    def test_the_workflow_checks_public_mods_and_names_no_private_one(self) -> None:
        self.private["Hidden"] = "3.7.1"
        code, output = self.run_guard()
        self.assertEqual(code, 0)
        self.assertNotIn("Hidden", output)
        self.public["First"] = "3.9.0"
        code, output = self.run_guard()
        self.assertEqual(code, 1)
        self.assertIn("First is on 3.9.0, not 3.10.0", output)

    def test_only_a_rerun_of_the_workflow_accepts_a_mod_that_moved(self) -> None:
        self.public["First"] = "3.11.0"
        with patch.dict("os.environ", {"GITHUB_RUN_ATTEMPT": "1"}):
            self.assertEqual(self.run_guard()[0], 1)
        with patch.dict("os.environ", {"GITHUB_RUN_ATTEMPT": "2"}):
            self.assertEqual(self.run_guard()[0], 0)

    def test_a_template_that_pins_another_version_stops_the_release_whatever_the_notes_say(self) -> None:
        self.name_template("wrong")
        self.text = "Fix\n\nFleet-exception: films crash\n"
        code, output = self.run_guard()
        self.assertEqual(code, 1)
        self.assertIn("Template commit wrong in scripts/conventions-template-ref", output)
        self.assertIn("pins MinecraftModConventions at v3.10.0, not at v3.11.0", output)

    def test_only_the_calls_of_the_template_count(self) -> None:
        call = "brainage04/MinecraftModConventions/.github/workflows/reusable-publish-github.yml"
        self.template["right"] = f"    # uses: {call}@v3.9.0\n    uses: \"{call}@v3.11.0\"\n"
        self.assertEqual(self.run_guard()[0], 0)
        self.template["right"] += f"  other:\n    uses: {call}@v3.10.0\n"
        self.assertEqual(self.run_guard()[0], 1)

    def test_an_empty_pin_is_behind(self) -> None:
        self.public["First"] = ""
        self.assertEqual(self.run_guard()[0], 1)

    def test_a_mod_that_can_not_be_read_stops_the_release(self) -> None:
        self.public["First"] = "unreadable"
        code, output = self.run_guard()
        self.assertEqual(code, 1)
        self.assertIn("First can't be read", output)

    def test_an_exception_needs_a_reason(self) -> None:
        self.public["First"] = "3.9.0"
        self.text = "Fix\n\nFleet-exception: films crash\n"
        self.assertEqual(self.run_guard()[0], 0)
        self.text = "Fix\n\nFleet-exception:\nmore text\n"
        self.assertEqual(self.run_guard()[0], 1)

    def test_makes_the_tag_only_when_every_mod_that_the_plan_keeps_is_ready(self) -> None:
        with tempfile.TemporaryDirectory() as folder:
            repo = Path(folder)
            git = ["git", "-C", folder, "-c", "user.name=Test", "-c", "user.email=test@example.com"]
            subprocess.run([*git, "init", "-q"], check=True)
            for commit in ("wrong", "right"):
                self.name_template(commit, repo)
                subprocess.run([*git, "add", "scripts"], check=True)
                subprocess.run([*git, "-c", "core.hooksPath=/dev/null", "commit", "-qm", commit], check=True)
            (repo / "notes").write_text("3.11.0 notes\n")
            (repo / "plan").write_text(json.dumps({"Hidden": {"skip": "moves later"}}))
            self.private["Hidden"] = "3.7.1"
            environment = {"GIT_DIR": f"{folder}/.git", "GIT_COMMITTER_NAME": "Test", "GIT_COMMITTER_EMAIL": "test@example.com"}
            with patch.dict("os.environ", environment):
                options = ["--commit", "HEAD", "--notes", str(repo / "notes")]
                self.assertEqual(self.run_guard(*options)[0], 1)
                self.assertEqual(subprocess.check_output([*git, "tag"], text=True), "")
                self.public["First"] = "3.11.0"
                self.assertEqual(self.run_guard(*options, "--plan", str(repo / "plan"))[0], 1)
                self.public["First"] = "3.10.0"
                old = ["--commit", "HEAD~1", "--notes", str(repo / "notes"), "--plan", str(repo / "plan")]
                self.assertEqual(self.run_guard(*old)[0], 1)
                self.assertEqual(subprocess.check_output([*git, "tag"], text=True), "")
                code, output = self.run_guard(*options, "--plan", str(repo / "plan"))
                self.assertEqual(code, 0)
                self.assertIn("Left out: Hidden, moves later", output)
                (repo / "plan").write_text(json.dumps({"First": {"skip": "moves later"}}))
                self.public["First"], self.private["Hidden"] = "3.9.0", "3.10.0"
                self.assertEqual(self.run_guard(*options, "--plan", str(repo / "plan"))[0], 1)
                self.assertEqual(subprocess.check_output([*git, "tag"], text=True), "v3.11.0\n")


if __name__ == "__main__":
    unittest.main()
