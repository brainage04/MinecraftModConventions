from __future__ import annotations

import hashlib
import io
import json
import re
import shutil
import subprocess
import tempfile
import unittest
from contextlib import redirect_stderr, redirect_stdout
from pathlib import Path
from unittest.mock import patch

NOTES = "## Added\n\n- A thing, first made in {commit}\n"
RELEASE = ".github/workflows/release.yml"
SETTLED = {"1": "active", "2": "active", "3": "disabled_manually", "4": "active", "9": "active"}
WHILE_MOVING = SETTLED | {"1": "disabled_manually", "2": "disabled_manually"}


class LocalRepo(unittest.TestCase):
    def setUp(self) -> None:
        self.root = Path(tempfile.mkdtemp())
        self.addCleanup(shutil.rmtree, self.root)
        self.hub = self.root / "hub.git"
        self.clone = self.root / "clone"
        self.saves = self.root / "saves"
        self.git(self.root, "init", "--quiet", "--bare", "--initial-branch=main", str(self.hub))
        self.git(self.root, "init", "--quiet", "--initial-branch=main", str(self.clone))
        self.git(self.clone, "remote", "add", "origin", str(self.hub))
        self.commit("one.txt", "1")
        self.push("main")

    def git(self, folder: Path, *arguments: str) -> str:
        identity = ["-c", "user.name=brainage04", "-c", "user.email=mods@example.com"]
        return subprocess.run(["git", "-C", str(folder), *identity, *arguments], check=True, capture_output=True, text=True).stdout.strip()

    def commit(self, name: str, text: str) -> str:
        (self.clone / name).write_text(text)
        self.git(self.clone, "add", name)
        self.git(self.clone, "commit", "--quiet", "--message", f"Add {name}")
        return self.git(self.clone, "rev-parse", "HEAD")

    def push(self, *references: str) -> None:
        self.git(self.clone, "push", "--quiet", "origin", *references)


class ReleaseWorkflowTest(LocalRepo):
    def test_first_release_checks_the_parent_even_in_a_shallow_checkout(self) -> None:
        workflow = Path(__file__).resolve().parents[1] / ".github/workflows/reusable-multiloader-release.yml"
        steps = workflow.read_text().split("\n      - name: ")
        commands = [step.split("run: |\n", 1)[1] for step in steps if "if: github.ref_name == 'v1.0.0'\n" in step]

        def guard(folder: str) -> subprocess.CompletedProcess[str]:
            checkout = self.root / folder
            self.git(self.root, "clone", "--depth=1", self.hub.as_uri(), str(checkout))
            return subprocess.run(["bash", "-ec", "\n".join(commands)], cwd=checkout, capture_output=True, text=True)

        allowed = guard("root")
        self.assertEqual(allowed.returncode, 0, allowed)
        self.commit("two.txt", "2")
        self.push("main")
        refused = guard("child")
        self.assertEqual(refused.returncode, 1, refused)
        self.assertIn("::error::v1.0.0", refused.stdout)


