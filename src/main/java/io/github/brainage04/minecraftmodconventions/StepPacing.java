package io.github.brainage04.minecraftmodconventions;

import net.minecraft.SharedConstants;

public final class StepPacing {
    public static final int STEP_HOLD_QUANTUM = SharedConstants.TICKS_PER_SECOND / 2;
    public static final int STEP_BASE_HOLD = STEP_HOLD_QUANTUM;
    public static final int STEP_HOLD_PER_TEXT_BLOCK = STEP_HOLD_QUANTUM;

    public static final int NO_TEXT = Integer.MAX_VALUE;

    private StepPacing() {
    }

    public static int holdTicks(int textBlocks) {
        if (textBlocks < 0) {
            throw new IllegalArgumentException("textBlocks must not be negative: " + textBlocks);
        }
        return roundUpToStep(Math.addExact(STEP_BASE_HOLD, Math.multiplyExact(textBlocks, STEP_HOLD_PER_TEXT_BLOCK)));
    }

    public static int remainingHoldTicks(int textBlocks, int newestTextAgeTicks) {
        if (newestTextAgeTicks < 0) {
            throw new IllegalArgumentException("newestTextAgeTicks must not be negative: " + newestTextAgeTicks);
        }
        int hold = holdTicks(textBlocks);
        return textBlocks == 0 ? hold : Math.max(0, hold - newestTextAgeTicks);
    }

    public static int roundUpToStep(int ticks) {
        if (ticks < 0) {
            throw new IllegalArgumentException("ticks must not be negative: " + ticks);
        }
        return Math.multiplyExact(Math.ceilDiv(ticks, STEP_HOLD_QUANTUM), STEP_HOLD_QUANTUM);
    }
}
