package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClosingTurnTest {
    private static final String STAGE = "scene";

    @BeforeEach
    void open() {
        RuntimeChecks.reset();
        RuntimeChecks.beginFilm();
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
    }

    @AfterEach
    void close() {
        RuntimeChecks.reset();
    }

    @Test
    void aTurnBeforeTheLastInputPassesAndOneAfterItFails() {
        ClosingTurn.turned(40.0D);
        ClosingTurn.input();
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        ClosingTurn.input();
        ClosingTurn.turned(60.0D);
        AssertionError failure = assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
        assertTrue(failure.getMessage().startsWith("R22 FAIL the camera turns by 60.0 degrees"), failure.getMessage());
    }

    @Test
    void anAllowedTurnCountsForItsOwnStageOnly() {
        RuntimeChecks.allowClosingTurn("back of the armor", "only a turn shows the back of the armor");
        ClosingTurn.turned(60.0D);
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        ClosingTurn.turned(60.0D);
        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    private static final String SNEAK = "key.keyboard.c";

    private static void afterTurn(String key, int action) {
        ClosingTurn.turned(60.0D);
        InputOverlay.noteForClosingTurn(key, action, SNEAK);
    }

    @Test
    void lettingGoOfTheSneakKeyIsNoInputAndEveryOtherKeyIs() {
        afterTurn(SNEAK, InputConstants.RELEASE);
        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        afterTurn("key.mouse.left", InputConstants.REPEAT);
        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));

        for (Runnable input : List.<Runnable>of(
                () -> afterTurn(SNEAK, InputConstants.PRESS),
                () -> afterTurn("key.mouse.left", InputConstants.PRESS),
                () -> afterTurn("key.mouse.left", InputConstants.RELEASE),
                () -> afterTurn("key.keyboard.left.shift", InputConstants.RELEASE),
                () -> {
                    ClosingTurn.turned(60.0D);
                    InputOverlay.onScroll(1.0D);
                })) {
            RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
            input.run();
            assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));
        }
    }

    @Test
    void aTurnBetweenStagesIsSetup() {
        RuntimeChecks.close(STAGE);
        ClosingTurn.turned(60.0D);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));
    }
}
