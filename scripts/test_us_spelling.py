import subprocess
import tempfile
import unittest
from pathlib import Path

import us_spelling


class SpellingTest(unittest.TestCase):
    def test_words_keep_their_case_and_their_endings(self):
        for british, american in {
            "Armour Info HUD": "Armor Info HUD", "coloured, COLOUR": "colored, COLOR", "centred at the centre": "centered at the center",
            "initialising the licence": "initializing the license", "Discoloured greys": "Discolored grays",
            "a catalogued neighbourhood, metred": "a cataloged neighborhood, metered", "optimised organisations": "optimized organizations",
        }.items():
            self.assertEqual(us_spelling.american(british), american)

    def test_like_looking_words_stay(self):
        for text in ("enter the parameter", "an optimistic organism", "a greyhound", "ArmourInfo", "advise and promise", "obey", "a colossal metric"):
            self.assertEqual(us_spelling.american(text), text)

    def test_code_and_links_in_a_readme_stay(self):
        text = "`textColour` in [my colour](docs/colour.md), see https://example.org/colour"
        self.assertEqual(us_spelling.american_prose(text), text.replace("my colour", "my color"))

    def test_only_shown_strings_of_java_change(self):
        text = 'load("colour", "TEXT_COLOUR"); show("Text colour", "Armour"); int armour = 1; // the armour'
        self.assertEqual(us_spelling.american_java(text),
                         'load("colour", "TEXT_COLOUR"); show("Text color", "Armor"); int armour = 1; // the armour')

    def test_comments_and_characters_of_java_stay(self):
        for text in ("""show('"' + colour + '"')""", '// shows "Text colour"', '/* "Text\ncolour" */ int a;'):
            self.assertEqual(us_spelling.american_java(text), text)

    def test_a_text_block_changes(self):
        self.assertEqual(us_spelling.american_java('show("""\n  The colour\n  of it.""");'),
                         'show("""\n  The color\n  of it.""");')

    def test_a_json_key_in_a_text_block_stays(self):
        self.assertEqual(us_spelling.american_java('show("""{"colour": "Dark colour"}""");'),
                         'show("""{"colour": "Dark color"}""");')

    def test_a_translation_key_stays(self):
        self.assertEqual(us_spelling.rewritten("a/lang/en_us.json", '{"option.textColour":"Text Colour"}'),
                         '{"option.textColour":"Text Color"}')

    def test_a_repository_is_checked_and_fixed_with_its_tests(self):
        with tempfile.TemporaryDirectory() as folder:
            repo = Path(folder)
            for path in ("common/src/main/java/Shown.java", "fabric/src/gametest/java/Expects.java"):
                (repo / path).parent.mkdir(parents=True)
                (repo / path).write_text('String text = "Text colour";\r\n', newline="")
            subprocess.run(["git", "init", "-q"], cwd=repo, check=True)
            subprocess.run(["git", "add", "."], cwd=repo, check=True)
            found = us_spelling.problems(repo)
            self.assertEqual(len(found), 1)
            self.assertTrue(found[0].startswith("common/src/main/java/Shown.java:1 "))
            self.assertEqual(len(us_spelling.fix(repo)), 2)
            self.assertEqual((repo / "common/src/main/java/Shown.java").read_bytes(), b'String text = "Text color";\r\n')
            self.assertEqual(us_spelling.problems(repo), [])


if __name__ == "__main__":
    unittest.main()
