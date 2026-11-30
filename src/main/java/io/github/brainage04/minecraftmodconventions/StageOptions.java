package io.github.brainage04.minecraftmodconventions;

/**
 * What a film declares about a stage, beyond its id.
 *
 * @param minTicks the fewest client ticks between the stage's start and end markers (R2), or 0 for no minimum
 * @param liveCaption whether the stage's caption is a running counter that may change after the first
 *                    {@link StageChecks#CAPTION_SETTLE_TICKS} ticks (R4)
 */
public record StageOptions(int minTicks, boolean liveCaption) {
    public static final StageOptions DEFAULT = new StageOptions(0, false);

    public StageOptions {
        if (minTicks < 0) {
            throw new IllegalArgumentException("minTicks must not be negative: " + minTicks);
        }
    }

    /** A stage that must run at least {@code ticks} client ticks. */
    public static StageOptions atLeast(int ticks) {
        return new StageOptions(ticks, false);
    }

    /** The same stage with a caption that changes while it runs, such as a hit counter. */
    public StageOptions withLiveCaption() {
        return new StageOptions(minTicks, true);
    }
}
