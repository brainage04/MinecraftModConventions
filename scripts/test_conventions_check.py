from __future__ import annotations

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


class LocalListsTest(unittest.TestCase):
    def test_todo_and_notes_files_at_the_root_and_in_docs_are_found(self) -> None:
        with tempfile.TemporaryDirectory() as tmp:
            root = Path(tmp)
            write(root, {"todo.md": "", "TODO.md": "", "docs/Notes.txt": "", "docs/todo-2026.md": "", "README.md": "", "docs/design.md": "", "src/todo.md": ""})
            self.assertEqual(
                sorted(conventions_check.local_lists(root)),
                ["TODO.md", "docs/Notes.txt", "docs/todo-2026.md", "todo.md"],
            )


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
