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


TEMPLATE_FILES = {relative: f"template {relative}" for relative in conventions_check.KEEP_IDENTICAL + conventions_check.WORKFLOWS}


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
            write(repo, {".github/workflows/release.yml": "own", "LICENSE": "own", "todo.md": ""})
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
