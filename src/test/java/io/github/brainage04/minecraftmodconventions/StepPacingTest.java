package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class StepPacingTest {
    /** The owner's rule (A-3500): 0.5 s a step and 0.5 s a block of text, 10 ticks at 20 ticks a second. */
    private static final int HALF_SECOND_TICKS = 10;

    @Test
    void aStepWithNoTextHoldsHalfASecond() {
        assertEquals(HALF_SECOND_TICKS, StepPacing.holdTicks(0));
    }

    @Test
    void eachBlockOfTextAddsHalfASecond() {
        assertEquals(2 * HALF_SECOND_TICKS, StepPacing.holdTicks(1));
        assertEquals(3 * HALF_SECOND_TICKS, StepPacing.holdTicks(2));
        assertEquals(4 * HALF_SECOND_TICKS, StepPacing.holdTicks(3));
    }

    @Test
    void theConstantsAreTheOwnersNumbers() {
        assertEquals(HALF_SECOND_TICKS, StepPacing.STEP_HOLD_QUANTUM);
        assertEquals(HALF_SECOND_TICKS, StepPacing.STEP_BASE_HOLD);
        assertEquals(HALF_SECOND_TICKS, StepPacing.STEP_HOLD_PER_TEXT_BLOCK);
    }

    @Test
    void aReadingTimeRoundsUpToTheNextHalfSecond() {
        assertEquals(0, StepPacing.roundUpToStep(0));
        assertEquals(HALF_SECOND_TICKS, StepPacing.roundUpToStep(1));
        assertEquals(HALF_SECOND_TICKS, StepPacing.roundUpToStep(HALF_SECOND_TICKS));
        assertEquals(2 * HALF_SECOND_TICKS, StepPacing.roundUpToStep(HALF_SECOND_TICKS + 1));
        assertEquals(5 * HALF_SECOND_TICKS, StepPacing.roundUpToStep(5 * HALF_SECOND_TICKS - 1));
    }

    @Test
    void aNegativeCountOrTimeIsRejected() {
        assertThrows(IllegalArgumentException.class, () -> StepPacing.holdTicks(-1));
        assertThrows(IllegalArgumentException.class, () -> StepPacing.roundUpToStep(-1));
    }
}
