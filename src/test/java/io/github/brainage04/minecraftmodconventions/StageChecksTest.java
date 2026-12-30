package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The runtime rules R1, R2, R4 and R6 of a stage, with no client: a test drives the ticks, the presses and the
 * server's arrivals the way the game's hooks do, and reads the verdict at the end marker.
 */
class StageChecksTest {
    private static final String STAGE = "showcase.sword";
    private static final String LMB = "key.mouse.left";
    private static final int FIRST_SERVER_TICK = 100;
    private static final int GAP = 5;
    private static final int PRESSES = 8;

    private final StageChecks checks = new StageChecks();
    private int client;
    private int server = FIRST_SERVER_TICK;

    @BeforeEach
    void startOnATick() {
        tick();
    }

    /** One client tick that starts on the next server tick, as the harness's guard makes it. */
    private void tick() {
        client++;
        server++;
        checks.pairTick(client, server, false);
    }

    private void ticks(int count) {
        for (int index = 0; index < count; index++) {
            tick();
        }
    }

    private void open(StageOptions options) {
        assertNull(checks.open(STAGE, options, client));
    }

    /** A checked attack made between two client ticks, reaching the server on {@code arrivalOffset} from its plan. */
    private void attack(int arrivalOffset) {
        checks.press(StageChecks.Kind.ATTACK, LMB, true);
        int planned = server + 1;
        tick();
        checks.arrival(StageChecks.Kind.ATTACK, planned + arrivalOffset);
    }

    private void attackEvery(int gap, int count) {
        for (int press = 0; press < count; press++) {
            attack(0);
            ticks(gap - 1);
        }
    }

    // R1

    @Test
    void r1AStageOfPressesOnTheirPlannedTicksPasses() {
        open(StageOptions.DEFAULT);
        attackEvery(GAP, PRESSES);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertTrue(verdict.ok(), verdict.failures());
    }

