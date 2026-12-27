package io.github.brainage04.minecraftmodconventions;

import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.locks.LockSupport;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Util;

/**
 * Runs a recording as fast as the machine draws it. The film's clock counts pictures, so a picture may follow the last one
 * at once when nothing the player would see is still on its way. Otherwise it waits, at most as long as in a game at
 * normal speed.
 */
public final class FilmPace {
    private static final boolean FAST = !GameTestRecorderEnvironment.isRealPace();
    private static final long CHECK_NANOS = 50_000L;

    /** Packets a side sent and the other side has not received yet, for the one connection of the recording client. */
    private static final AtomicLong TO_CLIENT = new AtomicLong();

    private static final AtomicLong TO_SERVER = new AtomicLong();

    private static volatile MinecraftServer server;
    private static volatile boolean serverTicked;
    private static volatile boolean tickDue;

    private static long lastFrameNanos;
    private static int sectionBuffers;
    private static long frames;
    private static long firstFrameNanos;
    private static long waitedNanos;
    private static final long[] WAITED_FOR = new long[Wait.values().length];

    enum Wait {
        NOTHING,
        /** The mod's build file asks for real pace. */
        REAL_PACE,
        WORLD,
        /** A server in another process keeps to real time. */
        OTHER_SERVER,
        SERVER_TICK,
        PACKETS,
        SERVER_TASKS,
        SECTIONS,
        CHUNKS
    }

    private FilmPace() {}

    private static boolean isActive() {
        return FAST && GameCapture.isCapturing();
    }

    /** Takes the place of the frame limiter. False leaves the frame to vanilla's limiter. */
    public static boolean endFrame(final Minecraft client) {
        if (!GameCapture.isCapturing()) {
            return false;
        }
        final long start = System.nanoTime();
        if (frames++ == 0) {
            firstFrameNanos = start;
            lastFrameNanos = start;
        }
        final long deadline = lastFrameNanos + GameCapture.frameNanos();
        long now = start;
        while (now - deadline < 0) {
            final Wait wait = pending(client);
            if (wait == Wait.NOTHING) {
                break;
            }
            LockSupport.parkNanos(CHECK_NANOS);
            final long after = System.nanoTime();
            WAITED_FOR[wait.ordinal()] += after - now;
            now = after;
        }
        waitedNanos += now - start;
        lastFrameNanos = now;
        return true;
    }

    private static Wait pending(final Minecraft client) {
        if (!FAST) {
            return Wait.REAL_PACE;
        }
        if (client.level == null || client.player == null) {
            return Wait.WORLD;
        }
        final MinecraftServer running = server;
        if (running == null) {
            return Wait.OTHER_SERVER;
        }
        if (!serverTicked) {
            return Wait.SERVER_TICK;
        }
        if (TO_CLIENT.get() > 0 || TO_SERVER.get() > 0) {
            return Wait.PACKETS;
        }
        if (running.getPendingTasksCount() > 0) {
            return Wait.SERVER_TASKS;
        }
        final SectionRenderDispatcher sections = client.levelRenderer.sectionRenderDispatcher();
        if (sections != null) {
            final int free = sections.getFreeBufferCount();
            sectionBuffers = Math.max(sectionBuffers, free);
            if (!sections.isQueueEmpty() || free < sectionBuffers) {
                return Wait.SECTIONS;
            }
        }
        return FilmChunks.isWholeViewLoaded(client) ? Wait.NOTHING : Wait.CHUNKS;
    }

    /** The client is about to tick, so the server's wait for its own next tick can end. */
    public static void clientTickDue() {
        final MinecraftServer running = server;
        if (running == null || !isActive()) {
            return;
        }
        serverTicked = false;
        tickDue = true;
        LockSupport.unpark(running.getRunningThread());
    }

    public static void serverStarted(final MinecraftServer started) {
        TO_CLIENT.set(0);
        TO_SERVER.set(0);
        serverTicked = false;
        tickDue = false;
        server = started;
    }

    /**
     * A stopping server ticks no more, so {@link #tickDue} would stay set. Without time left it runs no chunk task
     * (MinecraftServer.pollTaskInternal in 26.3) and waits for ever for its last chunks to unload.
     */
    public static void serverStopping() {
        server = null;
    }

    static MinecraftServer runningServer() {
        return server;
    }

    public static void serverTicking() {
        serverTicked = false;
        tickDue = false;
    }

    public static void serverTicked() {
        serverTicked = true;
    }

    public static boolean serverMayWait() {
        return !tickDue || server == null || !isActive();
    }

    /** A server that ran ahead of real time would otherwise sleep until real time caught up. */
    public static long nextServerTick(final long planned, final long tickNanos) {
        // The client replaces the game's clock with SDL's (Minecraft.java:453 in 26.3), so System.nanoTime does not fit.
        return isActive() ? Math.min(planned, Util.getNanos() + tickNanos) : planned;
    }

    public static void sent(final boolean toClient) {
        (toClient ? TO_CLIENT : TO_SERVER).incrementAndGet();
    }

    public static void received(final boolean byClient) {
        (byClient ? TO_CLIENT : TO_SERVER).decrementAndGet();
    }

    static void describe(final Properties evidence) {
        if (frames == 0) {
            return;
        }
        evidence.setProperty("filmPaceFrames", Long.toString(frames));
        evidence.setProperty("filmPaceRealMs", millis(lastFrameNanos - firstFrameNanos));
        evidence.setProperty("filmPaceWaitedMs", millis(waitedNanos));
        for (Wait wait : Wait.values()) {
            if (wait != Wait.NOTHING) {
                evidence.setProperty(
                        "filmPaceWaitedMs." + wait.name().toLowerCase(java.util.Locale.ROOT),
                        millis(WAITED_FOR[wait.ordinal()]));
            }
        }
    }

    private static String millis(final long nanos) {
        return Long.toString(TimeUnit.NANOSECONDS.toMillis(nanos));
    }
}
