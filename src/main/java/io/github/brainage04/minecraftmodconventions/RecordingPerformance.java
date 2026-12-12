package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.device.DeviceType;
import com.mojang.renderpearl.api.device.GpuDevice;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer;

/**
 * The numbers the recording's performance overlay shows and its metadata keeps. The server is the
 * singleplayer one, or the dedicated server {@link ClientGameTestServers} runs in the same JVM; a
 * client on any other server has no server numbers to read.
 */
public final class RecordingPerformance {
    private static volatile MinecraftServer dedicatedServer;

    /**
     * The tick window of the server sampled last, or null once the client left that server's world.
     */
    private static volatile TrackedWindow tracked;

    private static volatile String cachedRendererName = "";
    private static volatile String cachedRendererLine;
    private static volatile boolean cachedSoftwareRenderer;
    private static volatile boolean deviceResolved;

    private RecordingPerformance() {}

    /** The dedicated server whose ticks the overlay reports while the client plays on it. */
    public static void trackServer(final MinecraftServer server) {
        dedicatedServer = server;
    }

    public static void untrackServer() {
        dedicatedServer = null;
        forgetServer();
    }

    /**
     * Lets go of the last sampled server, so a stopped server is not kept reachable; call when the
     * world is left.
     */
    public static void forgetServer() {
        tracked = null;
    }

    static boolean isSoftwareRenderer() {
        return cachedSoftwareRenderer;
    }

    private static void resolveDeviceIfNeeded() {
        if (deviceResolved) {
            return;
        }
        final GpuDevice device = RenderSystem.tryGetDevice();
        if (device == null) {
            return;
        }
        final DeviceInfo info = device.getDeviceInfo();
        if (info == null) {
            return;
        }
        final String rawName = info.name() == null ? "" : info.name().strip();
        final boolean software =
                info.type() == DeviceType.CPU
                        || RecordingPerformanceStats.isSoftwareRenderer(rawName);
        final String name = rawName.isEmpty() && software ? "CPU" : rawName;
        cachedRendererName = name;
        cachedSoftwareRenderer = software;
        cachedRendererLine = RecordingPerformanceStats.formatRendererLine(name, software);
        deviceResolved = true;
    }

    /**
     * Samples the current frame for the metadata and returns the overlay's lines. Call on the
     * client thread.
     */
    static List<String> sample(final Minecraft client) {
        resolveDeviceIfNeeded();
        final IntegratedServer singleplayer = client.getSingleplayerServer();
        final MinecraftServer server = singleplayer != null ? singleplayer : dedicatedServer;
        final long now = System.nanoTime();
        // The singleplayer server stops counting ticks while a pause screen is open
        // (IntegratedServer.java:130-140
        // in the 26.3 client sources); that is not a stall.
        final boolean paused = singleplayer != null && singleplayer.isPaused();
        ServerTickWindow.Reading ticks = null;
        if (paused) {
            windowFor(server).paused(now);
        } else if (server != null) {
            ticks =
                    windowFor(server)
                            .sample(
                                    now,
                                    server.getTickCount(),
                                    server.getTickTimesNanos(),
                                    server.tickRateManager().tickrate());
        }
        final double frameTimeMs = client.getFrameTimeNs() / 1_000_000.0;
        final Runtime runtime = Runtime.getRuntime();
        final long used = runtime.totalMemory() - runtime.freeMemory();
        ClientGameTestRecordingSession.recordPerformance(
                client.getFps(), frameTimeMs, ticks, used, runtime.maxMemory());
        ClientGameTestRecordingSession.recordEnvironment(
                cachedRendererName,
                cachedSoftwareRenderer,
                client.options.guiScale().get(),
                client.getWindow().getScreenWidth(),
                client.getWindow().getScreenHeight(),
                client.options.fov().get(),
                client.options.fovEffectScale().get());
        return RecordingPerformanceStats.overlayLines(
                client.getFps(),
                frameTimeMs,
                ticks,
                paused,
                used,
                runtime.maxMemory(),
                cachedRendererLine);
    }

    /**
     * The tick window of {@code server}, a fresh one when the last sampled server was another one
     * or none.
     */
    static ServerTickWindow windowFor(final Object server) {
        TrackedWindow current = tracked;
        if (current == null || current.server() != server) {
            current = new TrackedWindow(server, new ServerTickWindow());
            tracked = current;
        }
        return current.window();
    }

    static boolean holdsServer() {
        return tracked != null;
    }

    private record TrackedWindow(Object server, ServerTickWindow window) {}
}