    @Test
    void r1APressThatReachesTheServerOneTickLateNamesTheRuleThePressAndBothTicks() {
        open(StageOptions.DEFAULT);
        attackEvery(GAP, 2);
        int planned = server + 1;
        attack(1);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r1());
        assertTrue(verdict.r1().startsWith("R1 FAIL stage " + STAGE + ":"), verdict.r1());
        assertTrue(verdict.r1().contains(LMB + " press #3"), verdict.r1());
        assertTrue(verdict.r1().contains("planned for server tick " + planned), verdict.r1());
        assertTrue(verdict.r1().contains("reached the server on tick " + (planned + 1)), verdict.r1());
    }

    @Test
    void r1AServerThatSkipsATickBetweenTwoScriptedPressesFails() {
        open(StageOptions.DEFAULT);
        attack(0);
        ticks(2);
        server++;
        tick();
        attack(0);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r1());
        assertTrue(verdict.r1().startsWith("R1 FAIL stage " + STAGE + ":"), verdict.r1());
        assertTrue(verdict.r1().contains("2 server ticks after"), verdict.r1());
        assertTrue(verdict.r1().contains("between two scripted presses"), verdict.r1());
    }

    @Test
    void r1AClientTickThatRepeatsTheServerTickBetweenTwoPressesFails() {
        open(StageOptions.DEFAULT);
        attack(0);
        client++;
        checks.pairTick(client, server, false);
        ticks(2);
        attack(0);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r1());
        assertTrue(verdict.r1().contains("0 server ticks after"), verdict.r1());
    }

    @Test
    void r1MenuTicksInPausedSingleplayerDoNotHideLateInputOnResume() {
        open(StageOptions.DEFAULT);
        attack(0);
        checks.pairTick(++client, server, true);
        checks.pairTick(++client, server, true);
        attack(0);
        assertTrue(checks.close(STAGE, client).ok());

        open(StageOptions.DEFAULT);
        attack(0);
        checks.pairTick(++client, server, true);
        attack(1);
        assertTrue(checks.close(STAGE, client).r1().contains("planned for server tick " + server));
    }

    @Test
    void r1ASkippedServerTickBeforeTheFirstPressOrAfterTheLastIsNotJudged() {
        open(StageOptions.DEFAULT);
        server++;
        tick();
        attack(0);
        ticks(2);
        attack(0);
        server++;
        tick();

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1AFirstPressWhoseSendingClientTickStartsTwoServerTicksOnIsPlannedForThatTick() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.ATTACK, LMB, true);
        server++;
        tick();
        checks.arrival(StageChecks.Kind.ATTACK, server);
        ticks(GAP - 1);
        attack(0);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertTrue(verdict.ok(), verdict.failures());
    }

    @Test
    void r1AFirstPressThatArrivesAfterTheServerTickItsSendingClientTickStartedOnFails() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.ATTACK, LMB, true);
        server++;
        tick();
        int sentOn = server;
        checks.arrival(StageChecks.Kind.ATTACK, sentOn + 1);
        ticks(GAP - 1);
        attack(0);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r1());
        assertTrue(verdict.r1().contains("planned for server tick " + sentOn), verdict.r1());
    }

    @Test
    void r1ASkippedServerTickBetweenTwoPressesFailsAfterSlipsBeforeTheFirstPressFilledTheSlipRecord() {
        open(StageOptions.DEFAULT);
        for (int slip = 0; slip < StageChecks.MAX_SLIPS; slip++) {
            server++;
            tick();
        }
        attack(0);
        ticks(GAP - 1);
        checks.press(StageChecks.Kind.ATTACK, LMB, true);
        server++;
        tick();
        checks.arrival(StageChecks.Kind.ATTACK, server);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r1());
        assertTrue(verdict.r1().contains("between two scripted presses"), verdict.r1());
    }

    @Test
    void r1AStageWithNoScriptedPressIsNotJudgedOnItsServerTicks() {
        open(StageOptions.DEFAULT);
        ticks(2);
        server += 2;
        tick();

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1APressEveryFourTicksFailsAFiveTickCadence() {
        open(StageOptions.DEFAULT);
        checks.cadence(LMB, StageChecks.Kind.ATTACK, GAP);
        attackEvery(GAP - 1, PRESSES);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r1());
        assertTrue(verdict.r1().startsWith("R1 FAIL stage " + STAGE + ":"), verdict.r1());
        assertTrue(verdict.r1().contains(LMB + " press #2"), verdict.r1());
        assertTrue(verdict.r1().contains("planned " + (GAP - 1) + " server ticks after"), verdict.r1());
        assertTrue(verdict.r1().contains("declared " + GAP), verdict.r1());
    }

    @Test
    void r1ACadenceOfFiveTicksPassesFivePressesFiveTicksApart() {
        open(StageOptions.DEFAULT);
        checks.cadence(LMB, StageChecks.Kind.ATTACK, GAP);
        attackEvery(GAP, PRESSES);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1APressOfADeclaredKeyThatNeverArrivesFailsEvenWhenTheHelperDidNotFlagIt() {
        open(StageOptions.DEFAULT);
        checks.cadence(LMB, StageChecks.Kind.ATTACK, GAP);
        checks.press(StageChecks.Kind.ATTACK, LMB, false);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r2(), "a press that never arrived means the stage ended before its work was done");
    }

    @Test
    void r1APressOfAnUndeclaredKeyThatNoHelperFlaggedIsNotJudged() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.ATTACK, LMB, false);
        ticks(GAP);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1AStageWithNoServerRunningIsNotJudgedOnTicks() {
        client++;
        checks.pairTick(client, StageChecks.NO_SERVER_TICK, false);
        open(StageOptions.DEFAULT);
        client++;
        checks.pairTick(client, StageChecks.NO_SERVER_TICK, false);
        checks.press(StageChecks.Kind.ATTACK, LMB, true);
        client++;
        checks.pairTick(client, StageChecks.NO_SERVER_TICK, false);

        assertTrue(checks.close(STAGE, client).ok());
    }

    /** A press of {@code kind} made between two client ticks, reaching the server {@code arrivalOffset} ticks from its plan. */
    private void pressOf(StageChecks.Kind kind, String key, int arrivalOffset) {
        checks.press(kind, key, true);
        int planned = server + 1;
        tick();
        checks.arrival(kind, planned + arrivalOffset);
    }

    @Test
    void r1AMovementPressOnItsPlannedTickPasses() {
        open(StageOptions.DEFAULT);
        pressOf(StageChecks.Kind.MOVE, "key.keyboard.w", 0);
        ticks(GAP);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1AMovementPressThatReachesTheServerOneTickLateNamesTheKey() {
        open(StageOptions.DEFAULT);
        int planned = server + 1;
        pressOf(StageChecks.Kind.MOVE, "key.keyboard.w", 1);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r1());
        assertTrue(verdict.r1().contains("key.keyboard.w press #1"), verdict.r1());
        assertTrue(verdict.r1().contains("planned for server tick " + planned), verdict.r1());
        assertTrue(verdict.r1().contains("reached the server on tick " + (planned + 1)), verdict.r1());
    }

    @Test
    void r1AHotbarPressIsPlannedOneTickLaterThanAnAttackBecauseItsPacketLeavesAtTheNextTick() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.HOTBAR, "key.keyboard.2", true);
        int planned = server + 1 + StageChecks.HOTBAR_DELAY_TICKS;
        ticks(StageChecks.HOTBAR_DELAY_TICKS + 1);
        checks.arrival(StageChecks.Kind.HOTBAR, planned);
        ticks(GAP);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1AHotbarPressThatNeverArrivesFailsTheStageAsEndingBeforeItsWorkWasDone() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.HOTBAR, "key.keyboard.2", true);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r2());
        assertTrue(verdict.r2().contains("key.keyboard.2 press #1"), verdict.r2());
    }

    // One arrival answers one press.

    @Test
    void r1TwoAttackPressesOnOnePlannedTickWithOneArrivalFail() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.ATTACK, LMB, true);
        checks.press(StageChecks.Kind.ATTACK, LMB, true);
        int planned = server + 1;
        tick();
        checks.arrival(StageChecks.Kind.ATTACK, planned);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertFalse(verdict.ok(), "the second attack has no arrival of its own");
    }

    @Test
    void r1TwoAttackPressesOnOnePlannedTickWithTwoArrivalsPass() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.ATTACK, LMB, true);
        checks.press(StageChecks.Kind.ATTACK, LMB, true);
        int planned = server + 1;
        tick();
        checks.arrival(StageChecks.Kind.ATTACK, planned);
        checks.arrival(StageChecks.Kind.ATTACK, planned);
        ticks(GAP);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1ALateArrivalAnswersItsOwnPressAndNotALaterOne() {
        open(StageOptions.DEFAULT);
        attack(1);
        ticks(GAP);
        attack(0);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r1());
        assertTrue(verdict.r1().contains("press #1"), verdict.r1());
    }

    @Test
    void r1ACombinedMovementPacketCarryingBothPressedKeysAnswersBothPresses() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.MOVE, "key.keyboard.w", true, StageChecks.INPUT_FORWARD);
        checks.press(StageChecks.Kind.MOVE, "key.keyboard.a", true, StageChecks.INPUT_LEFT);
        int planned = server + 1;
        tick();
        checks.arrival(StageChecks.Kind.MOVE, planned, StageChecks.INPUT_FORWARD | StageChecks.INPUT_LEFT);
        ticks(GAP);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1AMovementPacketMissingOneOfTwoPressedKeysFailsTheMissingOne() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.MOVE, "key.keyboard.w", true, StageChecks.INPUT_FORWARD);
        checks.press(StageChecks.Kind.MOVE, "key.keyboard.a", true, StageChecks.INPUT_LEFT);
        int planned = server + 1;
        tick();
        checks.arrival(StageChecks.Kind.MOVE, planned, StageChecks.INPUT_FORWARD);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertFalse(verdict.ok());
        assertTrue((verdict.r1() + verdict.r2()).contains("key.keyboard.a press #1"), verdict.failures());
    }

    // The hotbar's packet leaves at the next tick, or at once when an action in the same tick sends it first.

    @Test
    void r1AHotbarPressWithNoActionInItsTickFailsWhenItsPacketComesAtOnce() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.HOTBAR, "key.keyboard.2", true, 1);
        int immediate = server + 1;
        tick();
        checks.arrival(StageChecks.Kind.HOTBAR, immediate, 1);
        ticks(GAP);

        assertNotNull(checks.close(STAGE, client).r1());
    }

    /**
     * A hotbar press for slot 1 and another press made in one client tick. The game sends the slot in that tick or in
     * the next, and the test says which with {@link StageChecks#carriedItemSent}. Returns the server tick the
     * processing client tick starts on.
     */
    private int hotbarAnd(StageChecks.Kind kind, String key) {
        checks.press(StageChecks.Kind.HOTBAR, "key.keyboard.2", true, 1);
        checks.press(kind, key, true);
        int sentOn = server + 1;
        tick();
        return sentOn;
    }

    @Test
    void r1AHotbarPressWhoseSlotTheGameSentInItsOwnTickNeedsThePacketInThatTick() {
        open(StageOptions.DEFAULT);
        int sentOn = hotbarAnd(StageChecks.Kind.USE, "key.mouse.right");
        checks.useRequests(1);
        checks.carriedItemSent(1);
        checks.arrival(StageChecks.Kind.HOTBAR, sentOn, 1);
        checks.arrival(StageChecks.Kind.USE, sentOn);
        ticks(GAP);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1AHotbarPressWhoseSlotTheGameSentInItsOwnTickFailsWhenItsPacketComesOnTheNextTick() {
        open(StageOptions.DEFAULT);
        int sentOn = hotbarAnd(StageChecks.Kind.USE, "key.mouse.right");
        checks.useRequests(1);
        checks.carriedItemSent(1);
        checks.arrival(StageChecks.Kind.USE, sentOn);
        tick();
        checks.arrival(StageChecks.Kind.HOTBAR, sentOn + StageChecks.HOTBAR_DELAY_TICKS, 1);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r1());
        assertTrue(verdict.r1().contains("key.keyboard.2 press #1"), verdict.r1());
        assertTrue(verdict.r1().contains("planned for server tick " + sentOn), verdict.r1());
    }

    @Test
    void r1AHotbarPressWhoseSlotTheGameSentOnTheNextTickNeedsThePacketOnThatTick() {
        open(StageOptions.DEFAULT);
        int sentOn = hotbarAnd(StageChecks.Kind.ATTACK, LMB);
        checks.arrival(StageChecks.Kind.ATTACK, sentOn);
        tick();
        checks.carriedItemSent(1);
        checks.arrival(StageChecks.Kind.HOTBAR, sentOn + StageChecks.HOTBAR_DELAY_TICKS, 1);
        ticks(GAP);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1AnAirAttackInTheSameTickAsAHotbarPressKeepsTheLoneHotbarDelayAndFailsAnImmediatePacket() {
        open(StageOptions.DEFAULT);
        int sentOn = hotbarAnd(StageChecks.Kind.ATTACK, LMB);
        checks.arrival(StageChecks.Kind.ATTACK, sentOn);
        tick();
        checks.carriedItemSent(1);
        checks.arrival(StageChecks.Kind.HOTBAR, sentOn, 1);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r1());
        assertTrue(verdict.r1().contains("key.keyboard.2 press #1"), verdict.r1());
        assertTrue(verdict.r1().contains("planned for server tick " + (sentOn + StageChecks.HOTBAR_DELAY_TICKS)),
                verdict.r1());
    }

    @Test
    void r1AHeldAttackAtABlockThatSentTheSlotInTheSameTickNeedsTheImmediatePacket() {
        open(StageOptions.DEFAULT);
        int sentOn = hotbarAnd(StageChecks.Kind.ATTACK, LMB);
        checks.carriedItemSent(1);
        checks.arrival(StageChecks.Kind.ATTACK, sentOn);
        checks.arrival(StageChecks.Kind.HOTBAR, sentOn, 1);
        ticks(GAP);
        assertTrue(checks.close(STAGE, client).ok());

        checks.abandon();
        open(StageOptions.DEFAULT);
        sentOn = hotbarAnd(StageChecks.Kind.ATTACK, LMB);
        checks.carriedItemSent(1);
        checks.arrival(StageChecks.Kind.ATTACK, sentOn);
        tick();
        checks.arrival(StageChecks.Kind.HOTBAR, sentOn + StageChecks.HOTBAR_DELAY_TICKS, 1);
        ticks(GAP);

        assertNotNull(checks.close(STAGE, client).r1());
    }

    @Test
    void r1AHotbarPressMadeDuringAMiningHoldThatSentTheSlotInItsOwnTickNeedsTheImmediatePacket() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.HOTBAR, "key.keyboard.2", true, 1);
        int sentOn = server + 1;
        tick();
        checks.carriedItemSent(1);
        checks.arrival(StageChecks.Kind.HOTBAR, sentOn, 1);
        ticks(GAP);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1ADropInTheSameTickAsAHotbarPressNeedsThePacketOnTheTickTheSlotWasSent() {
        open(StageOptions.DEFAULT);
        int sentOn = hotbarAnd(StageChecks.Kind.DROP, "key.keyboard.q");
        checks.carriedItemSent(1);
        checks.arrival(StageChecks.Kind.DROP, sentOn);
        tick();
        checks.arrival(StageChecks.Kind.HOTBAR, sentOn + StageChecks.HOTBAR_DELAY_TICKS, 1);
        ticks(GAP);

        assertNotNull(checks.close(STAGE, client).r1());
    }

    @Test
    void r1ASlotSendForAnotherSlotLeavesTheHotbarPressOnItsLoneDelay() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.HOTBAR, "key.keyboard.2", true, 1);
        int sentOn = server + 1;
        tick();
        checks.carriedItemSent(5);
        checks.arrival(StageChecks.Kind.HOTBAR, sentOn, 1);
        ticks(GAP);

        assertNotNull(checks.close(STAGE, client).r1());
    }

    @Test
    void r1ASlotSendTwoTicksAfterThePressStillAnswersItWhenTheGameConsumedItLater() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.HOTBAR, "key.keyboard.1", true, 0);
        tick();
        tick();
        tick();
        checks.carriedItemSent(0);
        checks.arrival(StageChecks.Kind.HOTBAR, server, 0);
        ticks(GAP);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1ASlotSendIsNotGivenToAPressTakenBack() {
        open(StageOptions.DEFAULT);
        int first = checks.press(StageChecks.Kind.HOTBAR, "key.keyboard.1", true, 0);
        int serial = checks.stageSerial();
        checks.press(StageChecks.Kind.HOTBAR, "key.keyboard.1", true, 0);
        tick();
        checks.skipPress(first, serial);
        tick();
        checks.carriedItemSent(0);
        checks.arrival(StageChecks.Kind.HOTBAR, server, 0);
        ticks(GAP);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1ASlotSendBeforeAnyHotbarPressIsIgnored() {
        open(StageOptions.DEFAULT);
        checks.carriedItemSent(1);
        checks.press(StageChecks.Kind.HOTBAR, "key.keyboard.2", true, 1);
        int sentOn = server + 1;
        tick();
        tick();
        checks.arrival(StageChecks.Kind.HOTBAR, sentOn + StageChecks.HOTBAR_DELAY_TICKS, 1);
        ticks(GAP);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1APressMarkedUnsentIsNotJudgedCountedOrAnswered() {
        open(StageOptions.DEFAULT);
        int press = checks.press(StageChecks.Kind.ATTACK, LMB, true, StageChecks.NO_PAYLOAD);
        int serial = checks.stageSerial();
        tick();
        checks.skipPress(press, serial);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertTrue(verdict.ok(), verdict.failures());
        assertEquals(0, verdict.presses());
    }

    @Test
    void r1APressMarkedUnsentLeavesAnotherPressOfTheSameKeyJudged() {
        open(StageOptions.DEFAULT);
        int first = checks.press(StageChecks.Kind.ATTACK, LMB, true, StageChecks.NO_PAYLOAD);
        checks.press(StageChecks.Kind.ATTACK, LMB, true, StageChecks.NO_PAYLOAD);
        int serial = checks.stageSerial();
        tick();
        checks.skipPress(first, serial);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r2(), "the second press still needs its arrival");
        assertTrue(verdict.r2().contains(LMB + " press #2"), verdict.r2());
    }

    @Test
    void r1APressMarkedUnsentIsLeftOutOfACadence() {
        open(StageOptions.DEFAULT);
        checks.cadence(LMB, StageChecks.Kind.ATTACK, GAP);
        attack(0);
        ticks(2);
        int press = checks.press(StageChecks.Kind.ATTACK, LMB, false, StageChecks.NO_PAYLOAD);
        int serial = checks.stageSerial();
        tick();
        checks.skipPress(press, serial);
        ticks(GAP - 4);
        attack(0);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1APressMarkedUnsentIsNotAScriptedPressForTheSkippedServerTickCheck() {
        open(StageOptions.DEFAULT);
        attack(0);
        ticks(2);
        server++;
        tick();
        int press = checks.press(StageChecks.Kind.ATTACK, LMB, true, StageChecks.NO_PAYLOAD);
        int serial = checks.stageSerial();
        tick();
        checks.skipPress(press, serial);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1AMarkFromAnEarlierStageDoesNotSkipAPressOfTheNextOne() {
        open(StageOptions.DEFAULT);
        int press = checks.press(StageChecks.Kind.ATTACK, LMB, true, StageChecks.NO_PAYLOAD);
        int serial = checks.stageSerial();
        tick();
        checks.abandon();
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.ATTACK, LMB, true, StageChecks.NO_PAYLOAD);
        tick();

        checks.skipPress(press, serial);
        ticks(GAP);

        assertNotNull(checks.close(STAGE, client).r2(), "the new stage's press was never answered");
    }

    // One scripted use click makes one group of use requests, and the server handles one packet for each request.

    @Test
    void r1TwoUseClicksInOneTickThatEachSentARequestFailWithOneReceipt() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.USE, "key.mouse.right", true);
        checks.press(StageChecks.Kind.USE, "key.mouse.right", true);
        int sentOn = server + 1;
        tick();
        checks.useRequests(1);
        checks.useRequests(1);
        checks.arrival(StageChecks.Kind.USE, sentOn);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r2(), "the second click has no receipt of its own");
        assertTrue(verdict.r2().contains("key.mouse.right press #2"), verdict.r2());
    }

    @Test
    void r1TwoUseClicksInOneTickThatEachSentARequestPassWithTwoReceipts() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.USE, "key.mouse.right", true);
        checks.press(StageChecks.Kind.USE, "key.mouse.right", true);
        int sentOn = server + 1;
        tick();
        checks.useRequests(1);
        checks.useRequests(1);
        checks.arrival(StageChecks.Kind.USE, sentOn);
        checks.arrival(StageChecks.Kind.USE, sentOn);
        ticks(GAP);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1OneUseClickThatSentTwoRequestsPassesWithTwoReceiptsAsOnePress() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.USE, "key.mouse.right", true);
        int sentOn = server + 1;
        tick();
        checks.useRequests(2);
        checks.arrival(StageChecks.Kind.USE, sentOn);
        checks.arrival(StageChecks.Kind.USE, sentOn);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertTrue(verdict.ok(), verdict.failures());
        assertEquals(1, verdict.presses());
    }

    @Test
    void r1OneUseClickThatSentTwoRequestsFailsWhenOnlyOneReceiptArrived() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.USE, "key.mouse.right", true);
        int sentOn = server + 1;
        tick();
        checks.useRequests(2);
        checks.arrival(StageChecks.Kind.USE, sentOn);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r2());
        assertTrue(verdict.r2().contains("key.mouse.right press #1"), verdict.r2());
    }

    @Test
    void r1TwoUsePressesAnsweredByTheTwoReceiptsOfOneClickFail() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.USE, "key.mouse.right", true);
        checks.press(StageChecks.Kind.USE, "key.mouse.right", true);
        int sentOn = server + 1;
        tick();
        checks.useRequests(2);
        checks.useRequests(0);
        checks.arrival(StageChecks.Kind.USE, sentOn);
        checks.arrival(StageChecks.Kind.USE, sentOn);
        ticks(GAP);

        assertNotNull(checks.close(STAGE, client).r2(), "the second press needs a receipt of its own");
    }

    @Test
    void r1AUseClickWhoseSecondReceiptComesOneTickLateFailsR1() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.USE, "key.mouse.right", true);
        int sentOn = server + 1;
        tick();
        checks.useRequests(2);
        checks.arrival(StageChecks.Kind.USE, sentOn);
        checks.arrival(StageChecks.Kind.USE, sentOn + 1);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r1());
        assertTrue(verdict.r1().contains("reached the server on tick " + (sentOn + 1)), verdict.r1());
    }

    @Test
    void r1AUseClickThatSentNothingStillNeedsOneReceiptAndFailsWithNone() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.USE, "key.mouse.right", true);
        tick();
        checks.useRequests(0);
        ticks(GAP);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r2());
        assertTrue(verdict.r2().contains("key.mouse.right press #1"), verdict.r2());
    }

    @Test
    void r1AUseClickThatSentNothingPassesWithOneReceipt() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.USE, "key.mouse.right", true);
        int sentOn = server + 1;
        tick();
        checks.useRequests(0);
        checks.arrival(StageChecks.Kind.USE, sentOn);
        ticks(GAP);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r1AGroupWithNoScriptedUsePressInItsTickIsIgnored() {
        open(StageOptions.DEFAULT);
        tick();
        checks.useRequests(2);
        checks.arrival(StageChecks.Kind.USE, server + 1);
        checks.press(StageChecks.Kind.USE, "key.mouse.right", true);
        int sentOn = server + 1;
        tick();
        checks.arrival(StageChecks.Kind.USE, sentOn);
        ticks(GAP);

        assertTrue(checks.close(STAGE, client).ok(), "the earlier group belongs to no press");
    }

    @Test
    void r1EachGroupIsGivenToTheNextUsePressWithNoGroupYet() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.USE, "key.mouse.right", true);
        checks.press(StageChecks.Kind.USE, "key.mouse.right", true);
        int sentOn = server + 1;
        tick();
        checks.useRequests(2);
        checks.useRequests(1);
        for (int receipt = 0; receipt < 2; receipt++) {
            checks.arrival(StageChecks.Kind.USE, sentOn);
        }

        ticks(GAP);
        assertNotNull(checks.close(STAGE, client).r2(), "three requests need three receipts");
    }

    @Test
    void r1AHotbarPacketForAnotherSlotDoesNotAnswerThePress() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.HOTBAR, "key.keyboard.2", true, 1);
        int planned = server + 1 + StageChecks.HOTBAR_DELAY_TICKS;
        ticks(StageChecks.HOTBAR_DELAY_TICKS + 1);
        checks.arrival(StageChecks.Kind.HOTBAR, planned, 5);
        ticks(GAP);

        assertFalse(checks.close(STAGE, client).ok());
    }

    @Test
    void anAttackArrivalDoesNotAnswerAMovementPress() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.MOVE, "key.keyboard.w", true);
        int planned = server + 1;
        tick();
        checks.arrival(StageChecks.Kind.ATTACK, planned);
        ticks(GAP);

        assertNotNull(checks.close(STAGE, client).r2());
    }

    @Test
    void anOpenStageCanBeAbandonedWithNoVerdictAndTheNextOneStartsClean() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.MOVE, "key.keyboard.w", true);

        checks.abandon();

        assertFalse(checks.isOpen());
        assertNull(checks.open("next", StageOptions.DEFAULT, client), "no stage is open, so none is cut off");
        assertTrue(checks.close("next", client).ok(), "the abandoned stage's press is not carried over");
    }

    @Test
    void theVerdictCountsTheCheckedPressesSoAPassIsKnownToHaveJudgedSome() {
        open(StageOptions.DEFAULT);
        attackEvery(GAP, 3);
        checks.press(StageChecks.Kind.ATTACK, LMB, false);
        pressOf(StageChecks.Kind.MOVE, "key.keyboard.w", 0);

        assertEquals(4, checks.close(STAGE, client).presses());
    }

    @Test
    void theCurrentCaptionIsTheLatestPushed() {
        assertEquals("", checks.currentCaption());
        checks.caption("Sword", client);

        assertEquals("Sword", checks.currentCaption());
    }

    // R2

    @Test
    void r2AStageThatEndsBeforeItsDeclaredLengthFailsNamingTheRule() {
        open(StageOptions.atLeast(40));
        ticks(10);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r2());
        assertTrue(verdict.r2().startsWith("R2 FAIL stage " + STAGE + ":"), verdict.r2());
        assertTrue(verdict.r2().contains("10 client ticks"), verdict.r2());
        assertTrue(verdict.r2().contains("at least 40"), verdict.r2());
    }

    @Test
    void r2AStageOfItsDeclaredLengthPasses() {
        open(StageOptions.atLeast(40));
        ticks(40);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r2TheLastCaptionNeedsItsTailOnScreenBeforeTheMarker() {
        open(StageOptions.DEFAULT);
        assertNull(checks.caption("Sword | hit 1", client));
        ticks(StageChecks.STAGE_TAIL_TICKS - 1);

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r2());
        assertTrue(verdict.r2().contains("last caption changed " + (StageChecks.STAGE_TAIL_TICKS - 1)
                + " ticks before the end marker"), verdict.r2());
    }

    @Test
    void r2TheLastCaptionWithItsTailOnScreenPasses() {
        open(StageOptions.DEFAULT);
        assertNull(checks.caption("Sword | hit 1", client));
        ticks(StageChecks.STAGE_TAIL_TICKS);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r2AStageEndMarkerWithNoOpenStageFails() {
        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r2());
        assertTrue(verdict.r2().startsWith("R2 FAIL stage " + STAGE + ":"), verdict.r2());
    }

    @Test
    void r2AStageThatStartsInsideAnotherFailsNamingBoth() {
        open(StageOptions.DEFAULT);

        String failure = checks.open("showcase.bow", StageOptions.DEFAULT, client);

        assertNotNull(failure);
        assertTrue(failure.startsWith("R2 FAIL stage showcase.bow:"), failure);
        assertTrue(failure.contains(STAGE), failure);
    }

    @Test
    void r2AnEndMarkerForAnotherStageFails() {
        open(StageOptions.DEFAULT);

        StageChecks.Verdict verdict = checks.close("showcase.bow", client);

        assertNotNull(verdict.r2());
        assertTrue(verdict.r2().contains(STAGE), verdict.r2());
    }

    @Test
    void r2ACheckedPressStillOnItsWayAtTheMarkerFails() {
        open(StageOptions.DEFAULT);
        checks.press(StageChecks.Kind.ATTACK, LMB, true);
        tick();

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNotNull(verdict.r2());
        assertTrue(verdict.r2().contains(LMB + " press #1"), verdict.r2());
        assertTrue(verdict.r2().contains("reached the server"), verdict.r2());
    }

    // R4

    @Test
    void r4ACaptionChangedMidStageFailsNamingTheRuleAndTheCaption() {
        open(StageOptions.DEFAULT);
        assertNull(checks.caption("Sword", client));
        ticks(StageChecks.CAPTION_SETTLE_TICKS + 10);

        String failure = checks.caption("Sword, rule on", client);

        assertNotNull(failure);
        assertTrue(failure.startsWith("R4 FAIL stage " + STAGE + ":"), failure);
        assertTrue(failure.contains("Sword, rule on"), failure);
        assertTrue(checks.close(STAGE, client).r4() != null, "the verdict keeps the failure");
    }

    @Test
    void r4ACaptionPushedInTheFirstTicksOfAStageIsItsOwn() {
        open(StageOptions.DEFAULT);
        ticks(StageChecks.CAPTION_SETTLE_TICKS);

        assertNull(checks.caption("Sword", client));
        ticks(StageChecks.STAGE_TAIL_TICKS);
        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r4ALiveCaptionStageMayChangeItsCaptionAnyTime() {
        open(StageOptions.DEFAULT.withLiveCaption());
        for (int hit = 0; hit < PRESSES; hit++) {
            ticks(GAP);
            assertNull(checks.caption("Sword, hit " + hit, client));
        }
        ticks(StageChecks.STAGE_TAIL_TICKS);

        assertTrue(checks.close(STAGE, client).ok());
    }

    @Test
    void r4TheSameCaptionPushedAgainIsNotAChange() {
        open(StageOptions.DEFAULT);
        assertNull(checks.caption("Sword", client));
        ticks(StageChecks.CAPTION_SETTLE_TICKS + 10);

        assertNull(checks.caption("Sword", client));
    }

    @Test
    void r4ACaptionPushedBetweenStagesIsABoundary() {
        assertNull(checks.caption("Next scene", client));
        open(StageOptions.DEFAULT);
        ticks(StageChecks.STAGE_TAIL_TICKS);

        assertTrue(checks.close(STAGE, client).ok());
    }

    // The caption record

    @Test
    void aCaptionInTheSettleWindowOpensTheStageAndALaterOneDoesNot() {
        assertNull(checks.stageOpenedByCaption(client), "no stage is open");
        open(StageOptions.DEFAULT);

        assertEquals(STAGE, checks.stageOpenedByCaption(client));
        ticks(StageChecks.CAPTION_SETTLE_TICKS);
        assertEquals(STAGE, checks.stageOpenedByCaption(client), "the last tick of the window still opens it");
        tick();
        assertNull(checks.stageOpenedByCaption(client));
    }

    @Test
    void aClosedStageIsOpenedByNoCaption() {
        open(StageOptions.DEFAULT);
        ticks(StageChecks.STAGE_TAIL_TICKS);
        checks.close(STAGE, client);

        assertNull(checks.stageOpenedByCaption(client));
    }

    // R6: the film profile

    @Test
    void aStageThatDriftedASettingFailsR6AtItsEndNamingTheSettingTheValueAndTheProfile() {
        checks.beginProfile(FilmProfileTestValues.launched());
        open(StageOptions.DEFAULT);
        long[] observed = FilmProfileTestValues.launched();
        observed[FilmProfile.FOV.ordinal()] = FilmProfileTestValues.DRIFTED_FOV;
        assertEquals(1L << FilmProfile.FOV.ordinal(), checks.checkProfile(observed));

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertEquals("R6 FAIL stage " + STAGE + ": fov was 30, the film profile holds 70 (opt out with"
                + " ClientGameTestStages.allowSetting(context, \"fov\", reason))", verdict.r6());
        assertFalse(verdict.ok());
        assertTrue(verdict.failures().contains("R6 FAIL stage " + STAGE));
        assertNull(verdict.r1());
    }

    @Test
    void aStageThatKeptTheProfilePassesR6() {
        checks.beginProfile(FilmProfileTestValues.launched());
        open(StageOptions.DEFAULT);
        assertEquals(0, checks.checkProfile(FilmProfileTestValues.launched()));

        StageChecks.Verdict verdict = checks.close(STAGE, client);

        assertNull(verdict.r6());
        assertTrue(verdict.ok());
    }

    @Test
    void aSettingTheStageOptedOutOfDoesNotFailR6() {
        checks.beginProfile(FilmProfileTestValues.launched());
        open(StageOptions.DEFAULT);
        checks.allowSetting(FilmProfile.FOV, false);
        long[] observed = FilmProfileTestValues.launched();
        observed[FilmProfile.FOV.ordinal()] = FilmProfileTestValues.DRIFTED_FOV;
        assertEquals(0, checks.checkProfile(observed));

        assertNull(checks.close(STAGE, client).r6());
    }

    @Test
    void aMismatchedEndMarkerClosesTheProfileStageAndKeepsItsDrift() {
        checks.beginProfile(FilmProfileTestValues.launched());
        open(StageOptions.DEFAULT);
        checks.allowSetting(FilmProfile.RENDER_DISTANCE, false);
        long[] observed = FilmProfileTestValues.launched();
        observed[FilmProfile.FOV.ordinal()] = FilmProfileTestValues.DRIFTED_FOV;
        checks.checkProfile(observed);

        StageChecks.Verdict verdict = checks.close("showcase.bow", client);

        assertNotNull(verdict.r6());
        assertTrue(verdict.r6().contains("R6 FAIL stage " + STAGE + ": fov was 30"), verdict.r6());
        assertFalse(checks.isOpen());
        assertThrows(IllegalStateException.class, () -> checks.allowSetting(FilmProfile.FOV, false));
    }

    @Test
    void anOptOutForAStageNeedsAnOpenStageAndAnOptOutForTheTakeDoesNot() {
        checks.beginProfile(FilmProfileTestValues.launched());

        assertThrows(IllegalStateException.class,
                () -> checks.allowSetting(FilmProfile.FOV, false));
        checks.allowSetting(FilmProfile.CAMERA_TYPE, true);
    }

    // The per-tick path

    @Test
    void aSteadyStateTickAllocatesNothing() {
        StageChecks steady = new StageChecks();
        StageOptions live = StageOptions.DEFAULT.withLiveCaption();
        int[] state = new int[2];
        Runnable step = () -> {
            int index = state[1]++;
            if (index % STAGE_LENGTH_TICKS == 0) {
                steady.abandon();
                assertNull(steady.open(STAGE, live, state[0]));
                steady.cadence(LMB, StageChecks.Kind.ATTACK, 1);
            }
            state[0] = drive(steady, state[0], index);
        };

        AllocationProbe.assertAllocatesNothing("the runtime rules over a stage of ticks", step);
    }

    /** Short enough that a stage never fills {@link StageChecks#MAX_PRESSES}, which would stop the presses it measures. */
    private static final int STAGE_LENGTH_TICKS = 256;
    private static final String[] CAPTIONS = {"Sword, hit 1", "Sword, hit 2"};
    private static final int PRESS_EVERY = 16;

    private static int drive(StageChecks target, int tick, int index) {
        tick++;
        target.pairTick(tick, tick, false);
        if (index % PRESS_EVERY == 1) {
            target.useRequests(2);
        }
        if (index % PRESS_EVERY == 2) {
            target.skipPress(0, target.stageSerial());
        }
        if (index % PRESS_EVERY == 0) {
            target.press(StageChecks.Kind.ATTACK, LMB, true);
            target.arrival(StageChecks.Kind.ATTACK, tick + 1);
            target.press(StageChecks.Kind.USE, "key.mouse.right", true);
            target.caption(CAPTIONS[index / PRESS_EVERY % CAPTIONS.length], tick);
        }
        return tick;
    }
}
