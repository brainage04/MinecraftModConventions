package io.github.brainage04.minecraftmodconventions.gradle.quality;

import org.gradle.api.GradleException;
import org.gradle.api.Project;
import org.gradle.testfixtures.ProjectBuilder;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FilmCaptionCheckTest {
    @Test
    void onlyShortcutsInsideTheSceneFail(@TempDir final Path root) throws IOException {
        final Project project = ProjectBuilder.builder().withProjectDir(root.toFile()).build();
        project.getPluginManager().apply("java");
        FilmSettingsCheck.register(project);
        project.getExtensions().getByType(org.gradle.api.tasks.SourceSetContainer.class).create("gametest");
        final Path source = Files.createDirectories(root.resolve("src/gametest/java")).resolve("Actions.java");
        Files.writeString(source, """
                import static io.github.brainage04.minecraftmodconventions.ClientGameTestStages.*;
                import static io.github.brainage04.minecraftmodconventions.ClientGameTestCommands.runCommand;
                class Actions {
                    void ordinaryTest(ClientGameTestContext context) {
                        context.setScreen(() -> new KeyBindsScreen(parent, options));
                        runCommand(context, "help");
                    }
                    void film(ClientGameTestContext context) {
                        runCommand(context, "help");
                        markStage("settings");
                        context.runOnClient(client -> {
                            client.gui.setScreen(
                                new KeyBindsScreen(null, client.options));
                            client.getConnection().sendCommand("help");
                            client.gameMode.useItemOn(player, hand, hit);
                            client.hitResult = hit;
                        });
                        runCommand(context, "help");
                        endScenario(context, "settings");
                        client.gameMode.useItemOn(player, hand, hit);
                    }
                    void captionOnly(ClientGameTestContext context) {
                        ClientGameTestRecorder.showStep(context, "chat", "Help", "");
                        context.setScreen(() -> new ChatScreen("", false));
                        context.clickScreenButton("menu.options");
                        ClientGameTestCommands.typeCommand(context, "help");
                        ClientGameTestPlayerActions.useOnBlock(context, pos);
                        client.gui.setScreen(null);
                        // client.getConnection().sendCommand("help");
                        String example = "gameMode.useItemOn(player, hand, hit)";
                        mc.displayGuiScreen(new GuiControls(parent, settings));
                        mc.thePlayer.sendChatMessage("/help");
                        mc.thePlayer.sendChatMessage("hello");
                        mc.playerController.onPlayerRightClick(player, world, held, pos, side, hit);
                    }
                }
                """);
        final CheckFilmSettingsTask check = (CheckFilmSettingsTask) project.getTasks().getByName("checkFilmSettings");
        final String report = assertThrows(GradleException.class, check::check).getMessage();
        for (int line : new int[] {12, 14, 15, 16, 18, 24, 25, 31, 32, 34}) {
            assertTrue(report.contains("Actions.java:" + line + ": R20:"), report);
        }
        assertTrue(report.contains("KeyBindsScreen") && report.contains("typeCommand") && report.contains("lookAtBlock"), report);
        assertEquals(10, report.lines().count(), report);
    }

    @Test
    void reportsEveryUnmeasuredCaptionBeforeRecording(@TempDir final Path root) throws IOException {
        final Project project = ProjectBuilder.builder().withProjectDir(root.toFile()).build();
        project.getPluginManager().apply("java");
        FilmSettingsCheck.register(project);
        project.getExtensions().getByType(org.gradle.api.tasks.SourceSetContainer.class).create("recording");
        final Path source = Files.createDirectories(root.resolve("src/recording/java")).resolve("Film.java");
        Files.writeString(source, """
                import static io.github.brainage04.minecraftmodconventions.ClientGameTestStages.*;
                import static io.github.brainage04.minecraftmodconventions.FilmMeasurements.*;
                import static io.github.brainage04.minecraftmodconventions.ClientGameTestRecorder.showStep;
                class Film {
                    void film() {
                        ClientGameTestRecorder.showStep(context, "scene1",
                                "Ore limit 4", "Only a few break");
                        ClientGameTestRecordingHud.showStep("id", name(), "", "Four ores");
                        ClientGameTestRecorder.showStepAndHold(context, "id", title, "Speed II", 20);
                        FilmMeasurements.showValue(context, "id", title, "5 ores", 4, mod::limit);
                        FilmMeasurements.showValue(context, "id", title, "Limit", 4, mod::limit);
                        FilmMeasurements.showNamedStep(context, "id", "Minecraft 26.3", "", "", "Minecraft 26.3", "Version");
                        ClientGameTestRecorder.showStepAndHold(context, "stage2", title, "Second step", 20);
                        // ClientGameTestRecorder.showStep(context, "id", "10 hits", "");
                        other.showStep(context, "id", "3 eggs", "");
                        showStep(context, "id", title, flag ? ("Hits: " + 17) : "Hits");
                        FilmMeasurements.measure(context, "id", "Damage 8", DAMAGE, 8, action);
                        click(context, "id", "Rate: %d".formatted(23), button, 10, 10);
                        showStep(context, "id", String.format(Locale.ROOT, "Ore limit 6: %s", mode), "Y: " + -64);
                        showStep(context, "id", "%1$s blocks".formatted(block), String.format("Hits: %d", 42));
                    }
                }
                """);
        final CheckFilmSettingsTask check = (CheckFilmSettingsTask) project.getTasks().getByName("checkFilmSettings");
        final String report = assertThrows(GradleException.class, check::check).getMessage();
        for (final String caption : new String[] {"Ore limit 4", "Four ores", "Speed II", "5 ores"}) {
            assertTrue(report.contains(caption), report);
        }
        assertTrue(report.contains("Film.java:7"), report);
        for (final String value : new String[] {"23", "Ore limit 6", "64", "42"}) {
            assertTrue(report.contains(value), report);
        }
        assertFalse(report.contains("%1$s"), report);
        assertTrue(report.contains("17"), report);
        assertTrue(report.contains("Damage 8"), report);
        assertTrue(report.contains("FilmMeasurements"), report);
        for (final String other : new String[] {"stage2", "Minecraft 26.3", "10 hits", "3 eggs", "mod::limit"}) {
            assertFalse(report.contains(other), report);
        }
    }
}
