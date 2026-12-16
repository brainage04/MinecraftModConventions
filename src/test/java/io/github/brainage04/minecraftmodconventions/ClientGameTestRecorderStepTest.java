package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientGameTestRecorderStepTest {
    @AfterEach
    void clearCaption() {
        ClientGameTestRecordingHud.clear();
    }

    @Test
    void showStepAndHoldShowsTheStepAndRaisesAShortHoldToTheRuleForItsTwoCaptionLines() {
        RecordingTestContext context = new RecordingTestContext();

        String printed = capture(() -> ClientGameTestRecorder.showStepAndHold(
                context, "simpletpa.request", "Teleport request", "You ask Friend", 15));

        assertTrue(
                printed.startsWith("[CLIENT_GAMETEST_RECORDER] simpletpa.request | Teleport request | You ask Friend"),
                printed);
        assertEquals(List.of(StepPacing.holdTicks(2)), context.waits());
    }

    @Test
    void showStepAndHoldKeepsAHoldLongerThanTheRule() {
        RecordingTestContext context = new RecordingTestContext();
        int longer = StepPacing.holdTicks(2) + 1;

        capture(() -> ClientGameTestRecorder.showStepAndHold(
                context, "simpletpa.request", "Teleport request", "You ask Friend", longer));

        assertEquals(List.of(longer), context.waits());
    }

    @Test
    void showStepAndHoldWithNoTicksStillHoldsTheRule() {
        RecordingTestContext context = new RecordingTestContext();

        capture(() -> ClientGameTestRecorder.showStepAndHold(
                context, "simpletpa.request", "Teleport request", "", 0));

        assertEquals(List.of(StepPacing.holdTicks(1)), context.waits());
    }

    @Test
    void aNegativeHoldIsRejected() {
        RecordingTestContext context = new RecordingTestContext();

        assertThrows(
                IllegalArgumentException.class,
                () -> ClientGameTestRecorder.showStepAndHold(context, "id", "title", "subtitle", -1));
        assertEquals(List.of(), context.waits());
    }

    @Test
    void aCaptionThatSaysWhatChangedIsRejectedBeforeItShows() {
        RecordingTestContext context = new RecordingTestContext();

        String printed = capture(() -> {
            IllegalArgumentException title = assertThrows(IllegalArgumentException.class, () ->
                    ClientGameTestRecorder.showStep(context, "id", "The 10 tick wind-up is gone", ""));
            assertTrue(title.getMessage().contains("\"is gone\""), title.getMessage());
            assertThrows(IllegalArgumentException.class, () ->
                    ClientGameTestRecorder.showStep(context, "id", "Fast damage", "Cooldowns no longer apply"));
            assertThrows(IllegalArgumentException.class, () ->
                    ClientGameTestRecordingHud.showStep("id", "The limit was removed", ""));
        });

        assertEquals("", printed);
    }

    @Test
    void aCaptionThatDescribesTheModShows() {
        RecordingTestContext context = new RecordingTestContext();

        String printed = capture(() -> ClientGameTestRecorder.showStep(
                context, "id", "Rule on: the bed explodes", "Drops go to your inventory instead of the ground"));

        assertTrue(printed.contains("Rule on: the bed explodes"), printed);
    }

    @Test
    void twoStepsInQuickSuccessionOutsideAFilmAreNotChecked() {
        RuntimeChecks.reset();

        ClientGameTestRecordingHud.showStep("a", "First step", "");
        ClientGameTestRecordingHud.showStep("b", "Second step", "");

        assertFalse(RuntimeChecks.isStageOpen());
    }

    @Test
    void twoStepsInQuickSuccessionInsideAFilmFailTheFirstSpanNamingR2() {
        RuntimeChecks.reset();
        RuntimeChecks.beginFilm();
        try {
            ClientGameTestRecordingHud.showStep("a", "First step", "");

            AssertionError failure = assertThrows(AssertionError.class,
                    () -> ClientGameTestRecordingHud.showStep("b", "Second step", ""));

            assertTrue(failure.getMessage().startsWith("R2 FAIL stage a:"), failure.getMessage());
        } finally {
            RuntimeChecks.reset();
        }
    }

    @Test
    void aRepeatStartKeepsTheTakesChecksAndOptOuts() {
        RuntimeChecks.reset();
        System.setProperty(GameTestRecorderEnvironment.FILM_PROPERTY, "true");
        try {
            ClientGameTestRecorder.prepareRecording(null);
            RuntimeChecks.holdSettings(FilmProfileTestValues.launched());
            RuntimeChecks.allowSetting(FilmProfile.CAMERA_TYPE, "the film is shot in third person", true);
            long[] client = FilmProfileTestValues.launched();
            client[FilmProfile.CAMERA_TYPE.ordinal()] = 1;
            assertEquals(0, RuntimeChecks.observeSettings(client));
            ClientGameTestRecordingHud.showStep("a", "First step", "");

            ClientGameTestRecorder.prepareRecording(null);
            assertEquals(0, RuntimeChecks.holdSettings(client));

            AssertionError failure = assertThrows(AssertionError.class,
                    () -> ClientGameTestRecordingHud.showStep("b", "Second step", ""));
            assertTrue(failure.getMessage().startsWith("R2 FAIL stage a:"), failure.getMessage());
            assertEquals(0, RuntimeChecks.observeSettings(client));
        } finally {
            System.clearProperty(GameTestRecorderEnvironment.FILM_PROPERTY);
            RuntimeChecks.reset();
        }
    }

    @Test
    void aPlainClientTestThatStartsARecordingIsNotChecked() {
        RuntimeChecks.reset();
        ClientGameTestRecorder.prepareRecording(null);
        try {
            ClientGameTestRecordingHud.showStep("a", "First step", "");
            ClientGameTestRecordingHud.showStep("b", "Second step", "");

            assertFalse(RuntimeChecks.isStageOpen());
            RuntimeChecks.endFilm();
        } finally {
            RuntimeChecks.reset();
        }
    }

    @Test
    void aFilmRehearsalThatStartsARecordingIsChecked() {
        RuntimeChecks.reset();
        System.setProperty(GameTestRecorderEnvironment.FILM_PROPERTY, "true");
        try {
            ClientGameTestRecorder.prepareRecording(null);
            ClientGameTestRecordingHud.showStep("a", "First step", "");

            AssertionError failure = assertThrows(AssertionError.class,
                    () -> ClientGameTestRecordingHud.showStep("b", "Second step", ""));

            assertTrue(failure.getMessage().startsWith("R2 FAIL stage a:"), failure.getMessage());
        } finally {
            System.clearProperty(GameTestRecorderEnvironment.FILM_PROPERTY);
            RuntimeChecks.reset();
        }
    }

    private static String capture(Runnable step) {
        PrintStream original = System.out;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        System.setOut(new PrintStream(out, true, StandardCharsets.UTF_8));
        try {
            step.run();
        } finally {
            System.setOut(original);
        }
        return out.toString(StandardCharsets.UTF_8);
    }
}
