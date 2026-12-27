package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.mixin.ClientLevelAccessor;
import java.util.concurrent.ForkJoinPool;
import net.minecraft.SharedConstants;
import net.minecraft.client.Minecraft;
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
            Integer.parseInt(System.getProperty(
                    TICKS_PER_SECOND_PROPERTY, Integer.toString(SharedConstants.TICKS_PER_SECOND)));

    static {
        if (TICKS_PER_SECOND <= 0) {
            throw new IllegalArgumentException(
                    TICKS_PER_SECOND_PROPERTY + " must be positive: " + TICKS_PER_SECOND);
        }
    }

    private static final boolean ACTIVE = changesSpeed(
            GameTestRecorderEnvironment.isEnabled(),
            GameTestRecorderEnvironment.isFilm(),
            System.getenv(VanillaServerClientGameTests.SERVER_ENV) != null,
            TICKS_PER_SECOND);

    private static volatile boolean fast;
    private static final Clock CLOCK = new Clock();

    private static final long WORLD_DRAW_INTERVAL_MILLIS = 200L;

    private static boolean gameLoopFrame;
    private static boolean drawingWholeView;
    private static long lastWorldDrawMillis;

    private ClientGameTestSpeed() {}

    /** The vanilla server is a process of its own that keeps 20 ticks per second. */
    static boolean changesSpeed(
            final boolean clientGameTest, final boolean film, final boolean vanillaServer, final int ticksPerSecond) {
        return clientGameTest && !film && !vanillaServer && ticksPerSecond != SharedConstants.TICKS_PER_SECOND;
    }

    public static boolean isFast() {
        return fast;
    }

    static boolean isActive() {
        return ACTIVE;
    }

    /**
     * Called on the render thread as each frame starts. A test's tick limit on loading a world or its chunks counts on
     * normal ticks, so those stay at 20 per second.
     *
     * @return the time that the game's tick timer goes by
     */
    public static long startFrame(final long realMillis) {
        if (!ACTIVE) {
            return realMillis;
        }
        final Minecraft client = Minecraft.getInstance();
        fast =
                client.level != null
                        && client.player != null
                        // Until then the player does not tick (LocalPlayer.java:232 in 26.3).
                        && client.player.connection.hasClientLoaded()
                        && Util.backgroundExecutor().service() instanceof ForkJoinPool workers
                        && workers.isQuiescent()
                        && ((ClientLevelAccessor) client.level).getLightUpdateQueue().isEmpty()
                        && client.levelRenderer.hasRenderedAllSections()
                        && FilmChunks.isWholeViewLoaded(client);
        return CLOCK.advance(realMillis, fast ? TICKS_PER_SECOND : SharedConstants.TICKS_PER_SECOND);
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

    static void drawingWholeView(final boolean drawing) {
        drawingWholeView = drawing;
    }

    /** A turn needs the draw that updates the occlusion graph, even before it queues meshes (LevelRenderer.java:296-312). */
    public static boolean drawsWorld() {
        if (!fast || !gameLoopFrame || drawingWholeView) {
            return true;
        }
        final long now = Util.getMillis();
        if (now - lastWorldDrawMillis < WORLD_DRAW_INTERVAL_MILLIS) {
            return false;
        }
        lastWorldDrawMillis = now;
        return true;
    }

    static final class Clock {
        private long realMillis;

        /** In 1/20 ms, so that no frame rounds its share away. */
        private long gameTime;

        long advance(final long nowMillis, final int ticksPerSecond) {
            this.gameTime += (nowMillis - this.realMillis) * ticksPerSecond;
            this.realMillis = nowMillis;
            return this.gameTime / SharedConstants.TICKS_PER_SECOND;
        }
    }
}
