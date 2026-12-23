from __future__ import annotations

import io
import json
import subprocess
import tempfile
import unittest
from contextlib import redirect_stdout
from pathlib import Path
from unittest.mock import patch

import mod_sweep

BASELINE = mod_sweep.load_json(mod_sweep.DEFAULT_MANIFEST)["baseline"]
PIN = "jobs:\n  build:\n    uses: brainage04/MinecraftModConventions/.github/workflows/reusable-mod-build.yml@v{}\n"


def git(folder: Path, *arguments: str) -> str:
    identity = ["-c", "user.name=Test", "-c", "user.email=test@example.com", "-c", "core.hooksPath=/dev/null"]
    return subprocess.run(["git", "-C", str(folder), *identity, *arguments], check=True, capture_output=True, text=True).stdout.strip()


class ModSweepTest(unittest.TestCase):
    """Runs the script on real Git repositories in a temporary folder."""

    def setUp(self) -> None:
        folder = tempfile.TemporaryDirectory()
        self.addCleanup(folder.cleanup)
        self.root = Path(folder.name)
        self.origin = self.root / "github/owner/Mod.git"
        source = self.root / "source"
        (source / ".github/workflows").mkdir(parents=True)
        git(self.root, "init", "-q", "-b", "main", str(source))
        self.write(source, "26.3")
        git(source, "add", "-A")
        git(source, "commit", "-qm", "Mod")
        git(source, "switch", "-qc", "feat/waiting")
        (source / "waiting.txt").write_text("waiting")
        git(source, "add", "-A")
        git(source, "commit", "-qm", "Waiting work")
        git(source, "switch", "-q", "main")
        git(self.root, "clone", "-q", "--bare", str(source), str(self.origin))
        self.template = self.root / "template"
        (self.template / ".github/workflows").mkdir(parents=True)
        for path in mod_sweep.KEEP_IDENTICAL + mod_sweep.WORKFLOWS:
            (self.template / path).parent.mkdir(parents=True, exist_ok=True)
            (self.template / path).write_text("old")
        git(self.root, "init", "-q", "-b", "main", str(self.template))
        git(self.template, "add", "-A")
        git(self.template, "commit", "-qm", "Old template")
        for path in mod_sweep.KEEP_IDENTICAL + mod_sweep.WORKFLOWS:
            (self.template / path).write_text("# shared " + path)
        for name, value in {
            "GIT_AUTHOR_NAME": "Test",
            "GIT_AUTHOR_EMAIL": "test@example.com",
            "GIT_COMMITTER_NAME": "Test",
            "GIT_COMMITTER_EMAIL": "test@example.com",
        }.items():
            change = patch.dict("os.environ", {name: value})
            change.start()
            self.addCleanup(change.stop)
        self.own = self.root / "own"
        (self.own / ".github/workflows").mkdir(parents=True)
        (self.own / ".github/workflows/shared.yml").write_text("on: workflow_call\n")
        (self.own / "gradle.properties").write_text("mod_version=3.11.0\n")
        git(self.root, "init", "-q", "-b", "main", str(self.own))
        git(self.own, "remote", "add", "origin", str(self.own))
        git(self.own, "add", "-A")
        git(self.own, "commit", "-qm", "Release")
        git(self.own, "tag", "v3.11.0")
        change = patch.object(mod_sweep, "OWN_CHECKOUT", self.own)
        change.start()
        self.addCleanup(change.stop)

    def write(self, source: Path, minecraft: str) -> None:
        (source / "gradle.properties").write_text(
            f"minecraft_version={minecraft}\nloader_version=0.19.5\nmod_version=1.0.0\nminecraftmodconventions_version=3.9.0\n"
        )
        (source / ".github/workflows/build.yml").write_text("old")
        (source / ".github/workflows/extra.yml").write_text(PIN.format("3.9.0"))
        (source / "LICENSE").write_text("old")
        (source / "test.sh").write_text("./gradlew -Pminecraftmodconventions_version=3.9.0 test")

    def sweep(self, *options: str, command: str = "true") -> tuple[int, str]:
        manifest = self.root / "fleet.json"
        manifest.write_text(
            json.dumps({"owner": "owner", "baseline": BASELINE, "ignoredRepositories": {}, "sweep": {"Mod": {"command": command}}})
        )
        plan = self.root / "plan.json"
        plan.write_text(json.dumps({"Mod": {"merge": ["feat/waiting"]}}))
        output = io.StringIO()
        found = patch.object(mod_sweep, "mod_versions", return_value={"Mod": "3.9.0"})
        with found, patch.object(mod_sweep, "GITHUB", f"{self.root}/github/"), redirect_stdout(output):
            code = mod_sweep.main([
                "3.11.0", "--template", str(self.template), "--work", str(self.root / "work"),
                "--plan", str(plan), "--manifest", str(manifest), *options,
            ])  # fmt: skip
        return code, output.getvalue()

    def show(self, path: str) -> str:
        return git(self.origin, "show", f"main:{path}")

    def test_lands_one_commit_with_the_versions_the_shared_files_and_the_waiting_branch(self) -> None:
        self.assertEqual(self.sweep("--land")[0], 0)
        properties = self.show("gradle.properties")
        self.assertIn("minecraftmodconventions_version=3.11.0", properties)
        self.assertIn("loader_version=0.20.1", properties)
        self.assertIn("mod_version=1.0.0", properties)
        self.assertEqual(self.show("LICENSE"), "# shared LICENSE")
        self.assertIn("@v3.11.0", self.show(".github/workflows/extra.yml"))
        self.assertIn("_version=3.11.0 test", self.show("test.sh"))
        self.assertEqual(self.show("waiting.txt"), "waiting")

    def test_a_checkout_of_another_version_is_refused(self) -> None:
        (self.own / "gradle.properties").write_text("mod_version=3.10.0\n")
        self.assertEqual(self.sweep("--local-repository", str(self.root))[0], 2)
        (self.own / ".github/workflows/new.yml").write_text("on: workflow_call\n")
        self.assertEqual(self.sweep("--land")[0], 2)
        (self.own / ".github/workflows/new.yml").unlink()
        (self.own / ".github/workflows/shared.yml").write_text("on: push\n")
        self.assertEqual(self.sweep("--land")[0], 2)
        self.assertFalse((self.root / "work").exists())

    def test_a_call_with_an_input_the_shared_workflow_lacks_is_not_landed(self) -> None:
        (self.template / ".github/workflows/build.yml").write_text(PIN.format("3.10.0") + "    with:\n      project_slug: mod\n")
        code, output = self.sweep("--land")
        self.assertEqual(code, 1)
        self.assertIn("passes the input project_slug", output)

    def test_the_version_wins_over_an_older_pin_in_the_template(self) -> None:
        (self.template / ".github/workflows/build.yml").write_text(PIN.format("3.10.0"))
        self.assertEqual(self.sweep("--land")[0], 0)
        self.assertIn("@v3.11.0", self.show(".github/workflows/build.yml"))

    def test_a_workflow_the_mod_wrote_itself_is_never_replaced(self) -> None:
        source = self.root / "source"
        own = "name: nightly, self-hosted\n" + PIN
        (source / ".github/workflows/build.yml").write_text(own.format("3.9.0"))
        git(source, "commit", "-qam", "Own workflow")
        git(source, "push", "-q", str(self.origin), "main")
        code, output = self.sweep("--land")
        self.assertEqual(code, 1)
        self.assertIn(".github/workflows/build.yml was never the template's", output)
        (source / ".github/conventions-exceptions.json").write_text('{".github/workflows/build.yml": "runs nightly"}')
        git(source, "add", "-A")
        git(source, "commit", "-qm", "Say why")
        git(source, "push", "-q", str(self.origin), "main")
        self.assertEqual(self.sweep("--land")[0], 0)
        self.assertEqual(self.show(".github/workflows/build.yml"), own.format("3.11.0").strip())

    def test_a_folder_with_other_files_is_left_alone(self) -> None:
        other = self.root / "work/Mod/keep"
        other.parent.mkdir(parents=True)
        other.write_text("mine")
        self.assertEqual(self.sweep()[0], 2)
        self.assertEqual(other.read_text(), "mine")

    def test_the_shared_settings_come_from_the_template(self) -> None:
        source = self.root / "source"
        (source / "gradle.properties").write_text(
            "org.gradle.jvmargs = -Xmx4G\norg.gradle.daemon: false\nmod_version=1.0.0\n"
            "org.gradle.vfs.watch=true\norg.gradle.vfs.watch true\n"
        )
        (self.template / "gradle.properties").write_text(
            "org.gradle.jvmargs=-Xmx1G\norg.gradle.parallel=true\norg.gradle.vfs.watch=false\n"
        )
        mod_sweep.copy_shared_settings(source, self.template, {"gradle.properties:org.gradle.jvmargs"})
        self.assertEqual(
            (source / "gradle.properties").read_text(),
            "org.gradle.parallel=true\norg.gradle.jvmargs = -Xmx4G\nmod_version=1.0.0\norg.gradle.vfs.watch=false\n",
        )

    def test_a_failed_build_lands_nothing(self) -> None:
        before = git(self.origin, "rev-parse", "main")
        self.assertEqual(self.sweep("--land", command="false")[0], 1)
        self.assertEqual(git(self.origin, "rev-parse", "main"), before)

    def test_a_mod_on_another_minecraft_version_keeps_its_loader(self) -> None:
        source = self.root / "source"
        self.write(source, "1.21.11")
        mod_sweep.set_versions(source, "3.11.0", BASELINE)
        text = (source / "gradle.properties").read_text()
        self.assertIn("loader_version=0.19.5", text)
        self.assertIn("minecraftmodconventions_version=3.11.0", text)

    def test_a_second_run_skips_a_mod_that_passed_and_repeats_one_that_failed(self) -> None:
        count = self.root / "count"
        command = f"echo run >> {count}"
        self.sweep(command=f"{command}; false")
        self.sweep(command=command)
        self.sweep(command=command)
        self.assertEqual(count.read_text().count("run"), 2)
        self.sweep(command=f"{command}; true")
        self.assertEqual(count.read_text().count("run"), 3)


if __name__ == "__main__":
    unittest.main()
