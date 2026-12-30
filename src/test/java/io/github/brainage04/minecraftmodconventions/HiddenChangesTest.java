package io.github.brainage04.minecraftmodconventions;

import net.fabricmc.fabric.impl.client.gametest.threading.ThreadingImpl;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.network.protocol.game.ServerboundChatCommandPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.Vec3;
import org.apache.commons.lang3.function.FailableRunnable;
import org.apache.commons.lang3.mutable.MutableObject;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class HiddenChangesTest {
    private static final String STAGE = "scene";
    private static final int READS_DURING_SAVES = 5000;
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
        HiddenChanges.visibleInput();
        HiddenChanges.commandStarted((UUID) null, "time set noon");
        HiddenChanges.commandReplied(PLAYER, "Set the time to 6000");
        HiddenChanges.commandEnded();
        failsNaming("Set the time to 6000");
    }

    @Test
    void aReplyToSomeoneElseIsNotTheFilmingPlayersCommand() {
        HiddenChanges.commandStarted((UUID) null, "time set noon");
        HiddenChanges.commandReplied(FRIEND, "Set the time to 6000");
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));
    }

    /** Runs this as Fabric runs what a script hands to {@code runOnClient} or {@code runOnServer}. */
    private static void asScriptTask(Runnable task) throws ReflectiveOperationException {
        Method run = ThreadingImpl.class.getDeclaredMethod("runTaskOnThisThread", FailableRunnable.class, MutableObject.class);
        run.setAccessible(true);
        MutableObject<Throwable> thrown = new MutableObject<>();
        run.invoke(null, (FailableRunnable<Throwable>) task::run, thrown);
        assertNull(thrown.getValue());
    }

    @Test
    void anInputDoesNotExcuseWhatTheScriptChangesItself() throws ReflectiveOperationException {
        HiddenChanges.visibleInput();
        asScriptTask(() -> HiddenChanges.gameRule("minecraft:pvp", true, false));
        failsNaming("minecraft:pvp went from true to false by the script itself");

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        HiddenChanges.visibleInput();
        HiddenChanges.gameRule("minecraft:pvp", false, true);
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));
    }

    @Test
    void aCommandThatTheScriptSendsForThePlayerIsHiddenAndATypedOneIsNot() throws ReflectiveOperationException {
        HiddenChanges.visibleInput();
        RuntimeChecks.typedCommand("time set noon");
        HiddenChanges.commandStarted(PLAYER, "time set noon");
        HiddenChanges.commandReplied(PLAYER, "Set the time to 6000");
        HiddenChanges.commandEnded();
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        HiddenChanges.visibleInput();
        RuntimeChecks.allowHiddenChange("command reply", "the command has no reply", false);
        asScriptTask(() -> HiddenChanges.commandSent("time set noon"));
        failsNaming("/time set noon without visible input");

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        HiddenChanges.visibleInput();
        asScriptTask(() -> {
            HiddenChanges.commandStarted(PLAYER, "time set noon");
            HiddenChanges.commandEnded();
        });
        failsNaming("/time set noon without visible input");
    }

    @Test
    void aConsoleExceptionIsNotPermissionForAnInvisiblePlayerCommand() throws ReflectiveOperationException {
        RuntimeChecks.allowHiddenChange("console /time set noon", "lighting probe", false);
        asScriptTask(() -> {
            HiddenChanges.commandStarted((UUID) null, "time set noon");
            HiddenChanges.commandEnded();
            HiddenChanges.commandStarted((UUID) null, "time set midnight");
            HiddenChanges.commandEnded();
        });
        failsNaming("console ran /time set midnight");
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.allowHiddenChange("console /time set noon", "lighting probe", false);
        asScriptTask(() -> HiddenChanges.commandSent("time set noon"));
        failsNaming("/time set noon without visible input");
    }

    @Test
    void outsideAStageDirectCommandsAreSetup() throws ReflectiveOperationException {
        RuntimeChecks.close(STAGE);
        asScriptTask(() -> HiddenChanges.commandSent("time set noon"));
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        asScriptTask(() -> HiddenChanges.commandSent("time set midnight"));
        failsNaming("/time set midnight");
    }

    @Test
    void directCommandPacketsFailEvenRightAfterAKey() {
        HiddenChanges.visibleInput();
        HiddenChanges.sending(new ServerboundChatCommandPacket("help"));
        failsNaming("/help without visible input");
    }

    @Test
    void aUseNeedsTheLiveCrosshairOnTheSameBlockAndFace() {
        BlockPos chest = new BlockPos(1, 65, 3);
        BlockHitResult target = new BlockHitResult(Vec3.atCenterOf(chest), Direction.NORTH, chest, false);
        var use = new ServerboundUseItemOnPacket(InteractionHand.MAIN_HAND, target, 1);
        HiddenChanges.checkBlock(use, target.withPosition(chest));
        HiddenChanges.checkBlock(new ServerboundPlayerActionPacket(
                ServerboundPlayerActionPacket.Action.ABORT_DESTROY_BLOCK, chest.above(), Direction.UP), target);
        RuntimeChecks.close(STAGE);

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        HiddenChanges.checkBlock(use, target.withPosition(chest.east()));
        failsNaming("not on the test's target " + chest);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        HiddenChanges.checkBlock(use, BlockHitResult.miss(target.getLocation(), Direction.NORTH, chest));
        failsNaming("MISS");
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        HiddenChanges.checkBlock(use, target.withDirection(Direction.UP));
        failsNaming("not the requested north face");
    }

    @Test
    void miningAndPickingAlsoRequireABlockHit() {
        BlockPos pos = new BlockPos(1, 65, 3);
        HiddenChanges.checkBlock(new ServerboundPickItemFromBlockPacket(pos, false), null);
        failsNaming("no hit result");
        for (var action : List.of(ServerboundPlayerActionPacket.Action.START_DESTROY_BLOCK,
                ServerboundPlayerActionPacket.Action.STOP_DESTROY_BLOCK,
                ServerboundPlayerActionPacket.Action.CHANGE_DESTROY_DIRECTION)) {
            RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
            HiddenChanges.checkBlock(new ServerboundPlayerActionPacket(action, pos, Direction.NORTH),
                    new BlockHitResult(Vec3.atCenterOf(pos.east()), Direction.NORTH, pos.east(), false));
            failsNaming("not on the test's target " + pos);
        }
    }

    private static void show(UUID recipient, String line) {
        HiddenChanges.chatLine(recipient, line);
        HiddenChanges.chatShown(line);
    }

    private static void friendRuns(Runnable effect) throws ReflectiveOperationException {
        asScriptTask(() -> {
            HiddenChanges.secondPlayerCommandStarted(FRIEND, "friend", "pvp off");
            effect.run();
            HiddenChanges.commandEnded();
        });
    }

    private static void write(String contents) {
        try {
            Files.writeString(CONFIG, contents);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    @Test
    void aSecondPlayersCommandIsVisibleWhenTheChatShowsItFirst() throws ReflectiveOperationException {
        show(PLAYER, "<friend> /pvp off");
        friendRuns(() -> {
            HiddenChanges.gameRule("minecraft:pvp", true, false);
            write("{\"on\": true}");
        });
        ticks(1);
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));
    }

    @Test
    void aSecondPlayersCommandFailsUntilThePictureShowsItsLine() throws ReflectiveOperationException {
        HiddenChanges.chatLine(PLAYER, "<friend> /pvp off");
        friendRuns(() -> { });
        HiddenChanges.chatShown("<friend> /pvp off");
        failsNaming("friend ran /pvp off before the picture showed");

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        show(PLAYER, "<someone> /pvp off");
        friendRuns(() -> { });
        failsNaming("friend ran /pvp off before the picture showed");

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        show(FRIEND, "<friend> /pvp off");
        friendRuns(() -> { });
        failsNaming("friend ran /pvp off before the picture showed");
    }

    @Test
    void aChatMessageCountsOnlyWithAllItsLinesOnScreen() {
        List<String> lines = List.of("new", "wrapped", "wrapped", "old", "old");
        assertEquals(List.of("new", "wrapped"), HiddenChanges.wholeMessages(lines, 0, 4));
        assertEquals(List.of("new"), HiddenChanges.wholeMessages(lines, 0, 2));
        assertEquals(List.of("old"), HiddenChanges.wholeMessages(lines, 2, 5));
        assertEquals(List.of(), HiddenChanges.wholeMessages(lines, 0, 0));
    }

    @Test
    void whatTheScriptChangesAfterASecondPlayersCommandStaysHidden() throws ReflectiveOperationException {
        show(PLAYER, "<friend> /pvp off");
        friendRuns(() -> { });
        asScriptTask(() -> HiddenChanges.gameRule("minecraft:pvp", false, true));
        failsNaming("minecraft:pvp went from false to true by the script itself");

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        show(PLAYER, "<friend> /pvp off");
        friendRuns(() -> { });
        write("{\"on\": true, \"later\": true}");
        ticks(1);
        failsNaming("config hidden-changes-test.json");
    }

    @Test
    void anInputBeforeTheSceneIsNoCauseInsideIt() {
        RuntimeChecks.close(STAGE);
        HiddenChanges.visibleInput();
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        HiddenChanges.gameRule("minecraft:pvp", true, false);
        failsNaming("minecraft:pvp");
    }

    @Test
    void aKeyThatTheKeyboardCannotShowFails() {
        HiddenChanges.unseenKey("key.keyboard.f13");
        failsNaming("no key key.keyboard.f13");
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

    @Test
    void aFileThatAModReplacesMeanwhileIsNoFailure(@TempDir Path directory) throws Exception {
        Path temporary = directory.resolve("config.json.tmp");
        Path saved = directory.resolve("config.json");
        AtomicBoolean reading = new AtomicBoolean(true);
        Thread mod = Thread.startVirtualThread(() -> {
            while (reading.get()) {
                try {
                    Files.writeString(temporary, "{}");
                    Files.move(temporary, saved, StandardCopyOption.REPLACE_EXISTING);
                } catch (IOException exception) {
                    throw new UncheckedIOException(exception);
                }
            }
        });
        try {
            for (int read = 0; read < READS_DURING_SAVES; read++) {
                HiddenChanges.readFiles(directory, Map.of());
            }
        } finally {
            reading.set(false);
            mod.join();
        }
        assertEquals(Set.of(saved), HiddenChanges.readFiles(directory, Map.of()).keySet());
    }

    @Test
    void aLinkedConfigIsReadThroughItsLink(@TempDir Path directory) throws IOException {
        Path target = Files.writeString(directory.resolve("shared.json"), "{}");
        Path config = Files.createDirectory(directory.resolve("config"));
        Path link = Files.createSymbolicLink(config.resolve("mod.json"), target);
        Files.createSymbolicLink(config.resolve("folder"), directory);
        var before = HiddenChanges.readFiles(config, Map.of());
        assertEquals(Set.of(link), before.keySet());
        Files.writeString(target, "{\"on\": true}");
        assertNotEquals(before, HiddenChanges.readFiles(config, before));
    }
}
