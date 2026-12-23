from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

import conventions_check


def write(root: Path, files: dict[str, str]) -> None:
    for relative, text in files.items():
        path = root / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")


TEMPLATE_FILES = {relative: f"# template {relative}" for relative in conventions_check.KEEP_IDENTICAL + conventions_check.WORKFLOWS}


class DescriptionTest(unittest.TestCase):
    def test_drift_in_only_one_loader(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            description = "Action Assist adds macros."
            toml = "src/neoforge/resources/META-INF/neoforge.mods.toml"
            write(root, {
                "src/fabric/resources/fabric.mod.json": json.dumps({"description": description}),
                toml: '[[mods]]\ndescription="Old"\n[[dependencies.${mod_id}]]',
            })
            self.assertEqual(conventions_check.description_problems(root, description),
                             [f"{toml} description differs from GitHub"])


class LocalListsTest(unittest.TestCase):
    def test_todo_and_notes_files_at_the_root_and_in_docs_are_found(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, {"todo.md": "", "TODO.md": "", "docs/Notes.txt": "", "docs/todo-2026.md": "", "README.md": "", "docs/design.md": "", "src/todo.md": ""})
            self.assertEqual(
                sorted(conventions_check.local_lists(root)),
                ["TODO.md", "docs/Notes.txt", "docs/todo-2026.md", "todo.md"],
            )


class HistoryDocsTest(unittest.TestCase):
    def found(self, files: dict[str, str]) -> list[str]:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, files)
            return [message.split(" ", 1)[0] for message in conventions_check.history_docs(root)]

    def test_history_names_at_the_root_and_anywhere_in_docs_are_found(self) -> None:
        self.assertEqual(
            self.found({
                "docs/getenchantinfo-migration.md": "# Migration\nHow the old mod's data maps to this one.",
                "docs/old-moved.md": "# Old\nText that is long enough.",
                "docs/guides/Renamed-keys.md": "# Keys\nText.",
                "MIGRATION.md": "# M\nText.",
                "docs/design.md": "# Design\nHow the mod works.",
            }),
            ["MIGRATION.md", "docs/getenchantinfo-migration.md", "docs/guides/Renamed-keys.md", "docs/old-moved.md"],
        )

    def test_copies_of_mmc_pages_are_found_only_directly_in_docs(self) -> None:
        self.assertEqual(
            self.found({
                "docs/MODRINTH.md": "# Modrinth\nLong text.",
                "docs/release.md": "# Releases\nLong text.",
                "docs/PUBLISHING.md": "# Maven Central\nThis mod publishes its library to Central.",
                "docs/sub/RELEASE.md": "# Mod release notes\nThis mod's own steps.",
                "RELEASE.md": "# Root file\nNot a docs copy.",
            }),
            ["docs/MODRINTH.md", "docs/release.md"],
        )

    def test_a_name_matches_only_as_a_whole_word(self) -> None:
        self.assertEqual(
            self.found({
                "docs/removed-features.md": "# R\nText.",
                "docs/unmovedcamera.md": "# U\nText.",
                "docs/historyless.md": "# H\nText.",
                "docs/MOVED.md": "# M\nText.",
                "docs/data_migration.md": "# D\nText.",
                "docs/World.History.md": "# W\nText.",
            }),
            ["docs/MOVED.md", "docs/World.History.md", "docs/data_migration.md"],
        )

    def test_short_and_linking_pages_are_kept(self) -> None:
        self.assertEqual(
            self.found({
                "docs/DEVELOPMENT.md": "# Development\nBuild with `./gradlew build`, see [the conventions](https://example.com/b).\n",
                "docs/index.md": "# Index\n- [A](a.md)\n- [B](b.md)\n",
            }),
            [],
        )

    def test_a_short_page_that_only_says_it_moved_is_found(self) -> None:
        self.assertEqual(
            self.found({
                "docs/start.md": "# Start\n\nThis page has moved to [the wiki](https://example.com/w).\n",
                "docs/old.md": "# Old\nReplaced by [Building](building.md).\n",
                "docs/long.md": "# Long\nThis page has moved.\nOne.\nTwo.\nThree.\n",
                "docs/format.md": "# Format\nThe format has three fields and moved to a new version in 2.0.\nSecond.\nThird.\nFourth.\n",
            }),
            ["docs/old.md", "docs/start.md"],
        )

    def test_a_moved_phrase_matches_only_as_whole_words(self) -> None:
        self.assertEqual(
            self.found({
                "docs/cache.md": "# Cache\nStale entries are removed to save memory.\n",
                "docs/where.md": "# Where\nThe guide moved to the wiki.\n",
                "docs/link.md": "# Note\n[This page has moved](https://example.com)\n",
            }),
            ["docs/link.md", "docs/where.md"],
        )

    def test_the_changelog_is_exempt_and_mmc_itself_is_not_checked(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, {"CHANGELOG.md": "# History\nText.", "docs/History.md": "# H\nText."})
            self.assertEqual(conventions_check.history_docs(root), ["docs/History.md is a history doc (migration, move, rename or history): delete it, current behaviour only"])
            self.assertEqual(conventions_check.check(root, "MinecraftModConventions", None, {}), [])
            self.assertEqual(len(conventions_check.check(root, "Mod", None, {})), 1)

    def test_a_listed_exception_silences_only_its_doc(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, {"docs/keep-history.md": "# K\nText.", "docs/RELEASE.md": "# R\nText."})
            problems = conventions_check.check(root, "Mod", None, {"Mod": {"docs/keep-history.md": "own page"}})
            self.assertEqual([problem.split(" ", 1)[0] for problem in problems], ["docs/RELEASE.md"])


    def test_a_central_exception_covers_only_the_named_repository(self) -> None:
        exceptions = {"Mod": {"docs/MODRINTH.md": "own page"}}
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, {"docs/MODRINTH.md": "# Modrinth publishing\nOwn page."})
            self.assertEqual(conventions_check.check(root, "Mod", None, exceptions), [])
            self.assertEqual(len(conventions_check.check(root, "OtherMod", None, exceptions)), 1)
            self.assertEqual(len(conventions_check.check(root, "Mod", None, exceptions, private=True)), 1)

    def test_only_a_private_repository_lists_its_own_exceptions(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, {
                "docs/MODRINTH.md": "# Modrinth publishing\nOwn page.",
                conventions_check.OWN_EXCEPTIONS: json.dumps({"docs/MODRINTH.md": "own page"}),
            })
            self.assertEqual(conventions_check.check(root, "Mod", None, {}, private=True), [])
            problems = conventions_check.check(root, "Mod", None, {})
            self.assertEqual([problem.split(" ", 1)[0] for problem in problems], [conventions_check.OWN_EXCEPTIONS, "docs/MODRINTH.md"])


