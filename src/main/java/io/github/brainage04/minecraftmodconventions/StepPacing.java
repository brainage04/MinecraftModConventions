package io.github.brainage04.minecraftmodconventions;

import net.minecraft.SharedConstants;

public final class StepPacing {
    public static final int STEP_HOLD_QUANTUM = SharedConstants.TICKS_PER_SECOND / 2;
    public static final int STEP_BASE_HOLD = STEP_HOLD_QUANTUM;

    public static final int NO_TEXT = Integer.MAX_VALUE;

    private StepPacing() {
    }

    public static int holdTicks(final int textBlocks) {
        if (textBlocks < 0) {
            throw new IllegalArgumentException("textBlocks must not be negative: " + textBlocks);
        }
        return STEP_BASE_HOLD;
    }

    public static int remainingHoldTicks(final int textBlocks, final int newestTextAgeTicks) {
        if (newestTextAgeTicks < 0) {
            throw new IllegalArgumentException("newestTextAgeTicks must not be negative: " + newestTextAgeTicks);
        }
        final int hold = holdTicks(textBlocks);
        return textBlocks == 0 ? hold : Math.max(0, hold - newestTextAgeTicks);
    }

    public static int roundUpToStep(final int ticks) {
        if (ticks < 0) {
            throw new IllegalArgumentException("ticks must not be negative: " + ticks);
        }
        return Math.multiplyExact(Math.ceilDiv(ticks, STEP_HOLD_QUANTUM), STEP_HOLD_QUANTUM);
    }
}
