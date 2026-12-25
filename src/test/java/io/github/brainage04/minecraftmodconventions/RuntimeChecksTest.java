package io.github.brainage04.minecraftmodconventions;

import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The game-facing side of the runtime rules: the guard on the client tick and the end marker that fails the take. */
class RuntimeChecksTest {
    private static final String STAGE = "showcase.sword";
    private static final long SHORT_TIMEOUT_NANOS = TimeUnit.MILLISECONDS.toNanos(50);
    private static final long LONG_WAIT_SECONDS = 5;
    private static final int FIRST_SERVER_TICK = 100;
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000002");
    private static final long OPTED_OUT_RENDER_DISTANCE = 32;

    @BeforeEach
    void activate() {
        RuntimeChecks.reset();
        RuntimeChecks.beginFilm();
        RuntimeChecks.setFilmingPlayer(PLAYER);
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
        assertEquals("[RUNTIME_CHECKS] stage=" + STAGE + " R1=pass R2=pass R4=pass R6=pass R7=pass presses=3 R8=pass R9=pass R10=pass R13=pass R15=pass R20=pass R21=pass R22=pass R26=pass R27=pass",
                RuntimeChecks.verdictLine(STAGE, new StageChecks.Verdict(null, null, null, null, 3)));
        assertEquals("[RUNTIME_CHECKS] stage=" + STAGE + " R1=FAIL R2=pass R4=FAIL R6=FAIL R7=pass presses=0 R8=pass R9=pass R10=pass R13=pass R15=pass R20=pass R21=pass R22=pass R26=pass R27=pass",
                RuntimeChecks.verdictLine(STAGE,
                        new StageChecks.Verdict("R1 FAIL", null, "R4 FAIL", "R6 FAIL", 0)));
    }

