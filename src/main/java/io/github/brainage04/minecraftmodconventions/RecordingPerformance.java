package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.Minecraft;
import net.minecraft.client.server.IntegratedServer;
import net.minecraft.server.MinecraftServer;

import java.util.List;

public final class RecordingPerformance {
    private static volatile MinecraftServer dedicatedServer;
    private static volatile TrackedWindow tracked;

    private RecordingPerformance() {
    }

    public static void trackServer(MinecraftServer server) {
        dedicatedServer = server;
    }

    public static void untrackServer() {
        dedicatedServer = null;
        forgetServer();
    }

    public static void forgetServer() {
        tracked = null;
    }

    static List<String> sample(Minecraft client) {
        IntegratedServer singleplayer = client.getSingleplayerServer();
        MinecraftServer server = singleplayer != null ? singleplayer : dedicatedServer;
        long now = System.nanoTime();
        boolean paused = singleplayer != null && singleplayer.isPaused();
        ServerTickWindow.Reading ticks = null;
        // Singleplayer pause freezes IntegratedServer ticks (IntegratedServer.java:130-141), not a stall.
        if (paused) {
            windowFor(server).paused(now);
        } else if (server != null) {
            ticks = windowFor(server).sample(now, server.getTickCount(), server.getTickTimesNanos(),
                    server.tickRateManager().tickrate());
        }
        double frameTimeMs = client.getFrameTimeNs() / 1_000_000.0;
        Runtime runtime = Runtime.getRuntime();
        long used = runtime.totalMemory() - runtime.freeMemory();
        ClientGameTestRecordingSession.recordPerformance(client.getFps(), frameTimeMs, ticks, used, runtime.maxMemory());
        return RecordingPerformanceStats.overlayLines(
                client.getFps(), frameTimeMs, ticks, paused, used, runtime.maxMemory());
    }

    static ServerTickWindow windowFor(Object server) {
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

    private record TrackedWindow(Object server, ServerTickWindow window) {
    }
}
