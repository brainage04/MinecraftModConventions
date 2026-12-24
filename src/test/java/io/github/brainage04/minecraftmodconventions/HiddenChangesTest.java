package io.github.brainage04.minecraftmodconventions;

import net.fabricmc.loader.api.FabricLoader;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HiddenChangesTest {
    private static final String STAGE = "scene";
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID FRIEND = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final Path CONFIG = FabricLoader.getInstance().getConfigDir().resolve("hidden-changes-test.json");

    @BeforeEach
    void open() throws IOException {
        Files.createDirectories(CONFIG.getParent());
        Files.writeString(CONFIG, "{\"on\": false}");
        RuntimeChecks.reset();
        RuntimeChecks.beginFilm();
        RuntimeChecks.setFilmingPlayer(PLAYER);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
    }

    @AfterEach
    void close() throws IOException {
        RuntimeChecks.reset();
        Files.deleteIfExists(CONFIG);
    }

    private static void ticks(int count) {
        for (int tick = 0; tick < count; tick++) {
            RuntimeChecks.startClientTick();
        }
    }

    private static void failsNaming(String what) {
        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
        assertTrue(failure.getMessage().startsWith("R20 FAIL") && failure.getMessage().contains(what), failure.getMessage());
    }

    @Test
    void aSettingChangedByTheScriptFails() throws IOException {
        Files.writeString(CONFIG, "{\"on\": true}");
        failsNaming("config hidden-changes-test.json");
    }

    @Test
    void aSettingChangedRightAfterAnInputPassesAndALateOneFails() throws IOException {
        HiddenChanges.visibleInput();
        Files.writeString(CONFIG, "{\"on\": true}");
        ticks(HiddenChanges.CAUSE_TICKS);
        Files.writeString(CONFIG, "{\"on\": false, \"again\": true}");
        ticks(1);
        failsNaming("config hidden-changes-test.json");
    }

    @Test
    void savingTheSameSettingsAgainIsNoChange() throws IOException {
        Files.writeString(CONFIG, "{\"on\": false}");
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));
    }

    @Test
    void aGameruleOrAReplyWithoutItsCauseFails() {
        HiddenChanges.gameRule("minecraft:pvp", true, true);
        HiddenChanges.gameRule("minecraft:pvp", true, false);
        failsNaming("the gamerule minecraft:pvp went from true to false");

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        HiddenChanges.commandStarted(null);
        HiddenChanges.commandReplied(PLAYER, "Set the time to 6000");
        failsNaming("Set the time to 6000");
    }

    @Test
    void aReplyToSomeoneElseIsNotTheFilmingPlayersCommand() {
        HiddenChanges.commandStarted(null);
        HiddenChanges.commandReplied(FRIEND, "Set the time to 6000");
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));
    }

    @Test
    void anExceptionCoversOnlyTheChangeItNames() {
        RuntimeChecks.allowHiddenChange("gamerule minecraft:pvp", "the scene is about a server owner", false);
        HiddenChanges.gameRule("minecraft:pvp", true, false);
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        HiddenChanges.gameRule("minecraft:pvp", false, true);
        failsNaming("minecraft:pvp");
    }

    @Test
    void aChangeBetweenScenesIsSetup() {
        RuntimeChecks.close(STAGE);
        HiddenChanges.gameRule("minecraft:pvp", true, false);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));
    }
}
