package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.UUID;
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
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000001");
    private static final UUID OTHER_PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000002");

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
        assertEquals("[RUNTIME_CHECKS] stage=" + STAGE + " R1=pass R2=pass R4=pass presses=3",
                RuntimeChecks.verdictLine(STAGE, new StageChecks.Verdict(null, null, null, 3)));
        assertEquals("[RUNTIME_CHECKS] stage=" + STAGE + " R1=FAIL R2=pass R4=FAIL presses=0",
                RuntimeChecks.verdictLine(STAGE, new StageChecks.Verdict("R1 FAIL", null, "R4 FAIL", 0)));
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

    private static StageChecks.Kind expected(RuntimeChecks.Role role, boolean screenOpen, boolean targetsSomething,
            boolean holdsAnItem, boolean keyAlreadyDown, boolean slotAlreadySelected) {
        return RuntimeChecks.expectedKind(role, screenOpen, targetsSomething, holdsAnItem, keyAlreadyDown,
                slotAlreadySelected, false);
    }

    @Test
    void anAttackReachesTheServerWhetherItTargetsSomethingOrAir() {
        assertEquals(StageChecks.Kind.ATTACK, expected(RuntimeChecks.Role.ATTACK, false, true, false, false, false));
        assertEquals(StageChecks.Kind.ATTACK, expected(RuntimeChecks.Role.ATTACK, false, false, true, false, false));
    }

    @Test
    void aUseReachesTheServerOnATargetOrWithAnItemInHandButNotWithEmptyHandsOnAir() {
        assertEquals(StageChecks.Kind.USE, expected(RuntimeChecks.Role.USE, false, true, false, false, false));
        assertEquals(StageChecks.Kind.USE, expected(RuntimeChecks.Role.USE, false, false, true, false, false));
        assertNull(expected(RuntimeChecks.Role.USE, false, false, false, false, false));
    }

    @Test
    void anAttackOrUseWhileAnItemIsInUseSendsNothing() {
        assertNull(RuntimeChecks.expectedKind(RuntimeChecks.Role.ATTACK, false, true, true, false, false, true));
        assertNull(RuntimeChecks.expectedKind(RuntimeChecks.Role.USE, false, true, true, false, false, true));
    }

    @Test
    void aDropAndASwapOfTheOffhandAlwaysReachTheServer() {
        assertEquals(StageChecks.Kind.DROP, expected(RuntimeChecks.Role.DROP, false, false, false, false, false));
        assertEquals(StageChecks.Kind.SWAP, expected(RuntimeChecks.Role.SWAP, false, false, false, false, false));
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
        for (RuntimeChecks.Role role : RuntimeChecks.Role.values()) {
            assertNull(expected(role, true, true, true, false, false), role.name());
        }
    }

    @Test
    void anyOtherKeyIsNotJudged() {
        assertNull(expected(RuntimeChecks.Role.OTHER, false, true, true, false, false));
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

    // An attack at air: the game sends it while missTime is 0, and one per client tick.

    private static final int AIR_CLICK_GAP_TICKS = 5;
    private static final int MISS_TIME_AFTER_AN_AIR_ATTACK = 10;

    private static final int NORMAL_SLOT = 0;
    private static final int SPEAR_SLOT = 1;

    private static boolean hasMissTimeAtTick;
    private static int missTimeAtTick;
    private static int selectedSlotAtTick;

    @BeforeEach
    void startFromAnUntouchedTick() {
        hasMissTimeAtTick = true;
        missTimeAtTick = 0;
        selectedSlotAtTick = NORMAL_SLOT;
    }

    private static void attackPressed(RuntimeChecks.Target target, boolean hasMissTime, int missTime) {
        hasMissTimeAtTick = hasMissTime;
        missTimeAtTick = missTime;
        RuntimeChecks.attackPressed("key.mouse.left", target);
    }

    private static void airClick(boolean hasMissTime, int missTime) {
        attackPressed(RuntimeChecks.Target.AIR, hasMissTime, missTime);
    }

    /** A client tick start: the game state it reads is what the test set, with the hotbar keys applied first. */
    private static void serverTick(int tick) {
        RuntimeChecks.serverTickStarted(tick);
        RuntimeChecks.resolveAttacks(hasMissTimeAtTick, missTimeAtTick,
                RuntimeChecks.slotInHand(RuntimeChecks.pendingHotbarSlot(), selectedSlotAtTick) == SPEAR_SLOT);
        RuntimeChecks.startClientTick();
    }

    /** Two released air clicks {@link #AIR_CLICK_GAP_TICKS} client ticks apart, the second punch {@code secondPunchLate} ticks late or never. */
    private static void twoReleasedAirClicks(boolean secondPunchArrives, int secondPunchLate) {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        airClick(true, 0);
        serverTick(FIRST_SERVER_TICK + 1);
        RuntimeChecks.punchPacketArrived(PLAYER);
        for (int tick = 2; tick <= AIR_CLICK_GAP_TICKS; tick++) {
            serverTick(FIRST_SERVER_TICK + tick);
        }
        airClick(true, 0);
        int secondTick = FIRST_SERVER_TICK + AIR_CLICK_GAP_TICKS + 1;
        serverTick(secondTick);
        for (int late = 0; late < secondPunchLate; late++) {
            serverTick(secondTick + 1 + late);
        }
        if (secondPunchArrives) {
            RuntimeChecks.punchPacketArrived(PLAYER);
        }
        serverTick(secondTick + secondPunchLate + 1);
    }

    @Test
    void anAttackIsSentOnlyWhileMissTimeIsNotPositiveAndNoAirAttackIsQueuedInTheTick() {
        assertTrue(RuntimeChecks.attackSends(0, false));
        assertTrue(RuntimeChecks.attackSends(-1, false));
        assertFalse(RuntimeChecks.attackSends(1, false));
        assertFalse(RuntimeChecks.attackSends(MISS_TIME_AFTER_AN_AIR_ATTACK, false));
        assertFalse(RuntimeChecks.attackSends(0, true));
    }

    @Test
    void twoReleasedAirClicksFiveTicksApartAreBothJudgedAndPassWithBothPunches() {
        twoReleasedAirClicks(true, 0);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void theSecondOfTwoReleasedAirClicksFiveTicksApartFailsWithoutItsPunch() {
        twoReleasedAirClicks(false, 0);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains("key.mouse.left press #2"), failure.getMessage());
    }

    @Test
    void theSecondOfTwoReleasedAirClicksFiveTicksApartFailsWhenItsPunchIsOneTickLate() {
        twoReleasedAirClicks(true, 1);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().startsWith("R1 FAIL stage " + STAGE + ":"), failure.getMessage());
        assertTrue(failure.getMessage().contains("key.mouse.left press #2"), failure.getMessage());
    }

    @Test
    void aSecondAirClickInTheSameTickIsNotSentSoOnePunchAnswersBoth() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        airClick(true, 0);
        airClick(true, 0);
        serverTick(FIRST_SERVER_TICK + 1);
        RuntimeChecks.punchPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void aSecondAirClickInTheSameTickIsSentInCreativeModeSoItNeedsItsOwnPunch() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        airClick(false, 0);
        airClick(false, 0);
        serverTick(FIRST_SERVER_TICK + 1);
        RuntimeChecks.punchPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    @Test
    void anAirClickWhileMissTimeIsStillCountingIsNotJudged() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        airClick(true, AIR_CLICK_GAP_TICKS);
        serverTick(FIRST_SERVER_TICK + 1);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void anAirClickInTheNextTickIsSentAgainOnceMissTimeIsZero() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        airClick(true, 0);
        serverTick(FIRST_SERVER_TICK + 1);
        RuntimeChecks.punchPacketArrived(PLAYER);
        airClick(true, 0);
        serverTick(FIRST_SERVER_TICK + 2);
        serverTick(FIRST_SERVER_TICK + 3);

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE), "the second click's punch never came");
    }

    private static void attack(RuntimeChecks.Target target, boolean piercing, int missTime) {
        selectedSlotAtTick = piercing ? SPEAR_SLOT : NORMAL_SLOT;
        attackPressed(target, true, missTime);
    }

    @Test
    void anAttackAtAnEntityWhileMissTimeIsStillCountingIsNotJudged() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        attack(RuntimeChecks.Target.ENTITY, false, AIR_CLICK_GAP_TICKS);
        serverTick(FIRST_SERVER_TICK + 1);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void anAttackAtAnEntityAfterAnAirAttackInTheSameTickIsNotSent() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        attack(RuntimeChecks.Target.AIR, false, 0);
        attack(RuntimeChecks.Target.ENTITY, false, 0);
        serverTick(FIRST_SERVER_TICK + 1);
        RuntimeChecks.punchPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void twoSpearAttacksAtAirInOneTickAreBothSentBecauseAStabLeavesMissTimeAlone() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        attack(RuntimeChecks.Target.AIR, true, 0);
        attack(RuntimeChecks.Target.AIR, true, 0);
        serverTick(FIRST_SERVER_TICK + 1);
        RuntimeChecks.punchPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE), "two stabs, one packet");
    }

    @Test
    void theSlotInHandIsTheHighestHotbarSlotPressedInThePendingTickWhateverTheOrderElseTheSelectedOne() {
        assertEquals(NORMAL_SLOT, RuntimeChecks.slotInHand(RuntimeChecks.pendingHotbarSlot(), NORMAL_SLOT));

        RuntimeChecks.hotbarPressed(SPEAR_SLOT);
        assertEquals(SPEAR_SLOT, RuntimeChecks.slotInHand(RuntimeChecks.pendingHotbarSlot(), NORMAL_SLOT));
        RuntimeChecks.hotbarPressed(NORMAL_SLOT);
        assertEquals(SPEAR_SLOT, RuntimeChecks.slotInHand(RuntimeChecks.pendingHotbarSlot(), NORMAL_SLOT));
    }

    @Test
    void hotbarKeysInDescendingSlotOrderLeaveTheHigherSlotInHand() {
        RuntimeChecks.hotbarPressed(SPEAR_SLOT + 2);
        RuntimeChecks.hotbarPressed(SPEAR_SLOT);

        assertEquals(SPEAR_SLOT + 2, RuntimeChecks.slotInHand(RuntimeChecks.pendingHotbarSlot(), NORMAL_SLOT));
    }

    @Test
    void thePendingHotbarSlotIsForgottenWhenTheNextClientTickStarts() {
        RuntimeChecks.hotbarPressed(SPEAR_SLOT);

        RuntimeChecks.startClientTick();

        assertEquals(NORMAL_SLOT, RuntimeChecks.slotInHand(RuntimeChecks.pendingHotbarSlot(), NORMAL_SLOT));
    }

    @Test
    void twoAirAttacksQueuedBeforeASwitchToASpearAreBothSent() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        airClick(true, 0);
        airClick(true, 0);
        RuntimeChecks.hotbarPressed(SPEAR_SLOT);
        serverTick(FIRST_SERVER_TICK + 1);
        RuntimeChecks.punchPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE), "two stabs, one packet");
    }

    @Test
    void twoAirAttacksQueuedAfterASwitchToASpearAreBothSent() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.hotbarPressed(SPEAR_SLOT);
        airClick(true, 0);
        airClick(true, 0);
        serverTick(FIRST_SERVER_TICK + 1);
        RuntimeChecks.punchPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE), "two stabs, one packet");
    }

    @Test
    void twoAirAttacksQueuedAroundHotbarKeysInDescendingOrderStillSeeTheHigherSpearSlot() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.hotbarPressed(SPEAR_SLOT);
        airClick(true, 0);
        RuntimeChecks.hotbarPressed(NORMAL_SLOT);
        airClick(true, 0);
        serverTick(FIRST_SERVER_TICK + 1);
        RuntimeChecks.punchPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE), "two stabs, one packet");
    }

    @Test
    void twoAirAttacksQueuedAfterASwitchFromASpearToAnotherItemSendOnlyTheFirst() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        selectedSlotAtTick = SPEAR_SLOT;
        RuntimeChecks.hotbarPressed(NORMAL_SLOT);
        airClick(true, 0);
        airClick(true, 0);
        serverTick(FIRST_SERVER_TICK + 1);
        RuntimeChecks.punchPacketArrived(PLAYER);
        serverTick(FIRST_SERVER_TICK + 2);

        RuntimeChecks.close(STAGE);
    }

    @Test
    void anAttackTheGameDropsIsNotJudgedButOneItSendsWithNoPunchStillFails() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        airClick(true, 0);
        airClick(true, 0);
        serverTick(FIRST_SERVER_TICK + 1);
        serverTick(FIRST_SERVER_TICK + 2);

        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        assertTrue(failure.getMessage().contains("key.mouse.left press #1"), failure.getMessage());
        assertFalse(failure.getMessage().contains("press #2"), failure.getMessage());
    }

    @Test
    void anAttackQueuedInAStageThatClosedBeforeTheTickDoesNotSkipAPressOfTheNextStage() {
        serverTick(FIRST_SERVER_TICK);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        airClick(true, MISS_TIME_AFTER_AN_AIR_ATTACK);
        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        RuntimeChecks.press(StageChecks.Kind.ATTACK, "key.mouse.left", StageChecks.NO_PAYLOAD);
        serverTick(FIRST_SERVER_TICK + 1);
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
}
