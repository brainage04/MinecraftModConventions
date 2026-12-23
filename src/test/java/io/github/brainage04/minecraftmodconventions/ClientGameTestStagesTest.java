package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import net.minecraft.SharedConstants;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientGameTestStagesTest {
    private static final long MILLIS = 1_794_398_400_000L;

    @Test
    void theMarkerLineIsWhatTheTrimScriptsParse() {
        // scripts/trim_stages.py matches "STAGE_START (\d+) (\S+)" and "STAGE_END (\d+) (\S+)".
        assertEquals(
                "STAGE_START " + MILLIS + " iceskates.spawn",
                ClientGameTestStages.markerLine("STAGE_START", MILLIS, "iceskates.spawn"));
        assertEquals(
                "STAGE_END " + MILLIS + " telekinesis.tree",
                ClientGameTestStages.markerLine("STAGE_END", MILLIS, "telekinesis.tree"));
    }

    @Test
    void markStagePrintsOneLineWithTheCurrentTime() {
        String printed = capture(() -> ClientGameTestStages.markStage("iceskates.spawn"));

        assertTrue(
                printed.matches("STAGE_START \\d{13} iceskates\\.spawn\\R"),
                "unexpected stage marker: " + printed);
    }

    @Test
    void endStagePrintsOneLineWithTheCurrentTime() {
        String printed = capture(() -> ClientGameTestStages.endStage("iceskates.spawn"));

        assertTrue(
                printed.matches("STAGE_END \\d{13} iceskates\\.spawn\\R"),
                "unexpected stage marker: " + printed);
    }

    @AfterEach
    void clearCaption() {
        ClientGameTestRecordingHud.clear();
        RuntimeChecks.reset();
    }

    private static void ticks(int count) {
        for (int tick = 0; tick < count; tick++) {
            RuntimeChecks.startClientTick();
        }
    }

    @Test
    void endStageHoldsAStepWithNoTextForTheBaseThenTheSceneForItsTicks() {
        RecordingTestContext context = new RecordingTestContext();

        ClientGameTestStages.endStage(context, "iceskates.spawn", 6);

        assertEquals(List.of(StepPacing.holdTicks(0) - ClientGameTestStages.TRAIL_TICKS, 6), context.waits());
    }

    @Test
    void endStageWithoutTicksHoldsAStepByItsTwoCaptionLinesThenLeavesTheTrail() {
        RecordingTestContext context = new RecordingTestContext();
        ClientGameTestRecordingHud.showStep("iceskates.spawn", "Rule on: the bed explodes", "Drops go to your inventory");

        ClientGameTestStages.endStage(context, "iceskates.spawn");

        assertEquals(List.of(StepPacing.holdTicks(2) - ClientGameTestStages.TRAIL_TICKS,
                ClientGameTestStages.TRAIL_TICKS), context.waits());
        assertEquals(10, StepPacing.holdTicks(2));
    }

    @Test
    void aCaptionWithNoSubtitleIsOneBlock() {
        RecordingTestContext context = new RecordingTestContext();
        ClientGameTestRecordingHud.showStep("iceskates.spawn", "Rule on: the bed explodes", "");

        ClientGameTestStages.endStage(context, "iceskates.spawn");

        assertEquals(List.of(StepPacing.holdTicks(1) - ClientGameTestStages.TRAIL_TICKS,
                ClientGameTestStages.TRAIL_TICKS), context.waits());
    }

    @Test
    void aStepHoldIsTheFullRuleForTextThatJustAppearedWhenTheExplicitHoldIsShorter() {
        assertEquals(StepPacing.holdTicks(5), ClientGameTestStages.stepHoldTicks(2, 0, 3, 0, 0));
        assertEquals(15, ClientGameTestStages.stepHoldTicks(2, 0, 3, 0, 15));
    }

    @Test
    void aStepHoldKeepsAnExplicitHoldLongerThanTheRule() {
        assertEquals(100, ClientGameTestStages.stepHoldTicks(2, 0, 3, 0, 100));
        assertEquals(60, ClientGameTestStages.stepHoldTicks(2, 0, 3, 0, 60));
        assertEquals(7, ClientGameTestStages.stepHoldTicks(2, 100, 0, StepPacing.NO_TEXT, 7));
    }

    @Test
    void aStepHoldIsWhatIsLeftOfTheRuleSinceTheCaptionAppeared() {
        assertEquals(0, ClientGameTestStages.stepHoldTicks(2, 12, 0, StepPacing.NO_TEXT, 0));
        assertEquals(0, ClientGameTestStages.stepHoldTicks(2, 30, 0, StepPacing.NO_TEXT, 0));
    }

    @Test
    void aChatLineThatJustArrivedHoldsEveryBlockMinusItsAgeOverAnOldCaption() {
        assertEquals(5, ClientGameTestStages.stepHoldTicks(2, 100, 3, 5, 0));
    }

    @Test
    void endStageHoldsOnlyWhatIsLeftOfTheRuleSinceTheCaptionAppeared() {
        RecordingTestContext context = new RecordingTestContext();
        ClientGameTestRecordingHud.showStep("iceskates.spawn", "Rule on: the bed explodes", "Drops go to your inventory");
        ticks(5);

        ClientGameTestStages.endStage(context, "iceskates.spawn");

        assertEquals(List.of(StepPacing.holdTicks(2) - 5 - ClientGameTestStages.TRAIL_TICKS,
                ClientGameTestStages.TRAIL_TICKS), context.waits());
    }

    @Test
    void endStageAfterACaptionHasBeenUpTheWholeRuleAsksForNoHold() {
        RecordingTestContext context = new RecordingTestContext();
        ClientGameTestRecordingHud.showStep("iceskates.spawn", "Rule on: the bed explodes", "Drops go to your inventory");
        ticks(StepPacing.holdTicks(2));

        ClientGameTestStages.endStage(context, "iceskates.spawn");

        assertEquals(List.of(ClientGameTestStages.TRAIL_TICKS), context.waits());
    }

    @Test
    void endStageWithAnOldCaptionKeepsItsOwnAfterWaitAndHoldsNothing() {
        RecordingTestContext context = new RecordingTestContext();
        ClientGameTestRecordingHud.showStep("iceskates.spawn", "Rule on: the bed explodes", "");
        ticks(100);

        ClientGameTestStages.endStage(context, "iceskates.spawn", 6);

        assertEquals(List.of(6), context.waits());
    }

    @Test
    void theWaitAfterTheEndMarkerCoversTheFlipbooksStageTailAndTheTrimTrail() throws IOException {
        // scripts/flipbook.py fails R2 for a stage whose end marker and STAGE_TAIL_MS are not both in the video,
        // and scripts/trim_stages.py keeps TRAIL seconds after the marker.
        int tailMillis = Integer.parseInt(scriptConstant("flipbook.py", "STAGE_TAIL_MS", "\\d+"));
        double trailMillis = Double.parseDouble(scriptConstant("trim_stages.py", "TRAIL", "[0-9.]+")) * 1000;
        RecordingTestContext context = new RecordingTestContext();

        ClientGameTestStages.endStage(context, "iceskates.spawn");

        int afterMarker = context.waits().getLast();
        long afterMarkerMillis = (long) afterMarker * SharedConstants.MILLIS_PER_TICK;
        assertTrue(afterMarkerMillis >= tailMillis, afterMarker + " ticks are " + afterMarkerMillis
                + " ms, under the flipbook's " + tailMillis + " ms stage tail");
        assertTrue(afterMarkerMillis >= trailMillis, afterMarkerMillis + " ms are under the cut's " + trailMillis
                + " ms trail");
    }

    private static String scriptConstant(String script, String name, String valuePattern) throws IOException {
        String source = Files.readString(Path.of("scripts", script));
        Matcher match = Pattern.compile("^" + name + " = (" + valuePattern + ")$", Pattern.MULTILINE).matcher(source);
        assertTrue(match.find(), script + " has no top-level " + name);
        return match.group(1);
    }

    @Test
    void aStageIdIsOneNonBlankToken() {
        // The trim scripts split the marker line on spaces, so a spaced id would lose its tail.
        assertThrows(
                IllegalArgumentException.class,
                () -> ClientGameTestStages.markerLine("STAGE_START", MILLIS, "ice skates"));
        assertThrows(
                IllegalArgumentException.class,
                () -> ClientGameTestStages.markerLine("STAGE_START", MILLIS, "  "));
        assertThrows(
                IllegalArgumentException.class,
                () -> ClientGameTestStages.markerLine("STAGE_START", MILLIS, "ice\nskates"));
    }

    @Test
    void aStageIdIsTrimmedButKeptWhole() {
        assertEquals(
                "STAGE_START " + MILLIS + " iceskates.spawn",
                ClientGameTestStages.markerLine("STAGE_START", MILLIS, "  iceskates.spawn  "));
    }

    @Test
    void aNegativeHoldIsRejected() {
        RecordingTestContext context = new RecordingTestContext();

        assertThrows(
                IllegalArgumentException.class,
                () -> ClientGameTestStages.endStage(context, "iceskates.spawn", -1));
    }

    @Test
    void holdWaitsItsTicks() {
        RecordingTestContext context = new RecordingTestContext();

        ClientGameTestStages.hold(context, 12);

        assertEquals(12, context.waitedTicks());
    }

    @Test
    void aHoldThatTheFilmTimesItselfRunsItsOwnStillAndNoWaitOfItsOwn() {
        int[] ran = {0};

        ClientGameTestStages.hold(() -> ran[0]++);

        assertEquals(1, ran[0]);
    }

    @Test
    void aHoldWhoseStillFailsRethrowsTheFailure() {
        IllegalStateException failure = assertThrows(IllegalStateException.class,
                () -> ClientGameTestStages.hold(() -> {
                    throw new IllegalStateException("still failed");
                }));

        assertEquals("still failed", failure.getMessage());
    }

    @Test
    void aHoldOfNoTicksIsRejected() {
        RecordingTestContext context = new RecordingTestContext();

        assertThrows(IllegalArgumentException.class, () -> ClientGameTestStages.hold(context, 0));
        assertThrows(IllegalArgumentException.class, () -> ClientGameTestStages.hold(context, -1));
    }

    @Test
    void holdEndOfScenarioWaitsHalfASecond() {
        RecordingTestContext context = new RecordingTestContext();

        ClientGameTestStages.holdEndOfScenario(context);

        assertEquals(ShowcaseStandard.END_OF_SCENARIO_FILLER_TICKS, context.waitedTicks());
        assertEquals(SharedConstants.TICKS_PER_SECOND / 2, ClientGameTestStages.END_OF_SCENARIO_FILLER_TICKS);
    }

    @Test
    void endScenarioHoldsAtLeastOneSecondBeforeEndingAndKeepsTheTrail() {
        RecordingTestContext context = new RecordingTestContext();
        ClientGameTestRecordingHud.showStep("magic_carpet.tiers", "Three carpet tiers", "");
        ticks(100);

        ClientGameTestStages.endScenario(context, "magic_carpet.tiers");

        assertEquals(
                List.of(ShowcaseStandard.END_OF_SCENARIO_FILLER_TICKS - ClientGameTestStages.TRAIL_TICKS,
                        ClientGameTestStages.TRAIL_TICKS),
                context.waits());
    }

    @Test
    void endScenarioDoesNotAddReadingTimeWhenCaptionJustAppeared() {
        RecordingTestContext context = new RecordingTestContext();
        ClientGameTestRecordingHud.showStep("magic_carpet.tiers", "Three carpet tiers", "Side by side");

        ClientGameTestStages.endScenario(context, "magic_carpet.tiers");

        assertEquals(List.of(StepPacing.holdTicks(2) - ClientGameTestStages.TRAIL_TICKS,
                ClientGameTestStages.TRAIL_TICKS), context.waits());
    }

    @Test
    void aStageEndedByTheMarkerBeforeItsDeclaredLengthFailsTheTakeNamingR2() {
        RuntimeChecks.reset();
        RuntimeChecks.beginFilm();
        try {
            capture(() -> ClientGameTestStages.markStage("iceskates.spawn", StageOptions.atLeast(40)));

            AssertionError failure = assertThrows(AssertionError.class, () -> capture(() -> ClientGameTestStages.endStage("iceskates.spawn")));

            assertTrue(failure.getMessage().startsWith("R2 FAIL stage iceskates.spawn:"), failure.getMessage());
        } finally {
            RuntimeChecks.reset();
        }
    }

    @Test
    void aMarkerPairKeepsItsPrintedLinesWhateverTheRulesSay() {
        RuntimeChecks.reset();
        RuntimeChecks.beginFilm();
        try {
            String printed = capture(() -> {
                ClientGameTestStages.markStage("iceskates.spawn");
                ClientGameTestStages.endStage("iceskates.spawn");
            });

            String markers = printed.lines().filter(line -> line.startsWith("STAGE_")).collect(java.util.stream.Collectors.joining("\n", "", "\n"));
            assertTrue(markers.matches("STAGE_START \\d{13} iceskates\\.spawn\\RSTAGE_END \\d{13} iceskates\\.spawn\\R"), printed);
            assertTrue(printed.contains("[RUNTIME_CHECKS] stage=iceskates.spawn R1=pass"), printed);
        } finally {
            RuntimeChecks.reset();
        }
    }

    private static String capture(Runnable marker) {
        PrintStream original = System.out;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
        try {
            marker.run();
        } finally {
            System.setOut(original);
        }
        return out.toString(StandardCharsets.UTF_8);
    }
}
