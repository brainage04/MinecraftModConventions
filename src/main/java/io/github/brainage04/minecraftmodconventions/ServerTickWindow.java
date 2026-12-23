package io.github.brainage04.minecraftmodconventions;

import java.util.ArrayDeque;

final class ServerTickWindow {
    static final long WINDOW_NANOS = 1_000_000_000L;

    private static final int RECORDED_TICKS = 100;

    static final int STALL_SLOTS = 2;

    private final ArrayDeque<long[]> ticks = new ArrayDeque<>();

    private int tickCount = -1;
    private long countSeenNanos;
    private long lastTickNanos;
    private double tickRate;

    Reading sample(
            final long now,
            final int tickCount,
            final long[] tickTimesNanos,
            final double tickRate) {
        if (this.tickCount < 0 || tickCount < this.tickCount) {
            this.ticks.clear();
            this.tickCount = Math.max(0, tickCount - 1);
            this.countSeenNanos = now;
        }
        // A tick is judged by the slot it ran in, so a new rate starts a new window. Which rate the ticks since the last
        // frame ran at is unknown.
        if (tickRate != this.tickRate && this.tickRate != 0.0) {
            this.ticks.clear();
            this.tickCount = tickCount;
            this.countSeenNanos = now;
        }
        if (tickRate != this.tickRate) {
            this.tickRate = tickRate;
        }
        if (tickCount != this.tickCount) {
            for (int tick = Math.max(this.tickCount, tickCount - RECORDED_TICKS);
                    tick < tickCount;
                    tick++) {
                this.lastTickNanos = tickTimesNanos[tick % RECORDED_TICKS];
                this.ticks.addLast(new long[] {now, this.lastTickNanos});
            }
            this.tickCount = tickCount;
            this.countSeenNanos = now;
        }
        while (!this.ticks.isEmpty() && this.ticks.peekFirst()[0] <= now - WINDOW_NANOS) {
            this.ticks.removeFirst();
        }

        final double slotNanos = 1_000_000_000.0 / tickRate;
        final long running = now - this.countSeenNanos;
        final long stall = running > STALL_SLOTS * slotNanos ? running : 0;
        final long shownNanos = stall > 0 ? stall : this.lastTickNanos;
        double busyNanos = stall;
        long minNanos = shownNanos;
        long maxNanos = shownNanos;
        for (long[] tick : this.ticks) {
            busyNanos += Math.max(slotNanos, tick[1]);
            minNanos = Math.min(minNanos, tick[1]);
            maxNanos = Math.max(maxNanos, tick[1]);
        }
        final double tps =
                busyNanos == 0
                        ? tickRate
                        : Math.min(tickRate, this.ticks.size() * 1_000_000_000.0 / busyNanos);
        return new Reading(tps, millis(minNanos), millis(shownNanos), millis(maxNanos));
    }

    void paused(final long now) {
        this.countSeenNanos = now;
    }

    private static double millis(final long nanos) {
        return nanos / 1_000_000.0;
    }

    /** The tick rate, and the shortest, latest and longest tick of the last second, or three times the latest
     * when none finished in it. */
    record Reading(double tps, double msptMin, double mspt, double msptMax) {}
}
