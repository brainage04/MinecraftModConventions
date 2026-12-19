from __future__ import annotations

import json
import tempfile
import unittest
import zlib
from pathlib import Path

import conventions_check


def write(root: Path, files: dict[str, str]) -> None:
    for relative, text in files.items():
        path = root / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")


def png_bytes(width: int, height: int, padding: int = 0) -> bytes:
    def chunk(kind: bytes, payload: bytes) -> bytes:
        return (
            len(payload).to_bytes(4, "big")
            + kind
            + payload
            + (zlib.crc32(kind + payload) & 0xFFFFFFFF).to_bytes(4, "big")
        )

    raw = b"".join(b"\x00" + b"\x00\x00\x00\x00" * width for _ in range(height))
    ihdr = width.to_bytes(4, "big") + height.to_bytes(4, "big") + bytes((8, 6, 0, 0, 0))
    extra = chunk(b"tEXt", b"pad\x00" + b"x" * padding) if padding else b""
    return (
        conventions_check.PNG_SIGNATURE
        + chunk(b"IHDR", ihdr)
        + chunk(b"IDAT", zlib.compress(raw))
        + extra
        + chunk(b"IEND", b"")
    )


def write_icon(root: Path, data: bytes | None = None, *, modules: tuple[str, ...] = ("src/main",)) -> None:
    icon = data if data is not None else png_bytes(512, 512)
    for directory in ("docs/icon",) + tuple(f"{module}/resources/assets/fixturemod" for module in modules):
        path = root / directory / "icon.png"
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(icon)


TEMPLATE_FILES = {relative: f"template {relative}" for relative in conventions_check.KEEP_IDENTICAL + conventions_check.WORKFLOWS}


class DescriptionTest(unittest.TestCase):
    def test_stale_name_even_when_the_manifest_agrees(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            old = "BetterVillagerTrades improves villager trading."
            write(root, {"src/main/resources/fabric.mod.json": json.dumps({"description": old})})
            problems = conventions_check.description_problems(root, "SmartTrades", old)
            self.assertIn("must name SmartTrades", problems[0])

    def test_spaced_name_and_drift_in_only_one_loader(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            description = "Action Assist adds macros."
            toml = "src/neoforge/resources/META-INF/neoforge.mods.toml"
            write(root, {
                "src/fabric/resources/fabric.mod.json": json.dumps({"description": description}),
                toml: '[[mods]]\ndescription="Old"\n[[dependencies.${mod_id}]]',
            })
            self.assertEqual(conventions_check.description_problems(root, "ActionAssist", description),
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
            write_icon(root)
            self.assertEqual(conventions_check.history_docs(root), ["docs/History.md is a history doc (migration, move, rename or history): delete it, current behaviour only"])
            self.assertEqual(conventions_check.check(root, "MinecraftModConventions", None, {}), [])
            self.assertEqual(len(conventions_check.check(root, "Mod", None, {})), 1)

    def test_a_listed_exception_silences_only_its_doc(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, {"docs/keep-history.md": "# K\nText.", "docs/RELEASE.md": "# R\nText."})
            write_icon(root)
            problems = conventions_check.check(root, "Mod", None, {"Mod": {"docs/keep-history.md": "own page"}})
            self.assertEqual([problem.split(" ", 1)[0] for problem in problems], ["docs/RELEASE.md"])


    def test_the_shipped_exceptions_keep_twitchplaysminecraft_modrinth_page(self) -> None:
        exceptions = json.loads(conventions_check.EXCEPTIONS_FILE.read_text(encoding="utf-8"))
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, {"docs/MODRINTH.md": "# Modrinth publishing\nOwn page."})
            write_icon(root)
            self.assertEqual(conventions_check.check(root, "TwitchPlaysMinecraft", None, exceptions), [])
            self.assertEqual(len(conventions_check.check(root, "OtherMod", None, exceptions)), 1)


class IconTest(unittest.TestCase):
    def test_valid_docs_icon_and_matching_in_jar_icons_pass_in_every_module(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_icon(root, modules=(
                "src/main",
                "common/src/main",
                "fabric/src/gametest",
                "neoforge/src/main",
            ))
            self.assertEqual(conventions_check.icon_problems(root), [])

    def test_missing_docs_icon_and_missing_in_jar_icon_are_reported(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.assertEqual(
                conventions_check.icon_problems(root),
                [
                    "docs/icon/icon.png is missing",
                    "no in-jar icon found at src/*/resources/assets/<modid>/icon.png",
                ],
            )

    def test_wrong_dimensions_invalid_data_and_oversized_icon_are_reported(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_icon(root, png_bytes(256, 256))
            self.assertEqual(
                conventions_check.icon_problems(root),
                ["docs/icon/icon.png is 256x256, must be 512x512"],
            )
            write_icon(root, b"not a png")
            self.assertEqual(
                conventions_check.icon_problems(root),
                ["docs/icon/icon.png is not a valid PNG"],
            )
            write_icon(root, png_bytes(512, 512, padding=conventions_check.ICON_MAX_BYTES))
            self.assertEqual(
                conventions_check.icon_problems(root),
                [f"docs/icon/icon.png is {len(png_bytes(512, 512, padding=conventions_check.ICON_MAX_BYTES))} bytes, the maximum is {conventions_check.ICON_MAX_BYTES}"],
            )

    def test_every_in_jar_icon_must_match_the_docs_icon(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_icon(root, modules=("common/src/main",))
            other = root / "fabric/src/gametest/resources/assets/fixturemod/icon.png"
            other.parent.mkdir(parents=True)
            other.write_bytes(png_bytes(512, 512, padding=1))
            problems = conventions_check.icon_problems(root)
            self.assertEqual(len(problems), 1)
            self.assertTrue(
                problems[0].startswith("fabric/src/gametest/resources/assets/fixturemod/icon.png is not byte-identical to docs/icon/icon.png")
            )
            self.assertIn("sha256 ", problems[0])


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
            write_icon(repo)
            write(repo, {".github/workflows/release.yml": "own", "LICENSE": "own", "todo.md": ""})
            problems = conventions_check.check(
                repo, "Mod", template, {"Mod": {".github/workflows/release.yml": "own release flow"}}
            )
            self.assertEqual(len(problems), 2)
            self.assertTrue(problems[0].startswith("todo.md"))
            self.assertTrue(problems[1].startswith("LICENSE"))

    def test_without_a_template_local_lists_and_icons_are_checked(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.assertEqual(
                conventions_check.check(root, "Mod", None, {}),
                [
                    "docs/icon/icon.png is missing",
                    "no in-jar icon found at src/*/resources/assets/<modid>/icon.png",
                ],
            )
            write_icon(root)
            self.assertEqual(conventions_check.check(root, "Mod", None, {}), [])


if __name__ == "__main__":
    unittest.main()