class SquashHistoryTest(LocalRepo):
    @classmethod
    def setUpClass(cls) -> None:
        import squash_history

        cls.script = squash_history

    def setUp(self) -> None:
        super().setUp()
        self.commit("two.txt", "2")
        self.push("main")
        self.jar = b"the jar"
        self.releases: list[dict] = []
        self.pulls: list[dict] = []
        self.busy = 0
        self.workflows = dict(SETTLED)
        self.builds_appear_after = 0
        self.at_poll: list[dict[str, str]] = []
        self.runs: list[dict] = []
        self.rule = {"name": "protect", "target": "branch", "enforcement": "active", "bypass_actors": [], "conditions": {}, "rules": []}
        self.at_push: list[object] = []
        self.calls: list[tuple[str, ...]] = []
        real_git = self.script.git
        real_run = subprocess.run

        def watched_git(folder: Path, *arguments: str, **options: object) -> str:
            if arguments[0] == "push" and "--dry-run" not in arguments:
                self.at_push.append((dict(self.workflows), self.rule["enforcement"]))
            return real_git(folder, *arguments, **options)

        def run(command: list[str], **options: object) -> object:
            if command[0] == "gh":
                options["stdout"].write(self.jar)
                return None
            return real_run(command, **options)

        waits = {name: 0 for name in ("AFTER_BUILD_SECONDS", "WATCH_SECONDS", "POLL_SECONDS")}
        for name, value in {"github": self.github, "address": lambda _: str(self.hub), "git": watched_git, **waits}.items():
            replaced = patch.object(self.script, name, value)
            replaced.start()
            self.addCleanup(replaced.stop)
        replaced = patch.object(self.script.subprocess, "run", run)
        replaced.start()
        self.addCleanup(replaced.stop)

    def release(self) -> None:
        notes = self.root / "notes.md"
        notes.write_text(NOTES.format(commit=self.git(self.clone, "rev-parse", "HEAD")))
        self.git(self.clone, "tag", "--annotate", "--cleanup=verbatim", "v1.0.0", "--file", str(notes))
        self.push("v1.0.0")
        digest = f"sha256:{hashlib.sha256(self.jar).hexdigest()}"
        asset = dict.fromkeys(self.script.ASSET_FIELDS, "x") | {"id": 7, "name": "mod.jar", "digest": digest}
        self.releases.append(dict.fromkeys(self.script.RELEASE_FIELDS, "x") | {"tag_name": "v1.0.0", "draft": False, "assets": [asset]})

    def github(self, *arguments: str) -> str:
        self.calls.append(arguments)
        path = next((argument for argument in arguments if argument.startswith("repos/")), "").removeprefix("repos/brainage04/Mod/")
        switch = re.fullmatch(r"actions/workflows/(\d+)/(enable|disable)", path)
        if switch:
            self.workflows[switch[1]] = "active" if switch[2] == "enable" else "disabled_manually"
        elif path.startswith("actions/workflows"):
            paths = {"1": RELEASE, "2": ".github/workflows/other.yml", "3": ".github/workflows/old.yml", "4": self.script.BUILD, "9": "dynamic/codeql"}
            entries = [{"id": int(number), "state": state, "path": paths[number]} for number, state in self.workflows.items()]
            return json.dumps({"workflows": entries})
        elif path.startswith("actions/runs?status"):
            return json.dumps({"total_count": self.busy})
        elif path.startswith("actions/runs?head_sha="):
            commit = path.partition("=")[2]
            self.at_poll.append(dict(self.workflows))
            built = commit == self.on_hub("rev-parse", "main") and len(self.at_poll) > self.builds_appear_after
            build = [{"id": 1, "path": self.script.BUILD, "html_url": "build"}] if built else []
            return json.dumps({"workflow_runs": build + [run for run in self.runs if commit == self.on_hub("rev-parse", run["of"])]})
        elif path == "rulesets":
            return json.dumps([{"id": 5, "source_type": "Repository", "enforcement": self.rule["enforcement"]}])
        elif path == "rulesets/5":
            if "PUT" in arguments:
                self.rule = json.loads(Path(arguments[-1]).read_text())
            return json.dumps(self.rule | {"id": 5, "updated_at": "now"})
        elif path.startswith("releases"):
            return json.dumps([self.releases])
        elif path.startswith("pulls?state=open"):
            return json.dumps([self.pulls])
        elif "--paginate" in arguments:
            return "[[]]"
        return ""

    def squash(self, *options: str) -> tuple[int, str]:
        output = io.StringIO()
        with redirect_stdout(output), redirect_stderr(output):
            return self.script.main(["--save", str(self.saves), *options, "Mod"]), output.getvalue()

    def on_hub(self, *arguments: str) -> str:
        return self.git(self.hub, *arguments)

    def assert_settings_are_back(self) -> None:
        self.assertEqual(self.workflows, SETTLED)
        self.assertEqual(self.rule["enforcement"], "active")

    def test_a_mod_without_a_release_gets_one_commit_with_the_same_files(self) -> None:
        old = self.on_hub("rev-parse", "main")
        code, output = self.squash()
        self.assertEqual(code, 0, output)
        self.assertEqual(self.on_hub("rev-list", "--count", "main"), "1")
        self.assertEqual(self.on_hub("rev-parse", "main^{tree}"), self.on_hub("rev-parse", f"{old}^{{tree}}"))
        self.assertEqual(self.on_hub("log", "-1", "--format=%B%cI", "main"), f"Mod\n{self.on_hub('log', '-1', '--format=%cI', old)}")
        self.assertEqual(self.on_hub("tag"), "")
        self.assert_settings_are_back()

    def test_the_release_moves_with_its_text_and_later_work_is_a_second_commit(self) -> None:
        self.release()
        released, text = self.on_hub("rev-parse", "v1.0.0^{commit}"), self.on_hub("cat-file", "tag", "v1.0.0")
        later = self.commit("later.txt", "3")
        self.push("main")
        code, output = self.squash()
        self.assertEqual(code, 0, output)
        self.assertEqual(self.on_hub("rev-parse", "main^"), self.on_hub("rev-parse", "v1.0.0^{commit}"))
        self.assertEqual(self.on_hub("rev-list", "--count", "main"), "2")
        self.assertEqual(self.on_hub("rev-parse", "v1.0.0^{tree}", "main^{tree}"), self.on_hub("rev-parse", f"{released}^{{tree}}", f"{later}^{{tree}}"))
        moved = self.on_hub("cat-file", "tag", "v1.0.0")
        self.assertEqual(moved.splitlines()[1:], text.splitlines()[1:])

    def test_the_release_is_off_until_the_build_of_the_new_main_is_there(self) -> None:
        self.release()
        self.builds_appear_after = 3
        code, output = self.squash()
        self.assertEqual(code, 0, output)
        self.assertEqual(self.at_push, [(WHILE_MOVING, "disabled")])
        self.assertEqual(self.at_poll[:4], [WHILE_MOVING] * 4)
        self.assert_settings_are_back()

    def test_the_release_stays_off_without_a_build(self) -> None:
        self.release()
        self.builds_appear_after = 1000
        with patch.object(self.script, "BUILD_APPEARS_SECONDS", 0):
            code, output = self.squash()
        self.assertEqual(code, 1)
        self.assertIn("started no build", output)
        self.assertEqual((self.workflows, self.rule["enforcement"]), (WHILE_MOVING, "active"))

    def test_a_release_that_starts_anyway_is_cancelled(self) -> None:
        self.release()
        self.commit("later.txt", "3")
        self.push("main")
        self.runs.append({"id": 77, "path": RELEASE, "html_url": "the release", "of": "v1.0.0^{commit}"})
        code, output = self.squash()
        self.assertEqual(code, 1)
        self.assertIn("the release", output)
        self.assertIn("repos/brainage04/Mod/actions/runs/77/cancel", [argument for call in self.calls for argument in call])

    def test_the_author_is_the_owner_whoever_merged_or_runs_it(self) -> None:
        self.git(self.clone, "-c", "user.name=Thomas", "-c", "user.email=other@example.com", "commit", "--quiet", "--allow-empty", "--message", "Merge")
        self.push("main")
        with patch.dict(self.script.os.environ, {"GIT_AUTHOR_NAME": "Someone", "GIT_COMMITTER_NAME": "Someone"}):
            code, output = self.squash()
        self.assertEqual(code, 0, output)
        self.assertEqual(self.on_hub("log", "-1", "--format=%an %ae %cn", "main"), "brainage04 mods@example.com brainage04")

    def test_a_history_without_a_commit_by_the_owner_is_refused(self) -> None:
        with patch.object(self.script, "OWNER", "someone-else"):
            code, output = self.squash("--check")
        self.assertEqual(code, 1)
        self.assertIn("no commit is by someone-else", output)

    def test_a_workflow_that_stays_on_stops_it(self) -> None:
        self.release()
        old = self.on_hub("rev-parse", "main")
        answer = self.github

        def deaf(*arguments: str) -> str:
            return "" if any(argument.endswith("/2/disable") for argument in arguments) else answer(*arguments)

        with patch.object(self.script, "github", deaf):
            code, output = self.squash()
        self.assertEqual(code, 1)
        self.assertIn("still switched on", output)
        self.assertEqual(self.on_hub("rev-parse", "main"), old)
        self.assert_settings_are_back()

    def test_a_refused_push_puts_the_settings_back(self) -> None:
        hook = self.hub / "hooks" / "pre-receive"
        hook.write_text("#!/bin/sh\nexit 1\n")
        hook.chmod(0o755)
        code, _ = self.squash()
        self.assertEqual(code, 1)
        self.assertEqual(self.on_hub("rev-list", "--count", "main"), "2")
        self.assert_settings_are_back()

    def test_a_pre_push_hook_refuses_before_anything_is_switched_off(self) -> None:
        hooks = self.root / "hooks"
        hooks.mkdir()
        (hooks / "pre-push").write_text("#!/bin/sh\necho no such history >&2\nexit 1\n")
        (hooks / "pre-push").chmod(0o755)
        hooked = {"GIT_CONFIG_COUNT": "1", "GIT_CONFIG_KEY_0": "core.hooksPath", "GIT_CONFIG_VALUE_0": str(hooks)}
        for options in ((), ("--check",)):
            with self.subTest(options), patch.dict(self.script.os.environ, hooked):
                code, output = self.squash(*options)
                self.assertEqual(code, 1)
                self.assertIn("no such history", output)
                self.assertFalse([call for call in self.calls if "PUT" in call])

    def test_a_run_that_was_cut_off_puts_the_settings_back(self) -> None:
        self.saves.mkdir()
        (self.saves / "Mod-settings.json").write_text(json.dumps({"workflows": ["1", "2"], "rulesets": {"5": self.rule}}))
        self.workflows = dict(WHILE_MOVING)
        self.rule = self.rule | {"enforcement": "disabled"}
        self.squash("--check")
        self.assert_settings_are_back()

    def test_the_saved_history_and_files_are_complete(self) -> None:
        self.release()
        old = self.on_hub("rev-parse", "main")
        code, output = self.squash("--check")
        self.assertEqual(code, 0, output)
        self.assertEqual(self.on_hub("rev-parse", "main"), old)
        folder = self.saves / f"Mod-{old[:8]}"
        (bundle,) = folder.glob("*.bundle")
        self.git(self.root, "clone", "--quiet", str(bundle), "restored")
        self.assertEqual(self.git(self.root / "restored", "rev-list", "--count", "v1.0.0"), "2")
        self.assertEqual((folder / "files" / "7" / "mod.jar").read_bytes(), self.jar)

    def test_a_branch_that_was_deleted_after_it_was_saved_stays_saved(self) -> None:
        self.push("main:refs/heads/feat/old")
        self.squash()
        self.push("--delete", "feat/old")
        code, output = self.squash()
        self.assertEqual(code, 0, output)
        saved = [self.git(self.root, "ls-remote", str(bundle), "refs/heads/feat/old") for bundle in self.saves.glob("Mod-*/*.bundle")]
        self.assertTrue(any(saved))

    def test_a_second_run_changes_nothing(self) -> None:
        self.release()
        self.squash()
        done = self.on_hub("rev-parse", "main", "v1.0.0")
        code, output = self.squash()
        self.assertEqual((code, self.on_hub("rev-parse", "main", "v1.0.0")), (0, done))
        self.assertIn("already done", output)

    def test_open_work_and_later_versions_stop_it(self) -> None:
        def branch() -> None:
            self.push("main:refs/heads/feat/old")

        def version() -> None:
            self.push("main:refs/tags/v1.0.1")

        def lone_tag() -> None:
            self.release()
            self.releases.clear()

        cases = {
            "feat/old": branch,
            "v1.0.1": version,
            "#4": lambda: self.pulls.append({"number": 4}),
            "a workflow is running": lambda: setattr(self, "busy", 1),
            "not both": lone_tag,
        }
        old = self.on_hub("rev-parse", "main")
        for reason, arrange in cases.items():
            with self.subTest(reason):
                arrange()
                code, output = self.squash()
                self.assertEqual(code, 1)
                self.assertIn(reason, output)
                self.assertEqual(self.on_hub("rev-parse", "main"), old)
                for reference in ("refs/heads/feat/old", "refs/tags/v1.0.1", "refs/tags/v1.0.0"):
                    self.on_hub("update-ref", "-d", reference)
                self.pulls.clear()
                self.busy = 0

    def test_a_branch_on_the_new_history_may_stay(self) -> None:
        code, output = self.squash("--check")
        new = re.search(r"becomes (\w{40})", output)[1]
        root = self.script.same_files(self.hub, self.on_hub("rev-parse", "main"), "Mod")
        self.assertEqual(root, new)
        self.on_hub("update-ref", "refs/heads/feat/new", self.on_hub("commit-tree", "main^{tree}", "-p", root, "-m", "Work"))
        code, output = self.squash()
        self.assertEqual(code, 0, output)


if __name__ == "__main__":
    unittest.main()
