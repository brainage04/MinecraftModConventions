package io.github.brainage04.minecraftmodconventions;

import java.util.concurrent.ForkJoinPool;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;

/**
 * Runs a client GameTest faster than 20 ticks per second. The client and the server both keep one tick per step, so a
 * test sees the same ticks. A film always runs at normal speed.
 */
public final class ClientGameTestSpeed {
    public static final String TICKS_PER_SECOND_PROPERTY =
            "minecraftmodconventions.clientGameTestTicksPerSecond";

    private static final int TICKS_PER_SECOND =
            Integer.getInteger(TICKS_PER_SECOND_PROPERTY, SharedConstants.TICKS_PER_SECOND);

    static {
        if (TICKS_PER_SECOND <= 0) {
            throw new IllegalArgumentException(
                    TICKS_PER_SECOND_PROPERTY + " must be positive: " + TICKS_PER_SECOND);
        }
    }

    private static final boolean ACTIVE =
            GameTestRecorderEnvironment.isEnabled()
                    && !GameTestRecorderEnvironment.isFilm()
                    && TICKS_PER_SECOND != SharedConstants.TICKS_PER_SECOND;

    private static volatile boolean fast;
    private static volatile Clock clock = new Clock(0L, 0L);

    private static final long WORLD_DRAW_INTERVAL_MILLIS = 200L;

    private static boolean gameLoopFrame;
    private static long lastWorldDrawMillis;

    private ClientGameTestSpeed() {}

    /**
     * Called on the render thread as each frame starts. A test's tick limit on loading a world or its chunks counts on
     * normal ticks, so those stay at 20 per second.
     */
    public static void startFrame(final long realMillis) {
        if (!ACTIVE) {
            return;
        }
        clock = new Clock(realMillis, gameTime(realMillis));
        final Minecraft client = Minecraft.getInstance();
        fast =
                client.level != null
                        && client.player != null
                        // Until then the player does not tick (LocalPlayer.java:232 in 26.3).
                        && client.player.connection.hasClientLoaded()
                        && Util.backgroundExecutor().service() instanceof ForkJoinPool workers
                        && workers.isQuiescent()
                        && client.levelRenderer.hasRenderedAllSections()
                        && chunksInViewLoaded(client);
    }

    private static boolean chunksInViewLoaded(final Minecraft client) {
        final ChunkPos centre = client.player.chunkPosition();
        final int distance = client.options.getEffectiveRenderDistance();
        final int radius = distance + 1;
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                if (ChunkTrackingView.isInViewDistance(0, 0, distance, x, z)
                        && !client.level.hasChunk(centre.x() + x, centre.z() + z)) {
                    return false;
                }
            }
        }
        return true;
    }

    static long gameTimeMillis(final long realMillis) {
        if (!ACTIVE) {
            return realMillis;
        }
        return gameTime(realMillis) / SharedConstants.TICKS_PER_SECOND;
    }

    private static long gameTime(final long realMillis) {
        final Clock frame = clock;
        return frame.gameTime
                + (realMillis - frame.realMillis)
                        * (fast ? TICKS_PER_SECOND : SharedConstants.TICKS_PER_SECOND);
    }

    public static long serverTickNanos(final long normalNanos) {
        return fast
                ? normalNanos * SharedConstants.TICKS_PER_SECOND / TICKS_PER_SECOND
                : normalNanos;
    }

    /** Fabric runs at most one tick per frame, so a frame limit would limit the ticks. */
    public static int framerateLimit(final int normalLimit) {
        return fast ? Options.UNLIMITED_FRAMERATE_CUTOFF : normalLimit;
    }

    public static void gameLoopFrame(final boolean drawing) {
        gameLoopFrame = drawing;
    }

    /** The game loop draws the world 5 times a second at most. A screenshot always draws it. */
    public static boolean drawsWorld() {
        if (!fast || !gameLoopFrame) {
            return true;
        }
        final long now = Util.getMillis();
        if (now - lastWorldDrawMillis < WORLD_DRAW_INTERVAL_MILLIS) {
            return false;
        }
        lastWorldDrawMillis = now;
        return true;
    }

    /** {@code gameTime} is in 1/20 ms, so that no frame rounds its share away. */
    private record Clock(long realMillis, long gameTime) {}
}
