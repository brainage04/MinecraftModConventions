package io.github.brainage04.minecraftmodconventions;

/** The recorder's pause rule for a filmed step. */
public final class StepPacing {
    public static final int STEP_HOLD_QUANTUM = 1;
    public static final int STEP_BASE_HOLD = 0;
    public static final int STEP_HOLD_PER_TEXT_BLOCK = 0;

    private StepPacing() {
    }

    public static int holdTicks(int textBlocks) {
        return 0;
    }

    public static int roundUpToStep(int ticks) {
        return ticks;
    }
}
