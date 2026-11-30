package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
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
        RuntimeChecks.caption("Sword");
        for (int tick = 1; tick <= StageChecks.CAPTION_SETTLE_TICKS + 1; tick++) {
            RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + tick);
            RuntimeChecks.startClientTick();
        }

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.caption("Sword, rule on"));

        assertTrue(failure.getMessage().startsWith("R4 FAIL stage " + STAGE + ":"), failure.getMessage());
    }

    @Test
    void anInactiveRuntimeChecksTakesNoPartInAMarker() {
        RuntimeChecks.setActive(false);

        RuntimeChecks.open(STAGE, StageOptions.atLeast(40));
        RuntimeChecks.close(STAGE);
        assertFalse(RuntimeChecks.isStageOpen());
    }
}