class WorkflowCallsTest(unittest.TestCase):
    CALL = """name: release # a comment
on:
  push:
    tags:
    - 'v*'
jobs:
  other:
    runs-on: ubuntu-24.04 # uses: ./.github/workflows/build.yml
    steps:
      - uses: actions/checkout@v5
        with:
          made_up: true
  store:
    needs: other
    with:
      artifact_file: a.jar
      # project_slug: a comment is no input
      release_body: |
        project_slug: text is no input
      project_id: 1
    secrets:
      curseforge_token: ${{ secrets.CURSEFORGE_TOKEN }}
    uses: brainage04/MinecraftModConventions/.github/workflows/reusable-publish-curseforge.yml@v1 # pinned
"""

    def problems(self, *edits: tuple[str, str], **files: str) -> list[str]:
        text = self.CALL
        for old, new in edits:
            self.assertIn(old, text)
            text = text.replace(old, new)
        with tempfile.TemporaryDirectory() as tmp:
            write(Path(tmp), {".github/workflows/release.yml": text} | {f".github/workflows/{name}.yml": body for name, body in files.items()})
            return conventions_check.check(Path(tmp), "Mod", None, {})

    def test_a_call_with_the_defined_inputs_and_secrets_passes(self) -> None:
        self.assertEqual(self.problems(), [])
        self.assertEqual(self.problems(("secrets:\n      curseforge_token: ${{ secrets.CURSEFORGE_TOKEN }}", "secrets: inherit")), [])

    def test_an_input_or_secret_that_the_workflow_does_not_define_fails(self) -> None:
        start = ".github/workflows/release.yml job store (reusable-publish-curseforge.yml) passes the "
        self.assertEqual(
            self.problems(("project_id: 1", "project_id: 1\n      project_slug: mod"), ("curseforge_token:", "store_token:")),
            [start + "input project_slug, which the workflow does not define", start + "secret store_token, which the workflow does not define"],
        )

    def test_a_missing_required_input_fails(self) -> None:
        found = self.problems(("      project_id: 1\n", ""))
        self.assertEqual(len(found), 1)
        self.assertIn("lacks the required input project_id", found[0])

    def test_a_workflow_that_does_not_exist_fails(self) -> None:
        self.assertIn("calls gone.yml, which does not exist", self.problems(("reusable-publish-curseforge.yml", "gone.yml"))[0])

    def test_a_call_that_the_check_cannot_read_fails(self) -> None:
        self.assertIn("cannot read the line: - uses: brain", self.problems(("    uses: brain", "    - uses: brain"))[0])
        call = "brainage04/MinecraftModConventions/.github/workflows/reusable-publish-curseforge.yml@v1"
        for step in ("- uses: ", "- name: store\n        uses: ", "- {uses: ", "- {name: store, uses: "):
            self.assertIn("a step that calls a workflow", self.problems(own="jobs:\n  one:\n    steps:\n      " + step + call + "\n")[0])
        inline = "jobs:\n  store: {uses: " + call + ", with: {project_slug: mod}}\n"
        self.assertIn("inline.yml: this check cannot read store: {uses:", self.problems(inline=inline)[0])
        for folded in (">-\n      " + call, "\n      " + call, "*shared"):
            self.assertIn("cannot read uses:", self.problems(("uses: " + call, "uses: " + folded))[0])
        body = self.CALL.split("    with:\n")[-1].split("    secrets:")[0]
        self.assertIn("cannot read with: {project_slug: mod}", self.problems(("    with:\n" + body, "    with: {project_slug: mod}\n"))[0])

    def test_an_anchored_job_is_checked_and_its_alias_is_not_refused(self) -> None:
        self.assertEqual(self.problems(("  store:\n", "  store: &store\n"), ("@v1 # pinned\n", "@v1\n  again: *store\n")), [])
        steps = "    steps: &shared\n    - uses: actions/checkout@v5\n"
        self.assertEqual(self.problems(own="jobs:\n  one:\n" + steps + "  two:\n    steps: *shared\n"), [])
        self.assertIn("passes the input", self.problems(("  store:\n", "  store: &store\n"), ("project_id: 1", "project_id: 1\n      project_slug: mod"))[0])

    def test_a_definition_that_the_check_cannot_read_fails(self) -> None:
        shared = "brainage04/MinecraftModConventions/.github/workflows/reusable-publish-curseforge.yml@v1"
        for inputs in ("\n      artifact_file: {type: string, required: true}\n", " {artifact_file: {required: true}}\n"):
            own = "on:\n  workflow_call:\n    inputs:" + inputs
            self.assertIn("cannot read", self.problems((shared, "./.github/workflows/own.yml"), own=own)[0])

    def test_a_pin_other_than_the_asked_version_fails(self) -> None:
        with tempfile.TemporaryDirectory() as directory:
            repo = Path(directory)
            write(repo, {".github/workflows/release.yml": self.CALL})
            self.assertEqual(conventions_check.workflow_call_problems(repo, "1"), [])
            self.assertIn("at v1, not at v2", conventions_check.workflow_call_problems(repo, "2")[0])

    def test_an_input_with_a_space_before_its_colon_is_read(self) -> None:
        found = self.problems(("project_id: 1", "project_id : 1\n      project_slug : mod"))
        self.assertEqual([problem.split(") ")[1] for problem in found], ["passes the input project_slug, which the workflow does not define"])

    def test_an_entry_that_the_check_cannot_read_fails(self) -> None:
        self.assertIn("cannot read the line: ? project_slug", self.problems(("project_id: 1", "project_id: 1\n      ? project_slug"))[0])

    def test_a_call_in_the_repository_itself_is_checked_against_its_own_workflow(self) -> None:
        shared = "brainage04/MinecraftModConventions/.github/workflows/reusable-publish-curseforge.yml@v1"
        own = "on:\n  workflow_call:\n    inputs:\n      artifact_file:\n        required: true\n    secrets:\n      token:\n        required: true\n"
        found = self.problems((shared, "$/.github/workflows/own.yml"), own=own)
        self.assertEqual(self.problems((shared, "./.github/workflows/own.yml"), own=own), found)
        self.assertEqual(
            [problem.split("(own.yml) ")[1] for problem in found],
            [
                "passes the input release_body, which the workflow does not define",
                "passes the input project_id, which the workflow does not define",
                "passes the secret curseforge_token, which the workflow does not define",
                "lacks the required secret token",
            ],
        )

    def test_two_pinned_versions_fail(self) -> None:
        self.assertIn("pins several MinecraftModConventions versions: v1, v2", self.problems(second=self.CALL.replace("@v1", "@v2"))[0])

    def test_the_shared_workflows_call_each_other_correctly(self) -> None:
        self.assertEqual(conventions_check.workflow_call_problems(Path(__file__).resolve().parents[1]), [])


