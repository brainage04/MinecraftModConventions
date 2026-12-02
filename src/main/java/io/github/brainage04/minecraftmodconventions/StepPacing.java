package io.github.brainage04.minecraftmodconventions;

import net.minecraft.SharedConstants;

/**
 * The recorder's one pause rule for a filmed step: a step's text stays on screen for at least half a second, and half
 * a second more for each block of it (the owner's rule, A-3500), counted from when the newest of it appeared. Every
 * time is in client ticks.
 *
 * <p>All three numbers are the owner's half second. A tick count that is not a multiple of it rounds up to the
 * next one, so a reading time worked out in ticks lands on the same grid.
 */
public final class StepPacing {
    /** The step the hold grows in: half a second, 10 ticks ({@code SharedConstants.java:139} is 20 ticks a second). */
    public static final int STEP_HOLD_QUANTUM = SharedConstants.TICKS_PER_SECOND / 2;
    /** What a step holds with no text on screen. The owner's rule, A-3500. */
    public static final int STEP_BASE_HOLD = STEP_HOLD_QUANTUM;
    /** What each block of text adds. The owner's rule, A-3500. */
    public static final int STEP_HOLD_PER_TEXT_BLOCK = STEP_HOLD_QUANTUM;

    /** The age of text that is not on screen. */
    public static final int NO_TEXT = Integer.MAX_VALUE;

    private StepPacing() {
    }

    /** The ticks a step holds with {@code textBlocks} blocks of text on screen. */
    public static int holdTicks(int textBlocks) {
        if (textBlocks < 0) {
            throw new IllegalArgumentException("textBlocks must not be negative: " + textBlocks);
        }
        return roundUpToStep(Math.addExact(STEP_BASE_HOLD, Math.multiplyExact(textBlocks, STEP_HOLD_PER_TEXT_BLOCK)));
    }

    /**
     * What is left of a step's hold: the rule's {@link #holdTicks} for {@code textBlocks} blocks, less the
     * {@code newestTextAgeTicks} the newest of them has been on screen, and never below zero. The viewer needs all of
     * the counted text up together for the whole minimum, so the clock runs from the newest block. A step with no
     * text holds its base in full.
     */
    public static int remainingHoldTicks(int textBlocks, int newestTextAgeTicks) {
        if (newestTextAgeTicks < 0) {
            throw new IllegalArgumentException("newestTextAgeTicks must not be negative: " + newestTextAgeTicks);
        }
        int hold = holdTicks(textBlocks);
        return textBlocks == 0 ? hold : Math.max(0, hold - newestTextAgeTicks);
    }

    /** {@code ticks} rounded up to a multiple of {@link #STEP_HOLD_QUANTUM}. */
    public static int roundUpToStep(int ticks) {
        if (ticks < 0) {
            throw new IllegalArgumentException("ticks must not be negative: " + ticks);
        }
        return Math.multiplyExact(Math.ceilDiv(ticks, STEP_HOLD_QUANTUM), STEP_HOLD_QUANTUM);
    }
}
