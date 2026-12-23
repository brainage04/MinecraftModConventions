package io.github.brainage04.minecraftmodconventions;

import net.minecraft.SharedConstants;
import net.minecraft.client.Options;
import net.minecraft.util.Util;

/**
 * Runs a client GameTest faster than 20 ticks per second. The client and the server both keep one tick per step, so a
 * test sees the same ticks. A film always runs at normal speed.
 */
public final class ClientGameTestSpeed {
    public static final String TICKS_PER_SECOND_PROPERTY =
            "minecraftmodconventions.clientGameTestTicksPerSecond";

    private static final int TICKS_PER_SECOND =
            Integer.getInteger(TICKS_PER_SECOND_PROPERTY, SharedConstants.TICKS_PER_SECOND);

    private static final boolean ACTIVE =
            GameTestRecorderEnvironment.isEnabled()
                    && !GameTestRecorderEnvironment.isFilm()
                    && TICKS_PER_SECOND != SharedConstants.TICKS_PER_SECOND;

    private static final long START_MILLIS = Util.getMillis();

    /** Software rendering takes about 40 ms for the world, longer than a fast tick. */
    private static final long WORLD_DRAW_INTERVAL_MILLIS = 200L;

    private static boolean gameLoopFrame;
    private static long lastWorldDrawMillis;

    private ClientGameTestSpeed() {}

    static long gameTimeMillis(final long realMillis) {
        return ACTIVE
                ? START_MILLIS
                        + (realMillis - START_MILLIS)
                                * TICKS_PER_SECOND
                                / SharedConstants.TICKS_PER_SECOND
                : realMillis;
    }

    public static long serverTickNanos(final long normalNanos) {
        return ACTIVE
                ? normalNanos * SharedConstants.TICKS_PER_SECOND / TICKS_PER_SECOND
                : normalNanos;
    }

    /** Fabric runs at most one tick per frame, so a frame limit would limit the ticks. */
    public static int framerateLimit(final int normalLimit) {
        return ACTIVE ? Options.UNLIMITED_FRAMERATE_CUTOFF : normalLimit;
    }

    public static void gameLoopFrame(final boolean drawing) {
        gameLoopFrame = drawing;
    }

    /** The game loop draws the world 5 times a second at most. A screenshot always draws it. */
    public static boolean drawsWorld() {
        if (!ACTIVE || !gameLoopFrame) {
            return true;
        }
        final long now = Util.getMillis();
        if (now - lastWorldDrawMillis < WORLD_DRAW_INTERVAL_MILLIS) {
            return false;
        }
        lastWorldDrawMillis = now;
        return true;
    }
}