class DifferencesTest(unittest.TestCase):
    def test_a_changed_wrapper_or_workflow_is_reported_and_a_missing_one_too(self) -> None:
        with tempfile.TemporaryDirectory() as a, tempfile.TemporaryDirectory() as b:
            template, repo = Path(a), Path(b)
            write(template, TEMPLATE_FILES)
            write(repo, TEMPLATE_FILES)
            write(repo, {"gradle/wrapper/gradle-wrapper.properties": "9.4.1"})
            (repo / "LICENSE").unlink()
            self.assertEqual(
                conventions_check.differences(repo, template),
                [
                    "gradle/wrapper/gradle-wrapper.properties differs from the template's",
                    "LICENSE is missing, the template has it",
                ],
            )

    def test_a_listed_exception_silences_only_its_file(self) -> None:
        with tempfile.TemporaryDirectory() as a, tempfile.TemporaryDirectory() as b:
            template, repo = Path(a), Path(b)
            write(template, TEMPLATE_FILES)
            write(repo, TEMPLATE_FILES)
            write(repo, {".github/workflows/release.yml": "# own", "LICENSE": "own", "todo.md": ""})
            problems = conventions_check.check(
                repo, "Mod", template, {"Mod": {".github/workflows/release.yml": "own release flow"}}
            )
            self.assertEqual(len(problems), 2)
            self.assertTrue(problems[0].startswith("todo.md"))
            self.assertTrue(problems[1].startswith("LICENSE"))

    def test_a_setting_that_differs_from_the_template_needs_a_reason(self) -> None:
        with tempfile.TemporaryDirectory() as a, tempfile.TemporaryDirectory() as b:
            template, repo = Path(a), Path(b)
            write(template, TEMPLATE_FILES | {"gradle.properties": "org.gradle.jvmargs=-Xmx1G\n"})
            write(repo, TEMPLATE_FILES | {"gradle.properties": "org.gradle.jvmargs = -Xmx4G\norg.gradle.daemon: false\n"})
            reason = {"Mod": {"gradle.properties:org.gradle.jvmargs": "builds many jars"}}
            self.assertEqual(
                conventions_check.check(repo, "Mod", template, reason),
                ["gradle.properties:org.gradle.daemon is false, the template has no value"],
            )
            self.assertEqual(conventions_check.shared_setting("org.gradle.daemon"), ("org.gradle.daemon", ""))
            with self.assertRaisesRegex(ValueError, "org.gradle.jvmargs on one line"):
                conventions_check.shared_setting("org.gradle.jvmargs=-Xmx4G \\")

    def test_without_a_template_only_the_local_lists_count(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.assertEqual(conventions_check.check(root, "Mod", None, {}), [])


if __name__ == "__main__":
    unittest.main()
