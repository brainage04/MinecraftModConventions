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

    Reading sample(long now, int tickCount, long[] tickTimesNanos, double tickRate) {
        if (this.tickCount < 0 || tickCount < this.tickCount) {
            ticks.clear();
            this.tickCount = Math.max(0, tickCount - 1);
            countSeenNanos = now;
        }
        if (tickCount != this.tickCount) {
            for (int tick = Math.max(this.tickCount, tickCount - RECORDED_TICKS); tick < tickCount; tick++) {
                lastTickNanos = tickTimesNanos[tick % RECORDED_TICKS];
                ticks.addLast(new long[] {now, lastTickNanos});
            }
            this.tickCount = tickCount;
            countSeenNanos = now;
        }
        while (!ticks.isEmpty() && ticks.peekFirst()[0] <= now - WINDOW_NANOS) {
            ticks.removeFirst();
        }

        double slotNanos = 1_000_000_000.0 / tickRate;
        long running = now - countSeenNanos;
        long stall = running > STALL_SLOTS * slotNanos ? running : 0;
        double busyNanos = stall;
        long maxNanos = stall;
        for (long[] tick : ticks) {
            busyNanos += Math.max(slotNanos, tick[1]);
            maxNanos = Math.max(maxNanos, tick[1]);
        }
        double tps = busyNanos == 0 ? tickRate : Math.min(tickRate, ticks.size() * 1_000_000_000.0 / busyNanos);
        return new Reading(tps, millis(stall > 0 ? stall : lastTickNanos), millis(maxNanos));
    }

    void paused(long now) {
        countSeenNanos = now;
    }

    private static double millis(long nanos) {
        return nanos / 1_000_000.0;
    }

    record Reading(double tps, double mspt, double msptMax) {
    }
}
