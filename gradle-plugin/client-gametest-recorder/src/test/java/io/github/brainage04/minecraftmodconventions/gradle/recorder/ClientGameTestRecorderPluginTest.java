package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientGameTestRecorderPluginTest {
    @Test
    void theFilmIncludesTheCommonAdvancementsButNotRecipeUnlocks(@TempDir Path dir) throws Exception {
        Project root = ProjectBuilder.builder().withProjectDir(dir.toFile()).build();
        Project common = ProjectBuilder.builder().withParent(root).withName("common").build();
        Project fabric = ProjectBuilder.builder().withParent(root).withName("fabric").build();
        Path data = common.getProjectDir().toPath().resolve("src/main/resources/data/ice_skates/advancement");
        for (String file : List.of("root.json", "combat/skate_by_shooting.json", "recipes/ice_skates.json")) {
            Files.createDirectories(data.resolve(file).getParent());
            Files.writeString(data.resolve(file), "{\"display\":{}}");
        }
        assertEquals("-Dminecraftmodconventions.clientGameTestRecorder.advancements=ice_skates:combat/skate_by_shooting,ice_skates:root",
                ClientGameTestRecorderPlugin.advancements(fabric));
        Files.writeString(data.resolve("root.json"), "{\"display\":{\"announce_to_chat\":false}}");
        Files.writeString(data.resolve("combat/skate_by_shooting.json"), "{}");
        assertEquals("-Dminecraftmodconventions.clientGameTestRecorder.advancements=!ice_skates:combat/skate_by_shooting,!ice_skates:root",
                ClientGameTestRecorderPlugin.advancements(fabric));
    }

    @Test
    void aSwitchAcceptsTheSpellingsTheOtherSwitchesDo() {
        for (String on : new String[] {"1", "true", "TRUE", "yes", "on", " true"}) {
            assertTrue(ClientGameTestRecorderPlugin.truthy(on), on);
        }
        for (String off : new String[] {"0", "false", "no", "off", "", null}) {
            assertFalse(ClientGameTestRecorderPlugin.truthy(off), String.valueOf(off));
        }
    }

    @Test
    void aBlankCaptureSourceSelectsTheGameCaptureDefault() {
        assertTrue(ClientGameTestRecorderPlugin.gameCapture(null));
        assertTrue(ClientGameTestRecorderPlugin.gameCapture(""));
        assertTrue(ClientGameTestRecorderPlugin.gameCapture("   "));
        assertTrue(ClientGameTestRecorderPlugin.gameCapture("game"));
        assertFalse(ClientGameTestRecorderPlugin.gameCapture("x11grab"));
        assertThrows(GradleException.class, () -> ClientGameTestRecorderPlugin.gameCapture("pipewire"));
    }

    @Test
    void rootProjectUsesUnqualifiedRunTaskName() {
        assertEquals("runClientGameTest", ClientGameTestRecorderPlugin.clientGameTestTaskPath(":"));
    }

    @Test
    void subprojectUsesQualifiedRunTaskPath() {
        assertEquals(":fabric:runClientGameTest", ClientGameTestRecorderPlugin.clientGameTestTaskPath(":fabric"));
    }

    @Test
    void subprojectRunDirectoryIsRelativeToTheSubproject(@TempDir Path temporaryDirectory) throws Exception {
        Path rootDirectory = Files.createDirectory(temporaryDirectory.resolve("mod"));
        Project rootProject = ProjectBuilder.builder().withProjectDir(rootDirectory.toFile()).build();
        Path projectDirectory = Files.createDirectory(rootDirectory.resolve("fabric"));
        Project subproject = ProjectBuilder.builder()
                .withName("fabric")
                .withProjectDir(projectDirectory.toFile())
                .withParent(rootProject)
                .build();

        assertEquals(
                "build/run/clientGameTest",
                ClientGameTestRecorderPlugin.clientGameTestRunDirectory(
                        subproject,
                        projectDirectory.resolve("build/run/clientGameTest").toFile()
                )
        );
    }

    @Test
    void everyPropertyTheOuterBuildWasStartedWithReachesTheChildBuild(@TempDir Path temporaryDirectory) {
        Project project = ProjectBuilder.builder().withProjectDir(temporaryDirectory.toFile()).build();
        project.getGradle().getStartParameter().setProjectProperties(new LinkedHashMap<>(Map.of(
                "minecraft_version", "26.3", "strictQuality", "false")));
        project.getGradle().getStartParameter().setOffline(true);

        List<String> arguments = ChildBuildArguments.from(project, "recordingAudioDevice", null);

        assertTrue(arguments.contains("--offline"), arguments.toString());
        assertTrue(arguments.contains("-Pminecraft_version=26.3"), arguments.toString());
        assertTrue(arguments.contains("-PstrictQuality=false"), arguments.toString());
    }

    @Test
    void theRuntimeHelperVersionTheBuildResolvedBeatsTheCommandLineAndIsGivenOnce(@TempDir Path temporaryDirectory) {
        Project project = ProjectBuilder.builder().withProjectDir(temporaryDirectory.toFile()).build();
        project.getGradle().getStartParameter().setProjectProperties(
                new LinkedHashMap<>(Map.of("minecraftmodconventions_version", "3.6.0")));

        List<String> arguments = ChildBuildArguments.from(project, "recordingAudioDevice", "3.8.1");

        assertTrue(arguments.contains("-Pminecraftmodconventions_version=3.8.1"), arguments.toString());
        assertEquals(1, arguments.stream().filter(argument -> argument.startsWith("-Pminecraftmodconventions_version=")).count());
    }

    @Test
    void thePropertyTheTaskSetsItselfIsNotForwarded(@TempDir Path temporaryDirectory) {
        Project project = ProjectBuilder.builder().withProjectDir(temporaryDirectory.toFile()).build();
        project.getGradle().getStartParameter().setProjectProperties(
                new LinkedHashMap<>(Map.of("recordingAudioDevice", "other")));

        assertFalse(ChildBuildArguments.from(project, "recordingAudioDevice", null).stream()
                .anyMatch(argument -> argument.startsWith("-PrecordingAudioDevice")));
    }

    @Test
    void anIncludedBuildAndAnInitScriptAreRepeated(@TempDir Path temporaryDirectory) throws Exception {
        Path included = Files.createDirectory(temporaryDirectory.resolve("MinecraftModConventions"));
        Path init = Files.writeString(temporaryDirectory.resolve("init.gradle"), "");
        Project project = ProjectBuilder.builder().withProjectDir(temporaryDirectory.toFile()).build();
        project.getGradle().getStartParameter().includeBuild(included.toFile());
        project.getGradle().getStartParameter().addInitScript(init.toFile());

        List<String> arguments = ChildBuildArguments.from(project, "recordingAudioDevice", null);

        assertEquals(init.toFile().getAbsolutePath(), arguments.get(arguments.indexOf("-I") + 1));
        assertEquals(included.toFile().getAbsolutePath(), arguments.get(arguments.indexOf("--include-build") + 1));
    }

    @Test
    void theRecordedCommandHidesTheValueOfASecretLookingProperty() {
        assertEquals(
                List.of("-PsigningPassword=<redacted>", "-Dmaven.token=<redacted>", "-Pminecraft_version=26.3", "--offline"),
                ChildBuildArguments.redacted(List.of(
                        "-PsigningPassword=hunter2", "-Dmaven.token=abc", "-Pminecraft_version=26.3", "--offline")));
    }

    @Test
    void theInputOverlayPropertyWinsOverTheBuildScriptSetting(@TempDir Path temporaryDirectory) throws Exception {
        Files.writeString(temporaryDirectory.resolve("gradle.properties"), "inputOverlay=false\n");
        Project project = ProjectBuilder.builder().withProjectDir(temporaryDirectory.toFile()).build();
        ClientGameTestRecorderExtension extension =
                project.getObjects().newInstance(ClientGameTestRecorderExtension.class);
        extension.getInputOverlay().set(true);

        assertFalse(extension.effectiveInputOverlay().get());
    }

    @Test
    void withoutTheInputOverlayPropertyTheBuildScriptSettingDecides(@TempDir Path temporaryDirectory) {
        Project project = ProjectBuilder.builder().withProjectDir(temporaryDirectory.toFile()).build();
        ClientGameTestRecorderExtension extension =
                project.getObjects().newInstance(ClientGameTestRecorderExtension.class);
        assertTrue(extension.effectiveInputOverlay().get());

        extension.getInputOverlay().set(false);

        assertFalse(extension.effectiveInputOverlay().get());
    }

    @Test
    void aFilmIsNotDeclaredUnlessTheBuildOrTheRunSaysSo(@TempDir Path temporaryDirectory) {
        Project project = ProjectBuilder.builder().withProjectDir(temporaryDirectory.toFile()).build();
        ClientGameTestRecorderExtension extension =
                project.getObjects().newInstance(ClientGameTestRecorderExtension.class);
        assertFalse(extension.effectiveFilm().get());

        extension.getFilm().set(true);

        assertTrue(extension.effectiveFilm().get());
    }

    @Test
    void theFilmPropertyWinsOverTheBuildScriptSetting(@TempDir Path temporaryDirectory) throws Exception {
        Files.writeString(temporaryDirectory.resolve("gradle.properties"), "film=true\n");
        Project project = ProjectBuilder.builder().withProjectDir(temporaryDirectory.toFile()).build();
        ClientGameTestRecorderExtension extension =
                project.getObjects().newInstance(ClientGameTestRecorderExtension.class);
        extension.getFilm().set(false);

        assertTrue(extension.effectiveFilm().get());
    }
}
