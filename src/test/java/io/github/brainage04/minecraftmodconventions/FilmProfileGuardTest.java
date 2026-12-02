package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import java.lang.management.ManagementFactory;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The drift and opt-out state machine behind R6, fed the values a client would read. */
class FilmProfileGuardTest {
    private static final String STAGE = "showcase.long-drop";
    private static final long FOV_BIT = 1L << FilmProfile.FOV.ordinal();
    private static final int WARM_UP = 1_000;
    private static final int MEASURED = 3_000;

    private final FilmProfileGuard guard = new FilmProfileGuard();
    private final long[] client = FilmProfileTestValues.launched();

    private void begin() {
        assertEquals(0, guard.begin(client.clone()));
    }

    private void setFov(long value) {
        client[FilmProfile.FOV.ordinal()] = value;
    }

    private static String drift(String stage, String name, String seen, String held) {
        return "R6 FAIL stage " + stage + ": " + name + " was " + seen + ", the film profile holds " + held
                + " (opt out with ClientGameTestStages.allowSetting(context, \"" + name + "\", reason))";
    }

    @Test
    void aSettingHeldFromLaunchTakesTheLaunchValueAndAFixedOneItsOwn() {
        begin();

        assertEquals(FilmProfileTestValues.LAUNCH_GUI_SCALE, guard.held(FilmProfile.GUI_SCALE.ordinal()));
        assertEquals(70, guard.held(FilmProfile.FOV.ordinal()));
    }

    @Test
    void aFixedSettingThatDiffersAtLaunchIsWrittenAtOnceAndNamedInTheMask() {
        setFov(FilmProfileTestValues.DRIFTED_FOV);

        assertEquals(FOV_BIT, guard.begin(client.clone()));
        guard.openStage();
        client[FilmProfile.FOV.ordinal()] = 70;

        assertEquals(0, guard.check(client, true));
        assertNull(guard.closeStage(STAGE));
    }

    @Test
    void aSettingThatDriftsInAStageIsPutBackAndTheStageEndNamesItWithTheValueSeen() {
        begin();
        guard.openStage();
        setFov(FilmProfileTestValues.DRIFTED_FOV);

        assertEquals(FOV_BIT, guard.check(client, true));

        assertEquals(drift(STAGE, "fov", "30", "70"), guard.closeStage(STAGE));
    }

    @Test
    void aDriftIsReportedOncePerStageWithTheFirstValueSeenAndPutBackEveryTick() {
        begin();
        guard.openStage();
        setFov(FilmProfileTestValues.DRIFTED_FOV);
        assertEquals(FOV_BIT, guard.check(client, true));
        setFov(FilmProfileTestValues.DRIFTED_FOV_AGAIN);
        assertEquals(FOV_BIT, guard.check(client, true));

        assertEquals(drift(STAGE, "fov", "30", "70"), guard.closeStage(STAGE));

        guard.openStage();
        assertNull(guard.closeStage(STAGE), "the next stage starts clean");
    }

    @Test
    void severalDriftedSettingsAreEachNamedOnALineOfTheirOwn() {
        begin();
        guard.openStage();
        setFov(FilmProfileTestValues.DRIFTED_FOV);
        client[FilmProfile.BOB_VIEW.ordinal()] = 1;
        guard.check(client, true);

        String failure = guard.closeStage(STAGE);

        assertEquals(drift(STAGE, "fov", "30", "70") + "\n" + drift(STAGE, "bobView", "true", "false"), failure);
    }

    @Test
    void aSettingHeldFromLaunchDriftsFromTheLaunchValue() {
        begin();
        guard.openStage();
        client[FilmProfile.RENDER_DISTANCE.ordinal()] = 4;

        assertEquals(1L << FilmProfile.RENDER_DISTANCE.ordinal(), guard.check(client, true));
        assertEquals(drift(STAGE, "renderDistance", "4", "12"), guard.closeStage(STAGE));
    }

    @Test
    void anOptedOutSettingIsNotReportedNorPutBackWhileTheStageRuns() {
        begin();
        guard.openStage();
        guard.allow(FilmProfile.FOV, false);
        setFov(FilmProfileTestValues.DRIFTED_FOV);

        assertEquals(0, guard.check(client, true));

        assertNull(guard.closeStage(STAGE));
    }

    @Test
    void anOptedOutSettingIsPutBackAtTheStageEndWithNoViolation() {
        begin();
        guard.openStage();
        guard.allow(FilmProfile.FOV, false);
        setFov(FilmProfileTestValues.DRIFTED_FOV);
        guard.check(client, true);
        assertNull(guard.closeStage(STAGE));

        assertEquals(FOV_BIT, guard.check(client, false), "the next tick puts it back");
        client[FilmProfile.FOV.ordinal()] = 70;
        assertEquals(0, guard.check(client, false));
        assertNull(guard.outsideFailure(), "the put-back is silent");
    }

    @Test
    void theOptOutEndsWithTheStageSoALaterDriftIsReportedAgain() {
        begin();
        guard.openStage();
        guard.allow(FilmProfile.FOV, false);
        assertNull(guard.closeStage(STAGE));
        guard.check(client, false);
        guard.openStage();
        setFov(FilmProfileTestValues.DRIFTED_FOV);

        assertEquals(FOV_BIT, guard.check(client, true));
        assertEquals(drift(STAGE, "fov", "30", "70"), guard.closeStage(STAGE));
    }

