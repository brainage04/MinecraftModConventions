from __future__ import annotations

import json
import tempfile
import unittest
from pathlib import Path

import gallery_check
import verify_recording

CONFORMING_JAVA = """
class DemoGallery {
    private static final int GALLERY_GUI_SCALE = 3;
    private static final int TIME_SUNSET = 12800;
    void run(int ticks) {
        client.options.guiScale().set(GALLERY_GUI_SCALE);
        context.runOnClient(client -> client.options.renderDistance().set(32));
        client.options.fov().set(70);
        client.options.cloudStatus().set(CloudStatus.FANCY);
        properties.setProperty("view-distance", Integer.toString(32));
        properties.setProperty(
                "simulation-distance", Integer.toString(8));
        command("time set " + ticks);
        command("time set noon");
        clockManager.moveToTimeMarker(clock, ClockTimeMarkers.NOON);
    }
    void shoot() {
        run(TIME_SUNSET);
    }
}
"""
CONFORMING_GRADLE = """
def galleryDistance = 32
tasks.register('prepareGalleryRun') {
	doLast {
		options.put("renderDistance", "${galleryDistance}")
		options.put("chatWidth", "1.0")
		options.put("renderClouds", "\\"true\\"")
		options.put("fov", "0.0")
		options.put("preferredGraphicsBackend", "\\"opengl\\"")
		'mipmapLevels:4',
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
        self.gradle = self.repo / "fabric/build.gradle"
        self.gradle.write_text(CONFORMING_GRADLE, encoding="utf-8")
        self.java.write_text(CONFORMING_JAVA, encoding="utf-8")

    def problems(self, exceptions: dict | None = None) -> list[str]:
        return gallery_check.check(self.repo, "Demo", exceptions or {})

    def java_with(self, old: str, new: str) -> None:
        self.assertIn(old, CONFORMING_JAVA)
        self.java.write_text(CONFORMING_JAVA.replace(old, new), encoding="utf-8")

    def gradle_with(self, old: str, new: str) -> None:
        self.assertIn(old, CONFORMING_GRADLE)
        self.gradle.write_text(CONFORMING_GRADLE.replace(old, new), encoding="utf-8")

    def test_gallery_and_recording_checks_accept_the_runtime_and_plugin_settings(self) -> None:
        root = Path(__file__).resolve().parents[1]
        runtime = verify_recording.parse_options_file(root / "src/test/resources/gallery-runtime.txt")
        options = verify_recording.parse_options_file(
            root / "gradle-plugin/production-gametests/src/test/resources/gallery-options.txt")
        video = verify_recording.build_parser().parse_args(["take.mp4"])
        self.assertEqual((video.width, video.height, video.fps, video.gui_scale),
                         tuple(int(options[key]) for key in ("overrideWidth", "overrideHeight", "maxFps", "guiScale")))
        self.assertEqual(video.fov, int(runtime["fov"]))
        self.assertEqual(runtime["view-distance"], options["renderDistance"])
        self.assertEqual(runtime["simulation-distance"], options["simulationDistance"])
        for key in ("guiScale", "chatWidth", "biomeBlendRadius", "mipmapLevels", "entityDistanceScaling"):
            self.assertEqual(runtime[key], options[key], key)
        for key, value in (runtime | options).items():
            if key not in ("overrideWidth", "overrideHeight", "maxFps"):
                self.assertIsNone(gallery_check.difference(key, value), key)

    def test_a_mod_on_the_preset_passes_and_a_build_task_outside_the_gallery_is_ignored(self) -> None:
        self.assertEqual([], self.problems())

    def test_a_different_distance_inside_a_lambda_is_reported_with_its_line(self) -> None:
        self.java_with("set(32));", "set(16));")

        self.assertEqual(
            ["Demo: fabric/src/recording/java/DemoGallery.java:7 renderDistance 16 differs from the preset's 32"],
            self.problems())

    def test_a_server_property_split_over_two_lines_is_read(self) -> None:
        self.java_with('"simulation-distance", Integer.toString(8)', '"simulation-distance", Integer.toString(5)')

        self.assertEqual(
            ["Demo: fabric/src/recording/java/DemoGallery.java:11 simulation-distance 5 differs from the preset's 8"],
            self.problems())

    def test_a_server_that_sets_a_view_distance_and_no_simulation_distance_is_reported(self) -> None:
        self.java_with('        properties.setProperty(\n                "simulation-distance", Integer.toString(8));\n', "")

        self.assertEqual(1, len(self.problems()))
        self.assertIn("simulation-distance is not set", self.problems()[0])

    def test_a_constant_and_a_gradle_variable_are_followed_to_their_values(self) -> None:
        self.java_with("GALLERY_GUI_SCALE = 3", "GALLERY_GUI_SCALE = 2")
        self.gradle_with("galleryDistance = 32", "galleryDistance = 10")

        found = self.problems()

        self.assertEqual(2, len(found), found)
        self.assertIn("guiScale 2 differs", found[0])
        self.assertIn("fabric/build.gradle:5 renderDistance 10 differs", found[1])

    def test_a_local_variable_is_unresolved_rather_than_dropped(self) -> None:
        self.java_with("set(70)", "set(viewFov)")

        self.assertIn("fov unresolved (viewFov)", self.problems()[0])

    def test_a_time_that_is_not_sunrise_daytime_or_sunset_is_reported(self) -> None:
        self.java_with("TIME_SUNSET = 12800", "TIME_SUNSET = 3400")
        self.assertIn("time 3400 is not one of ['12800', '23200', '6000']", self.problems()[0])

    def test_a_time_marker_other_than_noon_is_reported(self) -> None:
        self.java_with("ClockTimeMarkers.NOON", "ClockTimeMarkers.DAY")

        self.assertIn("time 1000 is not one of", self.problems()[0])

    def test_a_serialized_fov_is_decoded_like_the_game_does(self) -> None:
        self.gradle_with('"fov", "0.0"', '"fov", "0.5"')

        self.assertIn("fov 90 differs from the preset's 70", self.problems()[0])

    def test_a_narrower_chat_and_clouds_off_are_reported_in_both_gradle_formats(self) -> None:
        changed = CONFORMING_GRADLE.replace('"1.0")', '"0.64")').replace(
                '\t\t\'mipmapLevels:4\',', '\t\t\'mipmapLevels:4\',\n\t\t\'renderClouds:"false"\',')
        self.gradle.write_text(changed, encoding="utf-8")

        found = self.problems()

        self.assertEqual(2, len(found), found)
        self.assertIn("chatWidth 0.64 differs from the preset's 1.0", found[0])
        self.assertIn("renderClouds false differs from the preset's true", found[1])

    def test_clouds_turned_off_in_java_are_reported(self) -> None:
        self.java_with("CloudStatus.FANCY", "CloudStatus.OFF")

        self.assertIn("renderClouds false differs from the preset's true", self.problems()[0])

    def test_an_exception_covers_only_its_listed_values_for_that_mod(self) -> None:
        exceptions = {"Demo": {"fov": {"values": ["60"], "reason": "Thomas chose FOV 60 for close-ups on 14 Dec 2026 (A-5531)"}}}
        self.java_with("set(70)", "set(60)")

        self.assertEqual([], self.problems(exceptions))
        self.java_with("set(70)", "set(50)")
        self.assertEqual(1, len(self.problems(exceptions)))
        self.assertEqual(1, len(self.problems({"Other": exceptions["Demo"]})))

    def test_a_literal_passed_to_the_time_helper_is_checked_at_its_call(self) -> None:
        self.java_with("run(TIME_SUNSET);", "run(3400);")

        self.assertEqual(
            ["Demo: fabric/src/recording/java/DemoGallery.java:18 time time 3400 is not one of ['12800', '23200', '6000']"],
            self.problems())

    def test_a_time_passed_through_two_helpers_is_followed_to_the_outer_call(self) -> None:
        self.java.write_text(
            CONFORMING_JAVA.replace("run(TIME_SUNSET);", "stage(3400);").replace(
                "void shoot() {", "void stage(int when) {\n        run(when);\n    }\n    void shoot() {"),
            encoding="utf-8")

        self.assertIn("time 3400 is not one of", " ".join(self.problems()))

    def test_a_time_helper_nobody_calls_is_unresolved_rather_than_passing(self) -> None:
        self.java_with("run(TIME_SUNSET);", "")

        self.assertIn("time unresolved (ticks)", self.problems()[0])

    def test_a_serialized_fov_is_truncated_the_way_the_game_does(self) -> None:
        self.gradle_with('"fov", "0.0"', '"fov", "-0.01"')

        self.assertIn("fov 69 differs from the preset's 70", self.problems()[0])

    def test_a_vulkan_backend_in_either_gradle_format_is_reported(self) -> None:
        self.gradle_with('"\\"opengl\\""', '"\\"vulkan\\""')
        self.assertIn("preferredGraphicsBackend vulkan differs from the preset's opengl", self.problems()[0])

        self.gradle.write_text(CONFORMING_GRADLE.replace("\t\t'mipmapLevels:4',", "\t\t'mipmapLevels:4',\n\t\t'preferredGraphicsBackend:\"vulkan\"',"), encoding="utf-8")
        self.assertIn("preferredGraphicsBackend vulkan differs", self.problems()[0])

    def test_an_exception_for_one_constant_does_not_cover_another_that_has_the_same_value(self) -> None:
        exceptions = {"Demo": {"fov": {"values": ["60"], "expressions": ["CLOSEUP_FOV"], "reason": "Thomas chose FOV 60 for close-ups on 14 Dec 2026 (A-5531)"}}}
        constants = "    private static final int GALLERY_GUI_SCALE = 3;\n    private static final int CLOSEUP_FOV = 60;\n    private static final int NORMAL_FOV = 60;"
        with_constants = CONFORMING_JAVA.replace("    private static final int GALLERY_GUI_SCALE = 3;", constants)
        self.java.write_text(with_constants.replace("set(70)", "set(CLOSEUP_FOV)"), encoding="utf-8")

        self.assertEqual([], self.problems(exceptions))
        self.java.write_text(with_constants.replace("set(70)", "set(NORMAL_FOV)"), encoding="utf-8")
        self.assertEqual(1, len(self.problems(exceptions)))

    def test_the_approved_hud_gui_scale_passes_only_for_brainagehud_at_scale_2(self) -> None:
        exceptions = json.loads(gallery_check.EXCEPTIONS_FILE.read_text(encoding="utf-8"))
        self.java_with("GALLERY_GUI_SCALE = 3", "GALLERY_GUI_SCALE = 2")
        self.gradle_with('options.put("chatWidth", "1.0")', 'options.put("chatWidth", "1.0")\n\t\t\'guiScale:2\',')

        self.assertEqual([], gallery_check.check(self.repo, "BrainageHUD", exceptions))
        self.assertEqual(2, len(gallery_check.check(self.repo, "Demo", exceptions)))

        self.java_with("GALLERY_GUI_SCALE = 3", "GALLERY_GUI_SCALE = 4")
        self.assertEqual(1, len(gallery_check.check(self.repo, "BrainageHUD", exceptions)))

    def test_a_gradle_put_with_single_quotes_or_a_bare_variable_is_not_skipped(self) -> None:
        self.gradle_with('options.put("chatWidth", "1.0")', "options.put('renderDistance', '12')")
        self.assertEqual(
            ["Demo: fabric/build.gradle:6 renderDistance 12 differs from the preset's 32"], self.problems())

        self.gradle_with('options.put("chatWidth", "1.0")', 'options.put("renderDistance", distance)')
        self.assertEqual(["Demo: fabric/build.gradle:6 renderDistance unresolved (distance)"], self.problems())

        self.gradle_with('options.put("chatWidth", "1.0")', "options.put('renderDistance', '32')")
        self.assertEqual([], self.problems())

    def test_a_double_quoted_option_line_is_read(self) -> None:
        self.gradle_with("\t\t'mipmapLevels:4',", '\t\t"mipmapLevels:2",')

        self.assertIn("mipmapLevels 2 differs from the preset's 4", self.problems()[0])

    def test_a_constant_that_is_not_passed_to_a_time_command_is_not_a_time_of_day(self) -> None:
        self.java_with(
            "    private static final int TIME_SUNSET = 12800;",
            "    private static final int TIME_SUNSET = 12800;\n    private static final int FRAME_TIME = 40;")

        self.assertEqual([], self.problems())

    def test_a_wrong_constant_passed_to_a_world_time_helper_is_reported(self) -> None:
        self.java_with(
            "        run(TIME_SUNSET);",
            "        run(TIME_SUNSET);\n        setWorldTime(server, TIME_NINE);")
        self.java.write_text(
            self.java.read_text(encoding="utf-8").replace(
                "    void shoot() {", "    private static final int TIME_NINE = 9000;\n    void shoot() {"),
            encoding="utf-8")

        found = self.problems()

        self.assertEqual(1, len(found), found)
        self.assertIn("time 9000 is not one of", found[0])

    def test_fast_clouds_are_not_the_presets_fancy_clouds(self) -> None:
        self.java_with("CloudStatus.FANCY", "CloudStatus.FAST")

        self.assertIn("renderClouds fast differs from the preset's true", self.problems()[0])

    def test_the_presets_own_constants_resolve_to_its_values(self) -> None:
        self.java_with("set(70)", "set(GalleryPreset.FOV)")
        self.assertEqual([], self.problems())

        self.java_with('"time set " + ticks', '"time set " + GalleryPreset.TimeOfDay.SUNRISE.dayTime()')
        self.assertEqual([], self.problems())

        self.java_with("Integer.toString(32)", "Integer.toString(GalleryPreset.VANILLA_DISTANCE_CHUNKS)")
        self.assertEqual([], self.problems())

    def test_a_qualified_world_time_call_is_checked(self) -> None:
        self.java_with("        run(TIME_SUNSET);", "        run(TIME_SUNSET);\n        this.setWorldTime(server, 9000);")

        self.assertIn("time 9000 is not one of", self.problems()[0])

    def test_a_semicolon_after_a_gradle_put_does_not_hide_it(self) -> None:
        self.gradle_with('options.put("chatWidth", "1.0")', 'options.put("renderDistance", "12");')

        self.assertIn("renderDistance 12 differs", self.problems()[0])

    def test_a_gradle_put_inside_a_one_line_closure_is_not_skipped(self) -> None:
        self.gradle_with('options.put("chatWidth", "1.0")', 'doLast { options.put("renderDistance", "12") }')

        self.assertIn("renderDistance 12 differs", self.problems()[0])

    def test_a_missing_exceptions_file_fails_the_command_line(self) -> None:
        original = gallery_check.EXCEPTIONS_FILE
        gallery_check.EXCEPTIONS_FILE = self.repo / "missing-exceptions.json"
        self.addCleanup(setattr, gallery_check, "EXCEPTIONS_FILE", original)

        self.assertEqual(2, gallery_check.main([str(self.repo)]))

    def test_the_table_lists_every_setting_with_its_value(self) -> None:
        rows = gallery_check.table(self.repo, "Demo")

        self.assertIn("Demo\tfabric/src/recording/java/DemoGallery.java:7\trenderDistance\t32", rows)
        self.assertIn("Demo\tfabric/build.gradle:6\tchatWidth\t1.0", rows)


if __name__ == "__main__":
    unittest.main()