    @Test
    void aStageThatDriftedASettingFailsTheTakeAtItsEndMarkerNamingR6() {
        RuntimeChecks.holdSettings(FilmProfileTestValues.launched());
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        long[] client = FilmProfileTestValues.launched();
        client[FilmProfile.FOV.ordinal()] = FilmProfileTestValues.DRIFTED_FOV;
        assertEquals(1L << FilmProfile.FOV.ordinal(), RuntimeChecks.observeSettings(client));

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().startsWith("R6 FAIL stage " + STAGE + ": fov was 30"), failure.getMessage());
    }

    @Test
    void aSettingThatDriftedBetweenStagesFailsTheTakeWhenTheFilmEnds() {
        RuntimeChecks.holdSettings(FilmProfileTestValues.launched());
        long[] client = FilmProfileTestValues.launched();
        client[FilmProfile.FOV.ordinal()] = FilmProfileTestValues.DRIFTED_FOV;
        RuntimeChecks.observeSettings(client);

        AssertionError failure = assertThrows(AssertionError.class, RuntimeChecks::endFilm);

        assertTrue(failure.getMessage().startsWith("R6 FAIL outside any stage: fov was 30"), failure.getMessage());
    }

    @Test
    void aCaptionSpanThatDriftedASettingFailsTheTakeWhenTheFilmSwitchesToMarkers() {
        RuntimeChecks.holdSettings(FilmProfileTestValues.launched());
        RuntimeChecks.caption("span", "Sword");
        long[] client = FilmProfileTestValues.launched();
        client[FilmProfile.FOV.ordinal()] = FilmProfileTestValues.DRIFTED_FOV;
        RuntimeChecks.observeSettings(client);
        client[FilmProfile.FOV.ordinal()] = FilmProfile.FOV.value();
        assertEquals(0, RuntimeChecks.observeSettings(client));

        AssertionError failure = assertThrows(AssertionError.class,
                () -> RuntimeChecks.open(STAGE, StageOptions.DEFAULT));

        assertTrue(failure.getMessage().startsWith("R6 FAIL stage span: fov was 30"), failure.getMessage());
    }

    @Test
    void aValueACaptionSpanLeftOptedOutIsPutBackQuietlyWhenTheNextSpanReplacesItWithNoComparisonBetween() {
        RuntimeChecks.holdSettings(FilmProfileTestValues.launched());
        RuntimeChecks.caption("first", "First");
        RuntimeChecks.allowSetting(FilmProfile.FOV, "the span is about a zoom", false);
        long[] client = FilmProfileTestValues.launched();
        client[FilmProfile.FOV.ordinal()] = FilmProfileTestValues.DRIFTED_FOV;
        assertEquals(0, RuntimeChecks.observeSettings(client));
        tickPastTheStageTail();
        RuntimeChecks.caption("second", "Second");

        assertEquals(1L << FilmProfile.FOV.ordinal(), RuntimeChecks.observeSettings(client));

        tickPastTheStageTail();
        RuntimeChecks.endFilm();
    }

    /** Client ticks with no settings comparison, enough for a caption to have been on screen long enough (R2). */
    private static void tickPastTheStageTail() {
        for (int tick = 0; tick < StageChecks.STAGE_TAIL_TICKS; tick++) {
            RuntimeChecks.startClientTick();
        }
    }

    @Test
    void aRepeatStartKeepsTheTakesChecksAndOptOuts() {
        RuntimeChecks.holdSettings(FilmProfileTestValues.launched());
        RuntimeChecks.allowSetting(FilmProfile.CAMERA_TYPE, "the film is shot in third person", true);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        long[] client = FilmProfileTestValues.launched();
        client[FilmProfile.CAMERA_TYPE.ordinal()] = 1;

        assertEquals(0, RuntimeChecks.holdSettings(client));
        assertTrue(RuntimeChecks.isStageOpen());
        assertTrue(RuntimeChecks.isFilmActive());
        assertEquals(0, RuntimeChecks.observeSettings(client));
        RuntimeChecks.close(STAGE);
        RuntimeChecks.endFilm();
    }

    @Test
    void aSettingOptedOutOfForTheTakeNeverFailsIt() {
        RuntimeChecks.holdSettings(FilmProfileTestValues.launched());
        RuntimeChecks.allowSetting(FilmProfile.CAMERA_TYPE, "the film is shot in third person", true);
        long[] client = FilmProfileTestValues.launched();
        client[FilmProfile.CAMERA_TYPE.ordinal()] = 1;
        assertEquals(0, RuntimeChecks.observeSettings(client));
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        assertEquals(0, RuntimeChecks.observeSettings(client));
        RuntimeChecks.close(STAGE);

        RuntimeChecks.endFilm();
    }

    @Test
    void aTakeOptOutIsRestoredBeforeTheNextFilmCapturesItsLaunchSettings() {
        long[] client = FilmProfileTestValues.launched();
        RuntimeChecks.holdSettings(client);
        RuntimeChecks.allowSetting(FilmProfile.RENDER_DISTANCE, "the take demonstrates distance", true);
        client[FilmProfile.RENDER_DISTANCE.ordinal()] = OPTED_OUT_RENDER_DISTANCE;
        assertEquals(0, RuntimeChecks.observeSettings(client));

        long[] restored = new long[1];
        RuntimeChecks.endFilm(client, mask -> {
            restored[0] = mask;
            applyLaunchValues(client, mask);
        });

        assertEquals(1L << FilmProfile.RENDER_DISTANCE.ordinal(), restored[0]);
        assertTrue(FilmProfile.sentToServer(restored[0]));
        assertEquals(FilmProfileTestValues.LAUNCH_RENDER_DISTANCE, client[FilmProfile.RENDER_DISTANCE.ordinal()]);
        RuntimeChecks.beginFilm();
        RuntimeChecks.holdSettings(client);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        client[FilmProfile.RENDER_DISTANCE.ordinal()] = OPTED_OUT_RENDER_DISTANCE;
        assertEquals(1L << FilmProfile.RENDER_DISTANCE.ordinal(), RuntimeChecks.observeSettings(client));
        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
        assertTrue(failure.getMessage().contains("the film profile holds 12"), failure.getMessage());
    }

    @Test
    void aStageOptOutLeftAtAPlainEndMarkerIsRestoredAtFilmEnd() {
        long[] client = FilmProfileTestValues.launched();
        RuntimeChecks.holdSettings(client);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.allowSetting(FilmProfile.RENDER_DISTANCE, "the stage demonstrates distance", false);
        client[FilmProfile.RENDER_DISTANCE.ordinal()] = OPTED_OUT_RENDER_DISTANCE;
        assertEquals(0, RuntimeChecks.observeSettings(client));
        RuntimeChecks.close(STAGE);

        RuntimeChecks.endFilm(client, mask -> applyLaunchValues(client, mask));

        assertEquals(FilmProfileTestValues.LAUNCH_RENDER_DISTANCE, client[FilmProfile.RENDER_DISTANCE.ordinal()]);
    }

    @Test
    void filmEndRestoresParticlesWithABroadcastMask() {
        long[] client = FilmProfileTestValues.launched();
        client[FilmProfile.PARTICLES.ordinal()] = 0;
        RuntimeChecks.holdSettings(client);
        RuntimeChecks.allowSetting(FilmProfile.PARTICLES, "the take demonstrates particles", true);
        client[FilmProfile.PARTICLES.ordinal()] = 1;

        RuntimeChecks.endFilm(client, mask -> {
            assertEquals(1L << FilmProfile.PARTICLES.ordinal(), mask);
            assertTrue(FilmProfile.sentToServer(mask));
            client[FilmProfile.PARTICLES.ordinal()] = 0;
        });

        assertEquals(0, client[FilmProfile.PARTICLES.ordinal()]);
    }

    @Test
    void filmEndRestoresUnauthorizedDriftBeforeFailingIt() {
        long[] client = FilmProfileTestValues.launched();
        RuntimeChecks.holdSettings(client);
        client[FilmProfile.FOV.ordinal()] = FilmProfileTestValues.DRIFTED_FOV;

        AssertionError failure = assertThrows(AssertionError.class,
                () -> RuntimeChecks.endFilm(client, mask -> applyLaunchValues(client, mask)));

        assertEquals(FilmProfile.FOV.value(), client[FilmProfile.FOV.ordinal()]);
        assertTrue(failure.getMessage().contains("R6 FAIL outside any stage: fov was 30"), failure.getMessage());
    }

    @Test
    void anOpenStageReportsItsR6DriftAsWellAsItsMissingEndMarker() {
        long[] client = FilmProfileTestValues.launched();
        RuntimeChecks.holdSettings(client);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        client[FilmProfile.FOV.ordinal()] = FilmProfileTestValues.DRIFTED_FOV;
        RuntimeChecks.observeSettings(client);

        AssertionError failure = assertThrows(AssertionError.class, RuntimeChecks::endFilm);

        assertTrue(failure.getMessage().contains("R2 FAIL stage " + STAGE), failure.getMessage());
        assertTrue(failure.getMessage().contains("R6 FAIL stage " + STAGE + ": fov was 30"), failure.getMessage());
    }

    private static void applyLaunchValues(long[] client, long mask) {
        long[] launch = FilmProfileTestValues.launched();
        for (long rest = mask; rest != 0; rest &= rest - 1) {
            int setting = Long.numberOfTrailingZeros(rest);
            client[setting] = launch[setting];
        }
    }

    @Test
    void theProfileIsNotHeldOutsideAFilm() {
        RuntimeChecks.reset();
        long[] client = FilmProfileTestValues.launched();
        client[FilmProfile.FOV.ordinal()] = FilmProfileTestValues.DRIFTED_FOV;

        assertEquals(0, RuntimeChecks.holdSettings(client));
        assertEquals(0, RuntimeChecks.observeSettings(client));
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
    void aClientTestThatNeverBeganAFilmTakesNoPartInAMarker() {
        RuntimeChecks.reset();

        RuntimeChecks.open(STAGE, StageOptions.atLeast(40));
        RuntimeChecks.close(STAGE);
        assertFalse(RuntimeChecks.isStageOpen());
    }

    // Which presses the server is expected to answer.

    private static StageChecks.Kind expected(RuntimeChecks.Role role, boolean screenOpen, boolean keyAlreadyDown) {
        return RuntimeChecks.expectedKind(role, screenOpen, keyAlreadyDown, false);
    }

    @Test
    void anAttackUseOrHotbarKeyIsACandidateWhateverTheHandTheTargetOrTheSelectedSlot() {
        assertEquals(StageChecks.Kind.ATTACK, expected(RuntimeChecks.Role.ATTACK, false, false));
        assertEquals(StageChecks.Kind.USE, expected(RuntimeChecks.Role.USE, false, false));
        assertEquals(StageChecks.Kind.HOTBAR, expected(RuntimeChecks.Role.HOTBAR, false, false));
    }

    @Test
    void anAttackOrUseWhileAnItemIsInUseSendsNothing() {
        assertNull(RuntimeChecks.expectedKind(RuntimeChecks.Role.ATTACK, false, false, true));
        assertNull(RuntimeChecks.expectedKind(RuntimeChecks.Role.USE, false, false, true));
    }

    @Test
    void aDropAndASwapOfTheOffhandAlwaysReachTheServer() {
        assertEquals(StageChecks.Kind.DROP, expected(RuntimeChecks.Role.DROP, false, false));
        assertEquals(StageChecks.Kind.SWAP, expected(RuntimeChecks.Role.SWAP, false, false));
    }

    @Test
    void aMovementKeyReachesTheServerOnlyWhenItWasNotAlreadyDown() {
        assertEquals(StageChecks.Kind.MOVE, expected(RuntimeChecks.Role.MOVE, false, false));
        assertNull(expected(RuntimeChecks.Role.MOVE, false, true));
    }

    @Test
    void aPressWithAScreenOpenNeverReachesTheGameSoNothingIsExpected() {
        for (RuntimeChecks.Role role : RuntimeChecks.Role.values()) {
            assertNull(expected(role, true, false), role.name());
        }
    }

    @Test
    void anyOtherKeyIsNotJudged() {
        assertNull(expected(RuntimeChecks.Role.OTHER, false, false));
    }

    // Movement, hotbar, punch, drop and swap presses, answered by the packets the server handles.

    /** A press made after client tick N, whose packet the server handles before it starts tick N + 2 (N + 3 for a lone hotbar key). */
    private static void pressWith(StageChecks.Kind kind, String key, int payload, Runnable packetHandled) {
        int delay = kind == StageChecks.Kind.HOTBAR ? StageChecks.HOTBAR_DELAY_TICKS : 0;
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK);
        RuntimeChecks.startClientTick();
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.press(kind, key, payload);
        for (int tick = 1; tick <= 1 + delay; tick++) {
            RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + tick);
            RuntimeChecks.startClientTick();
        }
        packetHandled.run();
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + 2 + delay);
        RuntimeChecks.startClientTick();
    }

    private static final int FORWARD = StageChecks.INPUT_FORWARD;
    private static final int LEFT = StageChecks.INPUT_LEFT;

    @Test
    void aMovementPressAnsweredByAnInputPacketCarryingItsKeyPasses() {
        pressWith(StageChecks.Kind.MOVE, "key.keyboard.w", FORWARD, () -> RuntimeChecks.inputPacketArrived(PLAYER, FORWARD));

        RuntimeChecks.close(STAGE);
    }

    @Test
    void anInputPacketWithoutTheKeyDoesNotAnswerItsPress() {
        pressWith(StageChecks.Kind.MOVE, "key.keyboard.w", FORWARD, () -> RuntimeChecks.inputPacketArrived(PLAYER, LEFT));

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains("key.keyboard.w press #1"), failure.getMessage());
    }

    @Test
    void aMovementPressWithNoInputPacketFailsTheStage() {
        pressWith(StageChecks.Kind.MOVE, "key.keyboard.w", FORWARD, () -> { });

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    @Test
    void aHotbarPressAnsweredByACarriedItemPacketForItsSlotPasses() {
        pressWith(StageChecks.Kind.HOTBAR, "key.keyboard.2", 1, () -> RuntimeChecks.carriedItemPacketArrived(PLAYER, 1));

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aCarriedItemPacketForAnotherSlotDoesNotAnswerAHotbarPress() {
        pressWith(StageChecks.Kind.HOTBAR, "key.keyboard.2", 1, () -> RuntimeChecks.carriedItemPacketArrived(PLAYER, 4));

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    @Test
    void anAttackAtAirIsAnsweredByThePunchPacket() {
        pressWith(StageChecks.Kind.ATTACK, "key.mouse.left", StageChecks.NO_PAYLOAD,
                () -> RuntimeChecks.punchPacketArrived(PLAYER));

        RuntimeChecks.close(STAGE);
    }

    @Test
    void anAttackAtAirWithNoPunchPacketFailsTheStage() {
        pressWith(StageChecks.Kind.ATTACK, "key.mouse.left", StageChecks.NO_PAYLOAD, () -> { });

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains("key.mouse.left press #1"), failure.getMessage());
    }

    @Test
    void aLatePunchNamesTheServerTickTheSendingClientTickStartedOn() {
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK);
        RuntimeChecks.startClientTick();
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.press(StageChecks.Kind.ATTACK, "key.mouse.left", StageChecks.NO_PAYLOAD);
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + 1);
        RuntimeChecks.startClientTick();
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + 2);
        RuntimeChecks.punchPacketArrived(PLAYER);
        RuntimeChecks.serverTickStarted(FIRST_SERVER_TICK + 3);
        RuntimeChecks.startClientTick();

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains("reached the server on tick " + (FIRST_SERVER_TICK + 2)), failure.getMessage());
        assertTrue(failure.getMessage().contains("started on server tick " + (FIRST_SERVER_TICK + 1)), failure.getMessage());
    }

    @Test
    void aDropAndASwapAreAnsweredByTheirPlayerActionPackets() {
        pressWith(StageChecks.Kind.DROP, "key.keyboard.q", StageChecks.NO_PAYLOAD,
                () -> RuntimeChecks.dropPacketArrived(PLAYER));
        RuntimeChecks.close(STAGE);
        RuntimeChecks.reset();
        RuntimeChecks.beginFilm();
        RuntimeChecks.setFilmingPlayer(PLAYER);

        pressWith(StageChecks.Kind.SWAP, "key.keyboard.f", StageChecks.NO_PAYLOAD,
                () -> RuntimeChecks.swapPacketArrived(PLAYER));
        RuntimeChecks.close(STAGE);
    }

    @Test
    void aDropThatNeverReachesTheServerFailsTheStage() {
        pressWith(StageChecks.Kind.DROP, "key.keyboard.q", StageChecks.NO_PAYLOAD, () -> { });

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    @Test
    void aPacketFromAnotherPlayerAnswersNothing() {
        pressWith(StageChecks.Kind.ATTACK, "key.mouse.left", StageChecks.NO_PAYLOAD,
                () -> RuntimeChecks.punchPacketArrived(OTHER_PLAYER));

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    @Test
    void aUseRequestReceiptForAnotherPlayerAnswersNothing() {
        pressWith(StageChecks.Kind.USE, "key.mouse.right", StageChecks.NO_PAYLOAD,
                () -> RuntimeChecks.usePacketArrived(OTHER_PLAYER));

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    @Test
    void aUseRequestReceiptForTheFilmingPlayerAnswersAUsePress() {
        pressWith(StageChecks.Kind.USE, "key.mouse.right", StageChecks.NO_PAYLOAD,
                () -> RuntimeChecks.usePacketArrived(PLAYER));

        RuntimeChecks.close(STAGE);
    }

    private static final String ATTACK_KEY = "key.mouse.left";
    private static final int ATTACK_GAP_TICKS = 5;

    /** A client tick as the game runs it: its start, what the client sends in it, its end. */
    private static void clientTick(int tick, Runnable sends) {
        RuntimeChecks.serverTickStarted(tick);
        RuntimeChecks.startClientTick();
        sends.run();
        RuntimeChecks.endClientTick();
    }

    private static void clientTick(int tick, int attackSends) {
        clientTick(tick, () -> {
            for (int send = 0; send < attackSends; send++) {
                RuntimeChecks.attackPacketSent();
            }
        });
    }

    private static void serverTick(int tick) {
        clientTick(tick, 0);
    }

    /** Two attack presses {@link #ATTACK_GAP_TICKS} client ticks apart, the game sending both, the second punch {@code secondPunchLate} ticks late or never. */
    private static void twoSentAttacks(boolean secondPunchArrives, int secondPunchLate) {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        clientTick(FIRST_SERVER_TICK + 1, 1);
        RuntimeChecks.punchPacketArrived(PLAYER);
        for (int tick = 2; tick <= ATTACK_GAP_TICKS; tick++) {
            serverTick(FIRST_SERVER_TICK + tick);
        }
        RuntimeChecks.attackPressed(ATTACK_KEY);
        int secondTick = FIRST_SERVER_TICK + ATTACK_GAP_TICKS + 1;
        clientTick(secondTick, 1);
        for (int late = 0; late < secondPunchLate; late++) {
            serverTick(secondTick + 1 + late);
        }
        if (secondPunchArrives) {
            RuntimeChecks.punchPacketArrived(PLAYER);
        }
        serverTick(secondTick + secondPunchLate + 1);
    }

    @Test
    void twoAttacksFiveTicksApartThatTheGameSentAreBothJudgedAndPassWithBothPunches() {
        twoSentAttacks(true, 0);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void theSecondOfTwoSentAttacksFailsWithoutItsPunch() {
        twoSentAttacks(false, 0);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains(ATTACK_KEY + " press #2"), failure.getMessage());
    }

    @Test
    void theSecondOfTwoSentAttacksFailsWhenItsPunchIsOneTickLate() {
        twoSentAttacks(true, 1);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().startsWith("R1 FAIL stage " + STAGE + ":"), failure.getMessage());
        assertTrue(failure.getMessage().contains(ATTACK_KEY + " press #2"), failure.getMessage());
    }

    @Test
    void ofTwoAttacksQueuedInOneTickTheFirstTheGameSentIsJudgedAndTheOtherIsNot() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        clientTick(FIRST_SERVER_TICK + 1, 1);
        RuntimeChecks.punchPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void theAttackTheGameSentOutOfTwoQueuedStillFailsWithoutItsPunch() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        clientTick(FIRST_SERVER_TICK + 1, 1);
        serverTick(FIRST_SERVER_TICK + 2);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains(ATTACK_KEY + " press #1"), failure.getMessage());
        assertFalse(failure.getMessage().contains("press #2"), failure.getMessage());
    }

    @Test
    void twoAttackPacketsForOnePressJudgeOnePressAndFailNothing() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        clientTick(FIRST_SERVER_TICK + 1, 2);
        RuntimeChecks.punchPacketArrived(PLAYER);
        RuntimeChecks.punchPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void anAttackPressTheGameSentNothingForIsNotJudged() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        clientTick(FIRST_SERVER_TICK + 1, 0);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void anAttackPacketOfAnEarlierTickDoesNotAnswerALaterPress() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        clientTick(FIRST_SERVER_TICK + 1, 1);
        RuntimeChecks.punchPacketArrived(PLAYER);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        clientTick(FIRST_SERVER_TICK + 2, 0);
        serverTick(FIRST_SERVER_TICK + 3);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void anAttackPacketThatNeverReachesTheServerFailsTheStage() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        clientTick(FIRST_SERVER_TICK + 1, 1);
        serverTick(FIRST_SERVER_TICK + 2);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains(ATTACK_KEY + " press #1"), failure.getMessage());
    }

    @Test
    void anAttackPressOfAStageThatEndedBeforeTheTickEndsSkipsNothingInTheNextStage() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.press(StageChecks.Kind.ATTACK, ATTACK_KEY, StageChecks.NO_PAYLOAD);
        clientTick(FIRST_SERVER_TICK + 1, 0);
        serverTick(FIRST_SERVER_TICK + 2);

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE), "its punch never came");
    }

    @Test
    void aHotbarPressWhoseSlotTheGameSentInItsOwnTickIsAnsweredByThePacketInThatTick() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.press(StageChecks.Kind.HOTBAR, "key.keyboard.2", 1);
        serverTick(FIRST_SERVER_TICK + 1);
        RuntimeChecks.carriedItemSent(1);
        RuntimeChecks.carriedItemPacketArrived(PLAYER, 1);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aHotbarPacketOneTickAfterTheClientSentTheSlotFails() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.press(StageChecks.Kind.HOTBAR, "key.keyboard.2", 1);
        serverTick(FIRST_SERVER_TICK + 1);
        RuntimeChecks.carriedItemSent(1);
        serverTick(FIRST_SERVER_TICK + 2);
        RuntimeChecks.carriedItemPacketArrived(PLAYER, 1);
        serverTick(FIRST_SERVER_TICK + 3);

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    private static final String HOTBAR_KEY_2 = "key.keyboard.2";
    private static final String USE_KEY = "key.mouse.right";
    private static final String PICK_KEY = "key.mouse.middle";
    private static final int SLOT_0 = 0;
    private static final int SLOT_1 = 1;
    private static final int SLOT_2 = 2;

    @Test
    void aSlotKeyForTheSelectedSlotPressedBeforeAnotherThatTheClientEndsOnSendsNothingAndFailsNothing() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.hotbarPressed("key.keyboard.2", SLOT_1);
        RuntimeChecks.hotbarPressed("key.keyboard.1", SLOT_0);
        serverTick(FIRST_SERVER_TICK + 1);
        serverTick(FIRST_SERVER_TICK + 2);
        serverTick(FIRST_SERVER_TICK + 3);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aLoneSlotPressWhosePacketTheClientSentOnTheNextTickIsJudgedAndPassesWhenItArrivesThen() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.hotbarPressed(HOTBAR_KEY_2, SLOT_2);
        serverTick(FIRST_SERVER_TICK + 1);
        clientTick(FIRST_SERVER_TICK + 2, () -> RuntimeChecks.carriedItemSent(SLOT_2));
        RuntimeChecks.carriedItemPacketArrived(PLAYER, SLOT_2);
        serverTick(FIRST_SERVER_TICK + 3);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aSlotPressTheClientSentInItsOwnTickIsJudgedFromThatTick() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.hotbarPressed(HOTBAR_KEY_2, SLOT_2);
        clientTick(FIRST_SERVER_TICK + 1, () -> RuntimeChecks.carriedItemSent(SLOT_2));
        RuntimeChecks.carriedItemPacketArrived(PLAYER, SLOT_2);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aSlotPressTheClientSentWhosePacketNeverArrivesFails() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.hotbarPressed(HOTBAR_KEY_2, SLOT_2);
        clientTick(FIRST_SERVER_TICK + 1, () -> RuntimeChecks.carriedItemSent(SLOT_2));
        serverTick(FIRST_SERVER_TICK + 2);
        serverTick(FIRST_SERVER_TICK + 3);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains(HOTBAR_KEY_2 + " press #1"), failure.getMessage());
    }

    @Test
    void twoPressesOfOneSlotThatTheClientSentOnceJudgeOneAndFailNothing() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.hotbarPressed(HOTBAR_KEY_2, SLOT_2);
        RuntimeChecks.hotbarPressed(HOTBAR_KEY_2, SLOT_2);
        clientTick(FIRST_SERVER_TICK + 1, () -> RuntimeChecks.carriedItemSent(SLOT_2));
        RuntimeChecks.carriedItemPacketArrived(PLAYER, SLOT_2);
        serverTick(FIRST_SERVER_TICK + 2);
        serverTick(FIRST_SERVER_TICK + 3);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void ofTwoSlotKeysPressedInOneTickOnlyTheSlotTheClientSentIsJudged() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.hotbarPressed(HOTBAR_KEY_2, SLOT_2);
        RuntimeChecks.hotbarPressed("key.keyboard.1", SLOT_0);
        clientTick(FIRST_SERVER_TICK + 1, () -> RuntimeChecks.carriedItemSent(SLOT_2));
        RuntimeChecks.carriedItemPacketArrived(PLAYER, SLOT_2);
        serverTick(FIRST_SERVER_TICK + 2);
        serverTick(FIRST_SERVER_TICK + 3);

        RuntimeChecks.close(STAGE);
    }

    private static final String HOTBAR_KEY_1 = "key.keyboard.1";
    private static final int SLOT_COUNT_BEFORE_TICK = 2;

    /**
     * The sequence of the round 5 review: slot 1 is synchronised, then before one tick slot 0 is pressed twice and
     * slot 1 once. The tick consumes one slot 0 click and the slot 1 click and ends on slot 1. The next tick consumes
     * the second slot 0 click, whose packet goes out at the head of the tick after that.
     */
    private static void secondClickOfASlotSentTwoTicksLater(int arrivalTick, boolean arrives) {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        for (int click = 0; click < SLOT_COUNT_BEFORE_TICK; click++) {
            RuntimeChecks.hotbarPressed(HOTBAR_KEY_1, SLOT_0);
        }
        RuntimeChecks.hotbarPressed(HOTBAR_KEY_2, SLOT_1);
        serverTick(FIRST_SERVER_TICK + 1);
        serverTick(FIRST_SERVER_TICK + 2);
        clientTick(FIRST_SERVER_TICK + 3, () -> RuntimeChecks.carriedItemSent(SLOT_0));
        for (int tick = FIRST_SERVER_TICK + 3; tick < arrivalTick; tick++) {
            serverTick(tick + 1);
        }
        if (arrives) {
            RuntimeChecks.carriedItemPacketArrived(PLAYER, SLOT_0);
        }
        serverTick(arrivalTick + 1);
    }

    @Test
    void theSecondClickOfASlotIsJudgedFromTheTickItIsConsumedAndPassesWithAnOnTimeReceipt() {
        secondClickOfASlotSentTwoTicksLater(FIRST_SERVER_TICK + 3, true);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void theSecondClickOfASlotFailsWithoutItsReceipt() {
        secondClickOfASlotSentTwoTicksLater(FIRST_SERVER_TICK + 3, false);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains(HOTBAR_KEY_1 + " press #2"), failure.getMessage());
    }

    @Test
    void theSecondClickOfASlotFailsWhenItsReceiptIsOneTickLate() {
        secondClickOfASlotSentTwoTicksLater(FIRST_SERVER_TICK + 4, true);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().startsWith("R1 FAIL stage " + STAGE + ":"), failure.getMessage());
    }

    @Test
    void clicksTheGameLostWhenAScreenOpenedAreTakenBackSoALaterSendJudgesNothing() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.hotbarPressed(HOTBAR_KEY_1, SLOT_0);
        RuntimeChecks.hotbarPressed(HOTBAR_KEY_1, SLOT_0);
        serverTick(FIRST_SERVER_TICK + 1);
        RuntimeChecks.clicksReleased();
        serverTick(FIRST_SERVER_TICK + 2);
        clientTick(FIRST_SERVER_TICK + 3, () -> RuntimeChecks.carriedItemSent(SLOT_0));
        serverTick(FIRST_SERVER_TICK + 4);

        RuntimeChecks.close(STAGE);
    }

    // Two clicks of one key inside one tick: the game handles each in a while loop (Minecraft.java:1918-1951).

    @Test
    void twoAttackClicksInOneTickThatTheGameSentBothNeedTheirOwnPunch() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        clientTick(FIRST_SERVER_TICK + 1, 2);
        RuntimeChecks.punchPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains(ATTACK_KEY + " press #2"), failure.getMessage());
    }

    @Test
    void twoAttackClicksInOneTickThatTheGameSentBothPassWithTwoPunches() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        RuntimeChecks.attackPressed(ATTACK_KEY);
        clientTick(FIRST_SERVER_TICK + 1, 2);
        RuntimeChecks.punchPacketArrived(PLAYER);
        RuntimeChecks.punchPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void twoUseClicksInOneTickThatTheGameSentBothNeedTheirOwnReceipt() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.usePressed(USE_KEY);
        RuntimeChecks.usePressed(USE_KEY);
        clientTick(FIRST_SERVER_TICK + 1, () -> {
            useClickSending(1);
            useClickSending(1);
        });
        RuntimeChecks.usePacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains(USE_KEY + " press #2"), failure.getMessage());
    }

    @Test
    void twoUseClicksInOneTickThatTheGameSentBothPassWithTwoReceipts() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.usePressed(USE_KEY);
        RuntimeChecks.usePressed(USE_KEY);
        clientTick(FIRST_SERVER_TICK + 1, () -> {
            useClickSending(1);
            useClickSending(1);
        });
        RuntimeChecks.usePacketArrived(PLAYER);
        RuntimeChecks.usePacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    private static void twoClicksOf(StageChecks.Kind kind, String key, int arrivals, Runnable arrival) {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.press(kind, key, StageChecks.NO_PAYLOAD);
        RuntimeChecks.press(kind, key, StageChecks.NO_PAYLOAD);
        serverTick(FIRST_SERVER_TICK + 1);
        for (int arrived = 0; arrived < arrivals; arrived++) {
            arrival.run();
        }
        serverTick(FIRST_SERVER_TICK + 2);
    }

    private static void twoPickClicks(int picksSent) {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.pickPressed(PICK_KEY);
        RuntimeChecks.pickPressed(PICK_KEY);
        clientTick(FIRST_SERVER_TICK + 1, () -> {
            for (int pick = 0; pick < picksSent; pick++) {
                RuntimeChecks.pickPacketSent();
            }
        });
    }

    @Test
    void twoPickClicksInOneTickThatTheGameSentBothPassWithTwoReceipts() {
        twoPickClicks(2);
        RuntimeChecks.pickPacketArrived(PLAYER);
        RuntimeChecks.pickPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void twoPickClicksInOneTickThatTheGameSentBothNeedTheirOwnReceipt() {
        twoPickClicks(2);
        RuntimeChecks.pickPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains(PICK_KEY + " press #2"), failure.getMessage());
    }

    @Test
    void aPickClickAtAirSendsNothingSoItIsNotJudgedAndFailsNothing() {
        twoPickClicks(0);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void ofTwoPickClicksTheGameSentOnePacketForOnlyTheFirstIsJudged() {
        twoPickClicks(1);
        RuntimeChecks.pickPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aPickPacketFromAnotherPlayerAnswersNothing() {
        twoPickClicks(1);
        RuntimeChecks.pickPacketArrived(OTHER_PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    @Test
    void twoDropClicksInOneTickNeedTwoDropPackets() {
        twoClicksOf(StageChecks.Kind.DROP, "key.keyboard.q", 1, () -> RuntimeChecks.dropPacketArrived(PLAYER));

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    @Test
    void twoDropClicksInOneTickPassWithTwoDropPackets() {
        twoClicksOf(StageChecks.Kind.DROP, "key.keyboard.q", 2, () -> RuntimeChecks.dropPacketArrived(PLAYER));

        RuntimeChecks.close(STAGE);
    }

    @Test
    void twoSwapClicksInOneTickNeedTwoSwapPackets() {
        twoClicksOf(StageChecks.Kind.SWAP, "key.keyboard.f", 1, () -> RuntimeChecks.swapPacketArrived(PLAYER));

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    @Test
    void twoSwapClicksInOneTickPassWithTwoSwapPackets() {
        twoClicksOf(StageChecks.Kind.SWAP, "key.keyboard.f", 2, () -> RuntimeChecks.swapPacketArrived(PLAYER));

        RuntimeChecks.close(STAGE);
    }

    @Test
    void clicksTheGameDiscardsWhileAnItemIsInUseAreNeverRecordedSoNoReceiptIsExpected() {
        for (RuntimeChecks.Role role : new RuntimeChecks.Role[] {RuntimeChecks.Role.ATTACK, RuntimeChecks.Role.USE,
                RuntimeChecks.Role.PICK}) {
            assertNull(RuntimeChecks.expectedKind(role, false, false, true), role.name());
        }
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        serverTick(FIRST_SERVER_TICK + 1);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aUsePressWithNoRequestSentIsNotJudgedAndFailsNothing() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.usePressed(USE_KEY);
        serverTick(FIRST_SERVER_TICK + 1);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aUsePressTheClientSentARequestForNeedsItsReceiptWhateverTheHandHeldAtThePress() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.usePressed(USE_KEY);
        clientTick(FIRST_SERVER_TICK + 1, () -> useClickSending(1));
        serverTick(FIRST_SERVER_TICK + 2);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains(USE_KEY + " press #1"), failure.getMessage());
    }

    @Test
    void aUsePressTheClientSentARequestForPassesWithItsReceiptOnTime() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.usePressed(USE_KEY);
        clientTick(FIRST_SERVER_TICK + 1, () -> useClickSending(1));
        RuntimeChecks.usePacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aUsePressTheClientSentARequestForFailsWhenItsReceiptIsOneTickLate() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.usePressed(USE_KEY);
        clientTick(FIRST_SERVER_TICK + 1, () -> useClickSending(1));
        serverTick(FIRST_SERVER_TICK + 2);
        RuntimeChecks.usePacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 3);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().startsWith("R1 FAIL stage " + STAGE + ":"), failure.getMessage());
    }

    @Test
    void ofTwoUsePressesInOneTickWithOneClickSentOnlyTheFirstIsJudged() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.usePressed(USE_KEY);
        RuntimeChecks.usePressed(USE_KEY);
        clientTick(FIRST_SERVER_TICK + 1, () -> useClickSending(1));
        RuntimeChecks.usePacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    // A use click: the use requests the client sends while one startUseItem runs answer one press.

    private static void useClickSending(int requests) {
        RuntimeChecks.useClickStarted();
        for (int request = 0; request < requests; request++) {
            RuntimeChecks.useRequestSent();
        }
        RuntimeChecks.useClickEnded();
    }

    private static void pressUseAndSend(int requests, int receipts) {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.press(StageChecks.Kind.USE, "key.mouse.right", StageChecks.NO_PAYLOAD);
        serverTick(FIRST_SERVER_TICK + 1);
        useClickSending(requests);
        for (int receipt = 0; receipt < receipts; receipt++) {
            RuntimeChecks.usePacketArrived(PLAYER);
        }
        serverTick(FIRST_SERVER_TICK + 2);
    }

    @Test
    void aUseClickThatSentTwoRequestsNeedsTwoReceipts() {
        pressUseAndSend(2, 1);

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    @Test
    void aUseClickThatSentTwoRequestsPassesWithTwoReceipts() {
        pressUseAndSend(2, 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aUseClickThatSentThreeRequestsNeedsThreeReceipts() {
        pressUseAndSend(3, 2);

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    @Test
    void aUseClickThatSentThreeRequestsPassesWithThreeReceipts() {
        pressUseAndSend(3, 3);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void twoUseClicksInOneTickThatEachSentARequestFailWithOneReceipt() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.press(StageChecks.Kind.USE, "key.mouse.right", StageChecks.NO_PAYLOAD);
        RuntimeChecks.press(StageChecks.Kind.USE, "key.mouse.right", StageChecks.NO_PAYLOAD);
        serverTick(FIRST_SERVER_TICK + 1);
        useClickSending(1);
        useClickSending(1);
        RuntimeChecks.usePacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    @Test
    void aUseRequestSentOutsideAUseClickIsNotCounted() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.press(StageChecks.Kind.USE, "key.mouse.right", StageChecks.NO_PAYLOAD);
        serverTick(FIRST_SERVER_TICK + 1);
        RuntimeChecks.useRequestSent();
        useClickSending(1);
        RuntimeChecks.usePacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aClientTestThatNeverBeganAFilmCountsNoPacket() {
        RuntimeChecks.reset();

        RuntimeChecks.inputPacketArrived(PLAYER, FORWARD);
        RuntimeChecks.carriedItemPacketArrived(PLAYER, 1);
        RuntimeChecks.punchPacketArrived(PLAYER);
    }

    // The film's lifecycle: checks run only between beginFilm and endFilm, and each film starts clean.

    @Test
    void captionsOutsideAFilmAreNotChecked() {
        RuntimeChecks.reset();

        RuntimeChecks.caption("a", "First");
        RuntimeChecks.caption("b", "Second");

        assertFalse(RuntimeChecks.isStageOpen());
    }

    @Test
    void aSecondFilmInTheSameProcessGetsItsCaptionSpansAfterAFilmWithStages() {
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        ticks(StageChecks.STAGE_TAIL_TICKS);
        RuntimeChecks.close(STAGE);
        RuntimeChecks.endFilm();

        RuntimeChecks.beginFilm();
        RuntimeChecks.caption("spawn.first", "First");
        ticks(StageChecks.STAGE_TAIL_TICKS - 1);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.caption("spawn.second", "Second"));

        assertTrue(failure.getMessage().startsWith("R2 FAIL stage spawn.first:"), failure.getMessage());
    }

    @Test
    void endingAFilmWithAnExplicitStageStillOpenFailsR2NamingTheStage() {
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        ticks(StageChecks.STAGE_TAIL_TICKS);

        AssertionError failure = assertThrows(AssertionError.class, RuntimeChecks::endFilm);

        assertTrue(failure.getMessage().startsWith("R2 FAIL stage " + STAGE + ":"), failure.getMessage());
        assertTrue(failure.getMessage().contains("end marker"), failure.getMessage());
        assertFalse(RuntimeChecks.isStageOpen());
    }

    @Test
    void theWorldClearingEndsTheLastCaptionSpanAtOnceSoItsEndMarkerIsNotAfterTheContent() {
        RuntimeChecks.caption("spawn.first", "First");
        ticks(StageChecks.STAGE_TAIL_TICKS);

        RuntimeChecks.worldCleared();

        assertFalse(RuntimeChecks.isStageOpen());
        RuntimeChecks.endFilm();
    }

    @Test
    void aSpanThatBrokeARuleAtTheWorldClearingFailsTheFilmAtItsEndAndNotInTheDisconnect() {
        RuntimeChecks.caption("spawn.first", "First");

        RuntimeChecks.worldCleared();

        AssertionError failure = assertThrows(AssertionError.class, RuntimeChecks::endFilm);
        assertTrue(failure.getMessage().startsWith("R2 FAIL stage spawn.first:"), failure.getMessage());
    }

    @Test
    void theWorldClearingLeavesAMarkedStageForItsOwnEndMarker() {
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);

        RuntimeChecks.worldCleared();

        assertTrue(RuntimeChecks.isStageOpen());
    }

    @Test
    void endingAFilmTurnsTheChecksOff() {
        RuntimeChecks.endFilm();

        RuntimeChecks.caption("a", "First");
        RuntimeChecks.caption("b", "Second");

        assertFalse(RuntimeChecks.isStageOpen());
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
    void endingTheFilmEndsTheLastSpan() {
        RuntimeChecks.caption("spawn.last", "Last");
        ticks(StageChecks.STAGE_TAIL_TICKS - 1);

        AssertionError failure = assertThrows(AssertionError.class, RuntimeChecks::endFilm);

        assertTrue(failure.getMessage().startsWith("R2 FAIL stage spawn.last:"), failure.getMessage());
        assertFalse(RuntimeChecks.isStageOpen());
    }

    @Test
    void endingAFilmWithNoSpanOpenDoesNothing() {
        RuntimeChecks.endFilm();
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

        RuntimeChecks.endFilm();
    }

    @Test
    void aCaptionInTheFirstTicksOfAMarkedStageOpensIt() {
        assertNull(RuntimeChecks.stageOpenedByCaption(), "no stage is open");
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);

        assertEquals(STAGE, RuntimeChecks.stageOpenedByCaption());
        for (int tick = 0; tick <= StageChecks.CAPTION_SETTLE_TICKS; tick++) {
            RuntimeChecks.startClientTick();
        }
        assertNull(RuntimeChecks.stageOpenedByCaption(), "a caption after the settle window opens no stage");
    }

    @Test
    void aCaptionSpanIsNotAMarkedStage() {
        RuntimeChecks.caption("spawn.first", "First");

        assertNull(RuntimeChecks.stageOpenedByCaption(), "a span has no start marker, so no caption opens it");
    }

    private static final String OVERLAP = "R7 FAIL HUD elements overlap: test";

    @Test
    void eachPictureRuleFailsItsStageAndNotTheNext() {
        for (RecordingFaults.Rule rule : RecordingFaults.RULES) {
            RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
            RecordingFaults.note(rule, "first");
            RecordingFaults.note(rule, "second");

            AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

            assertEquals(rule + " FAIL first", failure.getMessage());
            RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
            RuntimeChecks.close(STAGE);
        }
    }

    @Test
    void aChunkThatLoadedBetweenTwoScenesFailsTheNextOne() {
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.close(STAGE);
        RecordingFaults.note(RecordingFaults.Rule.R13, "between");
        RecordingFaults.note(RecordingFaults.Rule.R8, "between");
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertEquals("R13 FAIL between", failure.getMessage());
    }

    @Test
    void aChunkThatNeverArrivesIsAHoleInTheScene() {
        ChunkPos player = new ChunkPos(3, -4);
        assertNull(FilmChunks.hole((x, z) -> true, player, 32, false));
        for (ChunkPos missing : List.of(player, new ChunkPos(3, -20), new ChunkPos(3, 13),
                new ChunkPos(3, -36), new ChunkPos(35, -4))) {
            assertEquals(missing, FilmChunks.hole((x, z) -> x != missing.x() || z != missing.z(), player, 32, false));
        }
        assertNull(FilmChunks.hole((x, z) -> x != 35 || z != 28, player, 32, false), "outside the tracking circle");
    }

    @Test
    void theWholeViewIncludesTheRingThatItsOutermostChunksNeed() {
        ChunkPos player = new ChunkPos(0, 0);
        FilmChunks.Loaded withoutTheRing = (x, z) -> ChunkTrackingView.isInViewDistance(0, 0, 12, x, z);
        assertNull(FilmChunks.hole(withoutTheRing, player, 12, false));
        assertNotNull(FilmChunks.hole(withoutTheRing, player, 12, true));
        FilmChunks.Loaded sentByTheServer = (x, z) -> ChunkTrackingView.isWithinDistance(0, 0, 12, x, z, true);
        assertNull(FilmChunks.hole(sentByTheServer, player, 12, true));
    }

    @Test
    void aCutOffPanelLineFailsItsStageNamingR8() {
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        String line = "GPU NVIDIA GeForce GTX 1070/PCIe/SS…";
        ClientGameTestRecordingHud.noteCutOff(line, 1, 100);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertEquals("R8 FAIL a panel line is cut off: \"" + line + "\"", failure.getMessage());
    }

    @Test
    void aPanelLineWiderThanItsBoxFailsAndOneThatFitsPasses() {
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        ClientGameTestRecordingHud.noteCutOff("GPU NVIDIA GeForce GTX 1070", 100, 100);
        RuntimeChecks.close(STAGE);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        ClientGameTestRecordingHud.noteCutOff("GPU NVIDIA GeForce GTX 1070", 101, 100);

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    @Test
    void aStageWhoseHudOverlappedFailsAtItsEndMarkerNamingR7() {
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        ClientGameTestRecordingHud.noteOverlap(true, OVERLAP);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertEquals(OVERLAP, failure.getMessage());
    }

    @Test
    void anOverlapJoinsTheOtherRulesFailuresInOneMessage() {
        RuntimeChecks.open(STAGE, StageOptions.atLeast(40));
        ClientGameTestRecordingHud.noteOverlap(true, OVERLAP);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().startsWith("R2 FAIL stage " + STAGE + ":"), failure.getMessage());
        assertTrue(failure.getMessage().endsWith("\n" + OVERLAP), failure.getMessage());
    }

    @Test
    void anOverlapDrawnBetweenStagesIsNotHeldAgainstTheNextOne() {
        ClientGameTestRecordingHud.noteOverlap(true, OVERLAP);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void anOverlapBeforeTheFirstCaptionSpanIsNotHeldAgainstIt() {
        ClientGameTestRecordingHud.noteOverlap(true, OVERLAP);
        RuntimeChecks.caption("s1", "first caption");

        assertNull(ClientGameTestRecordingHud.takeOverlap());
    }

    @Test
    void aRehearsalOutsideTheShowcaseProfileNeverFailsR7() {
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        ClientGameTestRecordingHud.noteOverlap(false, OVERLAP);

        RuntimeChecks.close(STAGE);
    }
}