    @Test
    void anOptOutForTheTakeSurvivesEveryStageAndIsNeverPutBack() {
        begin();
        guard.allow(FilmProfile.CAMERA_TYPE, true);
        client[FilmProfile.CAMERA_TYPE.ordinal()] = 1;
        for (int stage = 0; stage < 2; stage++) {
            guard.openStage();
            assertEquals(0, guard.check(client, true));
            assertNull(guard.closeStage(STAGE));
        }
        assertEquals(0, guard.check(client, false));
        assertNull(guard.outsideFailure());
    }

    @Test
    void aDriftWhileNoStageIsOpenIsPutBackAndFailsTheTakeAtItsEnd() {
        begin();
        setFov(FilmProfileTestValues.DRIFTED_FOV);

        assertEquals(FOV_BIT, guard.check(client, false));

        assertEquals("R6 FAIL outside any stage: fov was 30, the film profile holds 70 (opt out for the whole take with"
                + " ClientGameTestStages.allowSettingForTake(context, \"fov\", reason))", guard.outsideFailure());
    }

    @Test
    void aSettingAtItsProfileValueReportsNothing() {
        begin();
        guard.openStage();

        assertEquals(0, guard.check(client, true));

        assertNull(guard.closeStage(STAGE));
        assertNull(guard.outsideFailure());
    }

    @Test
    void aRestoreBatchThatPutsBackRenderDistanceOrParticlesNeedsABroadcast() {
        begin();
        guard.openStage();
        client[FilmProfile.RENDER_DISTANCE.ordinal()] = 4;
        assertTrue(FilmProfile.sentToServer(guard.check(client, true)));
        client[FilmProfile.RENDER_DISTANCE.ordinal()] = FilmProfileTestValues.LAUNCH_RENDER_DISTANCE;
        client[FilmProfile.PARTICLES.ordinal()] = 2;
        assertTrue(FilmProfile.sentToServer(guard.check(client, true)));
    }

    @Test
    void aRestoreBatchOfSettingsTheServerNeverSeesNeedsNoBroadcast() {
        begin();
        guard.openStage();
        setFov(FilmProfileTestValues.DRIFTED_FOV);
        client[FilmProfile.GUI_SCALE.ordinal()] = 2;
        client[FilmProfile.CAMERA_TYPE.ordinal()] = 1;

        assertFalse(FilmProfile.sentToServer(guard.check(client, true)));
    }

    @Test
    void aStageAfterAnOptedOutOneReportsItsFirstUnauthorizedChange() {
        begin();
        guard.openStage();
        guard.allow(FilmProfile.FOV, false);
        assertNull(guard.closeStage("a"));
        guard.openStage();
        setFov(FilmProfileTestValues.DRIFTED_FOV);

        assertEquals(FOV_BIT, guard.check(client, true));
        assertEquals(drift("b", "fov", "30", "70"), guard.closeStage("b"));
    }

    @Test
    void aValueAnEndedStageLeftOutstandingIsPutBackQuietlyEvenWhenTheNextStageOpensFirst() {
        begin();
        guard.openStage();
        guard.allow(FilmProfile.FOV, false);
        setFov(FilmProfileTestValues.DRIFTED_FOV);
        assertEquals(0, guard.check(client, true));
        assertNull(guard.closeStage("a"));
        guard.openStage();

        assertEquals(FOV_BIT, guard.check(client, true), "the leftover is put back");
        assertNull(guard.closeStage("b"), "the next stage did not change it");
    }

    @Test
    void aValueOtherThanTheOneTheEndedStageLeftIsANewUnauthorizedChange() {
        begin();
        guard.openStage();
        guard.allow(FilmProfile.FOV, false);
        setFov(FilmProfileTestValues.DRIFTED_FOV);
        guard.check(client, true);
        assertNull(guard.closeStage("a"));
        guard.openStage();
        setFov(FilmProfileTestValues.DRIFTED_FOV_AGAIN);

        assertEquals(FOV_BIT, guard.check(client, true));
        assertEquals(drift("b", "fov", "31", "70"), guard.closeStage("b"));
    }

    @Test
    void theLeftoverIsForgivenOnceAndAChangeToItAgainIsReported() {
        begin();
        guard.openStage();
        guard.allow(FilmProfile.FOV, false);
        setFov(FilmProfileTestValues.DRIFTED_FOV);
        guard.check(client, true);
        assertNull(guard.closeStage("a"));
        guard.openStage();
        guard.check(client, true);
        setFov(70);
        guard.check(client, true);
        setFov(FilmProfileTestValues.DRIFTED_FOV);

        assertEquals(FOV_BIT, guard.check(client, true));
        assertEquals(drift("b", "fov", "30", "70"), guard.closeStage("b"));
    }

    @Test
    void theComparisonOnAClientTickAllocatesNothing() {
        begin();
        guard.openStage();
        guard.allow(FilmProfile.CAMERA_TYPE, false);
        client[FilmProfile.CAMERA_TYPE.ordinal()] = 1;
        for (int index = 0; index < WARM_UP; index++) {
            assertEquals(0, guard.check(client, true));
        }
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long thread = Thread.currentThread().threadId();
        long baseline = threads.getThreadAllocatedBytes(thread);
        baseline = threads.getThreadAllocatedBytes(thread) - baseline;
        long before = threads.getThreadAllocatedBytes(thread);
        for (int index = 0; index < MEASURED; index++) {
            guard.check(client, true);
        }
        long allocated = threads.getThreadAllocatedBytes(thread) - before - baseline;

        assertEquals(0L, allocated, "bytes allocated by the comparison over a stage of ticks");
        assertNull(guard.closeStage(STAGE));
    }
}
