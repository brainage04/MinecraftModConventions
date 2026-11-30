package io.github.brainage04.minecraftmodconventions;

import net.minecraft.world.entity.player.Input;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The game-facing side of the runtime rules: the guard on the client tick and the end marker that fails the take. */
class RuntimeChecksTest {
    private static final String STAGE = "showcase.sword";
    private static final long SHORT_TIMEOUT_NANOS = TimeUnit.MILLISECONDS.toNanos(50);
    private static final long LONG_WAIT_SECONDS = 5;
    private static final int FIRST_SERVER_TICK = 100;

    @BeforeEach
    void activate() {
        RuntimeChecks.reset();
        RuntimeChecks.setActive(true);
    }

    @AfterEach
    void deactivate() {
        RuntimeChecks.reset();
    }

    @Test
    void theClientTickWaitsForTheServersNextTickWhileAStageIsOpen() throws Exception {
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK);
        RuntimeChecks.startClientTick();
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);

        CompletableFuture<Void> tick = CompletableFuture.runAsync(RuntimeChecks::startClientTick);

        Thread.sleep(SHORT_TIMEOUT_NANOS / 1_000_000L);
        assertFalse(tick.isDone(), "the client tick must wait for the server to start its tick");
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + 1);
        tick.get(LONG_WAIT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void theClientTickDoesNotWaitWhenNoStageIsOpen() throws Exception {
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK);
        RuntimeChecks.startClientTick();

        CompletableFuture.runAsync(RuntimeChecks::startClientTick).get(LONG_WAIT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void theClientTickDoesNotWaitWithNoServerRunning() throws Exception {
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);

        CompletableFuture.runAsync(RuntimeChecks::startClientTick).get(LONG_WAIT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void aServerThatNeverStartsATickFailsTheTakeNamingR1() {
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK);
        RuntimeChecks.startClientTick();
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.setGuardTimeoutNanos(SHORT_TIMEOUT_NANOS);

        IllegalStateException failure = assertThrows(IllegalStateException.class, RuntimeChecks::startClientTick);

        assertTrue(failure.getMessage().startsWith("R1 FAIL stage " + STAGE + ":"), failure.getMessage());
        assertTrue(failure.getMessage().contains("tick " + (FIRST_SERVER_TICK + 1)), failure.getMessage());
    }

    @Test
    void aStoppedServerReleasesTheGuard() throws Exception {
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK);
        RuntimeChecks.startClientTick();
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);

        CompletableFuture<Void> tick = CompletableFuture.runAsync(RuntimeChecks::startClientTick);
        RuntimeChecks.serverStopped();

        tick.get(LONG_WAIT_SECONDS, TimeUnit.SECONDS);
    }

    @Test
    void anEndMarkerThatBreaksARuleThrowsAnAssertionErrorNamingIt() {
        RuntimeChecks.open(STAGE, StageOptions.atLeast(40));

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().startsWith("R2 FAIL stage " + STAGE + ":"), failure.getMessage());
    }

    @Test
    void aStageThatKeepsItsRulesEndsQuietly() {
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aStagesVerdictIsOneLineInTheRunsLogWhetherItPassedOrFailed() {
        assertEquals("[RUNTIME_CHECKS] stage=" + STAGE + " R1=pass R2=pass R4=pass",
                RuntimeChecks.verdictLine(STAGE, new StageChecks.Verdict(null, null, null)));
        assertEquals("[RUNTIME_CHECKS] stage=" + STAGE + " R1=FAIL R2=pass R4=FAIL",
                RuntimeChecks.verdictLine(STAGE, new StageChecks.Verdict("R1 FAIL", null, "R4 FAIL")));
    }

    @Test
    void aCaptionChangedMidStageThrowsAtThePushNamingR4() throws Exception {
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK);
        RuntimeChecks.startClientTick();
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.caption(STAGE, "Sword");
        for (int tick = 1; tick <= StageChecks.CAPTION_SETTLE_TICKS + 1; tick++) {
            RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + tick);
            RuntimeChecks.startClientTick();
        }

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.caption(STAGE, "Sword, rule on"));

        assertTrue(failure.getMessage().startsWith("R4 FAIL stage " + STAGE + ":"), failure.getMessage());
    }

    @Test
    void anInactiveRuntimeChecksTakesNoPartInAMarker() {
        RuntimeChecks.setActive(false);

        RuntimeChecks.open(STAGE, StageOptions.atLeast(40));
        RuntimeChecks.close(STAGE);
        assertFalse(RuntimeChecks.isStageOpen());
    }

    // Which presses the server is expected to answer.

    private static StageChecks.Kind expected(RuntimeChecks.Role role, boolean screenOpen, boolean targetsSomething,
            boolean holdsAnItem, boolean keyAlreadyDown, boolean slotAlreadySelected) {
        return RuntimeChecks.expectedKind(role, screenOpen, targetsSomething, holdsAnItem, keyAlreadyDown,
                slotAlreadySelected);
    }

    @Test
    void anAttackOnATargetReachesTheServerButAnAttackOnAirDoesNot() {
        assertEquals(StageChecks.Kind.ATTACK, expected(RuntimeChecks.Role.ATTACK, false, true, false, false, false));
        assertNull(expected(RuntimeChecks.Role.ATTACK, false, false, true, false, false));
    }

    @Test
    void aUseReachesTheServerOnATargetOrWithAnItemInHandButNotWithEmptyHandsOnAir() {
        assertEquals(StageChecks.Kind.USE, expected(RuntimeChecks.Role.USE, false, true, false, false, false));
        assertEquals(StageChecks.Kind.USE, expected(RuntimeChecks.Role.USE, false, false, true, false, false));
        assertNull(expected(RuntimeChecks.Role.USE, false, false, false, false, false));
    }

    @Test
    void aMovementKeyReachesTheServerOnlyWhenItWasNotAlreadyDown() {
        assertEquals(StageChecks.Kind.MOVE, expected(RuntimeChecks.Role.MOVE, false, false, false, false, false));
        assertNull(expected(RuntimeChecks.Role.MOVE, false, false, false, true, false));
    }

    @Test
    void aHotbarKeyReachesTheServerOnlyWhenItChangesTheSelectedSlot() {
        assertEquals(StageChecks.Kind.HOTBAR, expected(RuntimeChecks.Role.HOTBAR, false, false, false, false, false));
        assertNull(expected(RuntimeChecks.Role.HOTBAR, false, false, false, false, true));
    }

    @Test
    void aPressWithAScreenOpenNeverReachesTheGameSoNothingIsExpected() {
        for (RuntimeChecks.Role role : new RuntimeChecks.Role[] {RuntimeChecks.Role.ATTACK, RuntimeChecks.Role.USE,
                RuntimeChecks.Role.MOVE, RuntimeChecks.Role.HOTBAR}) {
            assertNull(expected(role, true, true, true, false, false), role.name());
        }
    }

    @Test
    void anyOtherKeyIsNotJudged() {
        assertNull(expected(RuntimeChecks.Role.OTHER, false, true, true, false, false));
    }

    // Movement and hotbar presses, seen by their effect on the server's player.

    private static final Input FORWARD = new Input(true, false, false, false, false, false, false);
    private static final Input STILL = new Input(false, false, false, false, false, false, false);

    @Test
    void aMovementPressThatTheServersPlayerAnswersOnItsPlannedTickPasses() {
        Object player = new Object();
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK);
        RuntimeChecks.startClientTick();
        RuntimeChecks.sampleServerPlayer(player, STILL, 0);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.press(StageChecks.Kind.MOVE, "key.keyboard.w");
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + 1);
        RuntimeChecks.startClientTick();
        RuntimeChecks.sampleServerPlayer(player, FORWARD, 0);
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + 2);
        RuntimeChecks.startClientTick();

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aMovementPressThatTheServersPlayerNeverAnswersFailsTheStage() {
        Object player = new Object();
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK);
        RuntimeChecks.startClientTick();
        RuntimeChecks.sampleServerPlayer(player, STILL, 0);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.press(StageChecks.Kind.MOVE, "key.keyboard.w");
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + 1);
        RuntimeChecks.startClientTick();
        RuntimeChecks.sampleServerPlayer(player, STILL, 0);
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + 2);
        RuntimeChecks.startClientTick();

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains("key.keyboard.w press #1"), failure.getMessage());
    }

    @Test
    void aHotbarChangeAtTheServerAnswersAHotbarPress() {
        Object player = new Object();
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK);
        RuntimeChecks.startClientTick();
        RuntimeChecks.sampleServerPlayer(player, STILL, 0);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.press(StageChecks.Kind.HOTBAR, "key.keyboard.2");
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + 1);
        RuntimeChecks.startClientTick();
        RuntimeChecks.sampleServerPlayer(player, STILL, 1);
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + 2);
        RuntimeChecks.startClientTick();

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aDifferentPlayerStartsANewBaselineAndIsNotAnArrival() {
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK);
        RuntimeChecks.startClientTick();
        RuntimeChecks.sampleServerPlayer(new Object(), STILL, 0);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.press(StageChecks.Kind.MOVE, "key.keyboard.w");
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + 1);
        RuntimeChecks.startClientTick();
        RuntimeChecks.sampleServerPlayer(new Object(), FORWARD, 0);
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + 2);
        RuntimeChecks.startClientTick();

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    // A film with no stage markers: each caption is the start of a span, and the next caption ends it.

    private static void ticks(int count) {
        for (int index = 0; index < count; index++) {
            RuntimeChecks.startClientTick();
        }
    }

    @Test
    void aCaptionOnScreenLongEnoughBeforeTheNextOneIsASpanThatPasses() {
        RuntimeChecks.caption("spawn.first", "First");
        ticks(StageChecks.STAGE_TAIL_TICKS);

        RuntimeChecks.caption("spawn.second", "Second");

        assertTrue(RuntimeChecks.isStageOpen());
    }

    @Test
    void aCaptionReplacedBeforeItsTailIsOnScreenFailsNamingTheSpanAndR2() {
        RuntimeChecks.caption("spawn.first", "First");
        ticks(StageChecks.STAGE_TAIL_TICKS - 1);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.caption("spawn.second", "Second"));

        assertTrue(failure.getMessage().startsWith("R2 FAIL stage spawn.first:"), failure.getMessage());
    }

    @Test
    void finishingTheRecordingEndsTheLastSpan() {
        RuntimeChecks.caption("spawn.last", "Last");
        ticks(StageChecks.STAGE_TAIL_TICKS - 1);

        AssertionError failure = assertThrows(AssertionError.class, RuntimeChecks::finishCaptionSpans);

        assertTrue(failure.getMessage().startsWith("R2 FAIL stage spawn.last:"), failure.getMessage());
        assertFalse(RuntimeChecks.isStageOpen());
    }

    @Test
    void finishingWithNoSpanOpenDoesNothing() {
        RuntimeChecks.finishCaptionSpans();
    }

    @Test
    void aStageMarkerAbandonsTheSpanBeforeItAndSpansNeverReturnInThatRun() {
        RuntimeChecks.caption("title", "Title card");
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        ticks(StageChecks.STAGE_TAIL_TICKS);
        RuntimeChecks.close(STAGE);

        RuntimeChecks.caption("after", "After the stage");

        assertFalse(RuntimeChecks.isStageOpen());
    }

    @Test
    void theSameCaptionShownAgainDoesNotStartANewSpan() {
        RuntimeChecks.caption("spawn.first", "First");
        ticks(1);

        RuntimeChecks.caption("spawn.first", "First");
        ticks(StageChecks.STAGE_TAIL_TICKS);

        RuntimeChecks.finishCaptionSpans();
    }
}
