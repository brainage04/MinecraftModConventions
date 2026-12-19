from __future__ import annotations

import json
import struct
import sys
import tempfile
import unittest
import zlib
from pathlib import Path

sys.path.insert(0, str(Path(__file__).resolve().parent))

import conventions_check


def write(root: Path, files: dict[str, str]) -> None:
    for relative, text in files.items():
        path = root / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_text(text, encoding="utf-8")


def write_bytes(root: Path, files: dict[str, bytes]) -> None:
    for relative, content in files.items():
        path = root / relative
        path.parent.mkdir(parents=True, exist_ok=True)
        path.write_bytes(content)


def png_bytes(
    width: int = 512,
    height: int = 512,
    *,
    bit_depth: int = 8,
    colour_type: int = 6,
    interlace: int = 0,
    padding: int = 0,
) -> bytes:
    def chunk(kind: bytes, data: bytes) -> bytes:
        return struct.pack(">I", len(data)) + kind + data + struct.pack(">I", zlib.crc32(kind + data) & 0xffffffff)

    channels = {0: 1, 2: 3, 4: 2, 6: 4}.get(colour_type, 4)
    row = b"\x00" + b"\x00" * (width * channels * max(1, bit_depth // 8))
    header = struct.pack(">IIBBBBB", width, height, bit_depth, colour_type, 0, 0, interlace)
    parts = [b"\x89PNG\r\n\x1a\n", chunk(b"IHDR", header), chunk(b"IDAT", zlib.compress(row * height))]
    if padding:
        parts.append(chunk(b"tEXt", b"note\x00" + b"a" * padding))
    parts.append(chunk(b"IEND", b""))
    return b"".join(parts)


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
            self.assertEqual(conventions_check.history_docs(root), ["docs/History.md is a history doc (migration, move, rename or history): delete it, current behaviour only"])
            self.assertEqual(conventions_check.check(root, "MinecraftModConventions", None, {}), [])
            self.assertEqual(len(conventions_check.check(root, "Mod", None, {})), 1)

    def test_a_listed_exception_silences_only_its_doc(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, {"docs/keep-history.md": "# K\nText.", "docs/RELEASE.md": "# R\nText."})
            problems = conventions_check.check(root, "Mod", None, {"Mod": {"docs/keep-history.md": "own page"}})
            self.assertEqual([problem.split(" ", 1)[0] for problem in problems], ["docs/RELEASE.md"])


    def test_the_shipped_exceptions_keep_twitchplaysminecraft_modrinth_page(self) -> None:
        exceptions = json.loads(conventions_check.EXCEPTIONS_FILE.read_text(encoding="utf-8"))
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, {"docs/MODRINTH.md": "# Modrinth publishing\nOwn page."})
            self.assertEqual(conventions_check.check(root, "TwitchPlaysMinecraft", None, exceptions), [])
            self.assertEqual(len(conventions_check.check(root, "OtherMod", None, exceptions)), 1)


class IconTest(unittest.TestCase):
    def problems(self, files: dict[str, bytes]) -> list[str]:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_bytes(root, files)
            return conventions_check.icon_problems(root)

    def test_docs_icon_and_in_jar_copies_must_be_identical_512_pngs(self) -> None:
        icon = png_bytes()
        self.assertEqual(self.problems({
            "docs/icon/icon.png": icon,
            "common/src/main/resources/assets/mod/icon.png": icon,
            "fabric/src/gametest/resources/assets/mod/icon.png": icon,
            "src/main/resources/assets/mod/icon.png": icon,
        }), [])

    def test_in_jar_copy_with_different_bytes_is_reported(self) -> None:
        problems = self.problems({
            "docs/icon/icon.png": png_bytes(),
            "src/main/resources/assets/mod/icon.png": png_bytes(padding=4),
            "build/resources/main/assets/mod/icon.png": png_bytes(padding=8),
        })
        self.assertEqual(
            problems,
            ["src/main/resources/assets/mod/icon.png differs from docs/icon/icon.png"],
        )

    def test_wrong_size_colour_type_and_size_limit_are_reported(self) -> None:
        self.assertIn("1024x1024", self.problems({
            "docs/icon/icon.png": png_bytes(1024, 1024),
            "src/main/resources/assets/mod/icon.png": png_bytes(1024, 1024),
        })[0])
        self.assertIn("8-bit RGBA", self.problems({
            "docs/icon/icon.png": png_bytes(colour_type=2),
            "src/main/resources/assets/mod/icon.png": png_bytes(colour_type=2),
        })[0])
        self.assertIn("exceeding the 524288-byte", self.problems({
            "docs/icon/icon.png": png_bytes(padding=525000),
            "src/main/resources/assets/mod/icon.png": png_bytes(padding=525000),
        })[0])
        self.assertIn("not a PNG", self.problems({
            "docs/icon/icon.png": b"not a png",
        })[0])

    def test_numeric_thumbnail_is_not_an_edition_variant(self) -> None:
        icon = png_bytes()
        self.assertEqual(self.problems({
            "docs/icon/icon.png": icon,
            "docs/icon/icon-128.png": png_bytes(128, 128),
            "src/main/resources/assets/mod/icon.png": icon,
        }), [])

    def test_docs_icon_without_in_jar_copy_is_reported(self) -> None:
        self.assertEqual(
            self.problems({"docs/icon/icon.png": png_bytes()}),
            ["docs/icon/icon.png has no in-jar assets/<mod_id>/icon.png copy"],
        )

    def test_variant_docs_icon_matches_only_its_edition(self) -> None:
        full = png_bytes()
        speedrun = png_bytes(padding=4)
        files = {
            "docs/icon/icon.png": full,
            "docs/icon/icon-speedrun.png": speedrun,
            "full/src/main/resources/assets/mod/icon.png": full,
            "speedrun/src/main/resources/assets/mod/icon.png": speedrun,
        }
        self.assertEqual(self.problems(files), [])
        files["speedrun/src/main/resources/assets/mod/icon.png"] = full
        self.assertEqual(
            self.problems(files),
            ["speedrun/src/main/resources/assets/mod/icon.png differs from docs/icon/icon-speedrun.png"],
        )

    def test_exception_silences_only_its_icon_path(self) -> None:
        icon = png_bytes()
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write_bytes(root, {
                "docs/icon/icon.png": icon,
                "src/main/resources/assets/mod/icon.png": png_bytes(padding=4),
                "common/src/main/resources/assets/mod/icon.png": png_bytes(padding=8),
            })
            problems = conventions_check.check(
                root,
                "Mod",
                None,
                {"Mod": {"src/main/resources/assets/mod/icon.png": "pending regeneration"}},
            )
            self.assertEqual(
                [problem.split(" ", 1)[0] for problem in problems],
                ["common/src/main/resources/assets/mod/icon.png"],
            )

    def test_missing_docs_icon_is_not_checked(self) -> None:
        self.assertEqual(self.problems({"src/main/resources/assets/mod/icon.png": png_bytes()}), [])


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

    def test_without_a_template_only_the_local_lists_count(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            self.assertEqual(conventions_check.check(root, "Mod", None, {}), [])


if __name__ == "__main__":
    unittest.main()
