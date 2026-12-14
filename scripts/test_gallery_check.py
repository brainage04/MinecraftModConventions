from __future__ import annotations

import tempfile
import unittest
from pathlib import Path

import gallery_check

CONFORMING_JAVA = """
class DemoGallery {
    private static final int GALLERY_GUI_SCALE = 3;
    private static final int GALLERY_SIMULATION_DISTANCE = 8;
    private static final int TIME_SUNSET = 12800;
    void run(int ticks) {
        client.options.guiScale().set(GALLERY_GUI_SCALE);
        client.options.renderDistance().set(32);
        client.options.fov().set(70);
        properties.setProperty("view-distance", Integer.toString(32));
        command("time set " + ticks);
        command("time set noon");
    }
}
"""
CONFORMING_GRADLE = """
def galleryDistance = 32
tasks.register('prepareGalleryRun') {
	doLast {
		options.put("renderDistance", "${galleryDistance}")
		options.put("chatWidth", "1.0")
		options.put("mipmapLevels", "4")
	}
}
tasks.register('somethingElse') {
	options.put("renderDistance", "12")
}
"""


class GalleryCheckTest(unittest.TestCase):
    def setUp(self) -> None:
        self.tmp = tempfile.TemporaryDirectory()
        self.addCleanup(self.tmp.cleanup)
        self.repo = Path(self.tmp.name)
        self.java = self.repo / "fabric/src/recording/java/DemoGallery.java"
        self.java.parent.mkdir(parents=True)
        (self.repo / "fabric/build.gradle").write_text(CONFORMING_GRADLE, encoding="utf-8")
        self.java.write_text(CONFORMING_JAVA, encoding="utf-8")

    def problems(self, exceptions: dict | None = None) -> list[str]:
        return gallery_check.check(self.repo, "Demo", exceptions or {})

    def test_a_mod_on_the_preset_passes_and_a_build_task_outside_the_gallery_is_ignored(self) -> None:
        self.assertEqual([], self.problems())

    def test_a_different_distance_is_reported_with_its_line_and_the_preset_value(self) -> None:
        self.java.write_text(CONFORMING_JAVA.replace("set(32)", "set(16)"), encoding="utf-8")

        self.assertEqual(
            ["Demo: fabric/src/recording/java/DemoGallery.java:8 renderDistance 16 differs from the preset's 32"],
            self.problems())

    def test_a_constant_is_followed_to_its_value_and_a_gradle_variable_too(self) -> None:
        self.java.write_text(CONFORMING_JAVA.replace("GALLERY_GUI_SCALE = 3", "GALLERY_GUI_SCALE = 2"), encoding="utf-8")
        gradle = self.repo / "fabric/build.gradle"
        gradle.write_text(CONFORMING_GRADLE.replace("galleryDistance = 32", "galleryDistance = 10"), encoding="utf-8")

        found = self.problems()

        self.assertEqual(2, len(found), found)
        self.assertIn("guiScale 2 differs", found[0])
        self.assertIn("fabric/build.gradle:5 renderDistance 10 differs", found[1])

    def test_a_time_that_is_not_sunrise_daytime_or_sunset_is_reported_and_noon_is_daytime(self) -> None:
        self.java.write_text(CONFORMING_JAVA.replace("TIME_SUNSET = 12800", "TIME_MORNING = 3400"), encoding="utf-8")

        found = self.problems()

        self.assertEqual(1, len(found), found)
        self.assertIn("time 3400 is not one of ['12800', '23200', '6000']", found[0])

    def test_a_chat_narrower_than_the_game_default_is_reported(self) -> None:
        gradle = self.repo / "fabric/build.gradle"
        gradle.write_text(CONFORMING_GRADLE.replace('"1.0"', '"0.64"'), encoding="utf-8")

        self.assertIn("chatWidth 0.64 differs from the preset's 1.0", self.problems()[0])

    def test_an_unknown_constant_is_unresolved_rather_than_passing(self) -> None:
        self.java.write_text(CONFORMING_JAVA.replace("set(32)", "set(MISSING_DISTANCE)"), encoding="utf-8")

        self.assertIn("renderDistance unresolved", self.problems()[0])

    def test_a_listed_setting_is_skipped_for_that_mod_only(self) -> None:
        self.java.write_text(CONFORMING_JAVA.replace("set(70)", "set(42)"), encoding="utf-8")

        self.assertEqual([], self.problems({"Demo": {"fov": "close-up shot"}}))
        self.assertEqual(1, len(self.problems({"Other": {"fov": "close-up shot"}})))

    def test_the_table_lists_every_setting_with_its_value(self) -> None:
        rows = gallery_check.table(self.repo, "Demo")

        self.assertIn("Demo\tfabric/src/recording/java/DemoGallery.java:8\trenderDistance\t32", rows)
        self.assertIn("Demo\tfabric/build.gradle:6\tchatWidth\t1.0", rows)


if __name__ == "__main__":
    unittest.main()
