package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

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
        assertTrue(failure.getMessage().startsWith("R22 FAIL the camera turns by 60 degrees"), failure.getMessage());
    }

    @Test
    void anAllowedTurnCountsForItsOwnStageOnly() {
        RuntimeChecks.allowClosingTurn("only a turn shows the back of the armor");
        ClosingTurn.turned(60.0D);
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));

        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        ClosingTurn.turned(60.0D);
        assertThrows(AssertionError.class, () -> RuntimeChecks.close(STAGE));
    }

    @Test
    void aTurnBetweenStagesIsSetup() {
        RuntimeChecks.close(STAGE);
        ClosingTurn.turned(60.0D);
        RuntimeChecks.open(STAGE, StageOptions.DEFAULT);
        assertDoesNotThrow(() -> RuntimeChecks.close(STAGE));
    }
}
