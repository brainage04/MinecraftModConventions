package io.github.brainage04.minecraftmodconventions;

public record StageOptions(int minTicks, boolean liveCaption) {
    public static final StageOptions DEFAULT = new StageOptions(0, false);

    public StageOptions {
        if (minTicks < 0) {
            throw new IllegalArgumentException("minTicks must not be negative: " + minTicks);
        }
    }

    public static StageOptions atLeast(int ticks) {
        return new StageOptions(ticks, false);
    }

    public StageOptions withLiveCaption() {
        return new StageOptions(minTicks, true);
    }
}
