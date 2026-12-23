package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.device.DeviceInfo;
import com.mojang.renderpearl.api.device.DeviceType;
import com.mojang.renderpearl.api.device.GpuDevice;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer;

public final class RecordingPerformance {
    private static volatile MinecraftServer dedicatedServer;

    private static volatile TrackedWindow tracked;

    private static volatile String cachedRendererName = "";
    private static volatile String cachedRendererLine;
    private static volatile boolean cachedSoftwareRenderer;
    private static volatile boolean deviceResolved;

    private RecordingPerformance() {}

    public static void trackServer(final MinecraftServer server) {
        dedicatedServer = server;
    }

    public static void untrackServer() {
        dedicatedServer = null;
        forgetServer();
    }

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

    static List<RecordingPerformanceStats.OverlayLine> sample(final Minecraft client) {
        resolveDeviceIfNeeded();
        final IntegratedServer singleplayer = client.getSingleplayerServer();
        final MinecraftServer server = singleplayer != null ? singleplayer : dedicatedServer;
        final long now = GameCapture.nanos();
        // Singleplayer pause freezes IntegratedServer ticks (IntegratedServer.java:130-141), not a stall.
        final boolean paused = singleplayer != null && singleplayer.isPaused();
        ServerTickWindow.Reading ticks = null;
        if (paused) {
            windowFor(server).paused(now);
            RecordingEvents.server(Double.NaN, server.tickRateManager().tickrate());
        } else if (server == null) {
            RecordingEvents.server(Double.NaN, Double.NaN);
        } else {
            final double tickRate = server.tickRateManager().tickrate();
            ticks =
                    windowFor(server)
                            .sample(
                                    now, server.getTickCount(), server.getTickTimesNanos(), tickRate);
            RecordingEvents.server(ticks.tps(), tickRate);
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
                ticks,
                paused,
                used,
                runtime.maxMemory(),
                cachedRendererLine);
    }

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
