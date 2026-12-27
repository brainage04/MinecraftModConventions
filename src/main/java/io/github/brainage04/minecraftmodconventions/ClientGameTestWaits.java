package io.github.brainage04.minecraftmodconventions;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.SharedConstants;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.util.Util;
import net.minecraft.world.level.chunk.status.ChunkStatus;

import java.util.Objects;
import java.util.function.Predicate;

public final class ClientGameTestWaits {
    private ClientGameTestWaits() {
    }

    public static void waitForChunkWindow(ClientGameTestContext context, int radius, int timeoutTicks) {
        Objects.requireNonNull(context, "context");
        requirePositive(radius, "radius");
        requirePositive(timeoutTicks, "timeoutTicks");
        for (int tick = 0; tick < timeoutTicks; tick++) {
            boolean loaded = context.computeOnClient(client -> chunkWindowLoaded(
                    SectionPos.blockToSectionCoord(client.player.getX()),
                    SectionPos.blockToSectionCoord(client.player.getZ()),
                    radius,
                    (chunkX, chunkZ) -> client.level.getChunkSource()
                            .getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) != null));
            if (loaded) {
                return;
            }
            context.waitTick();
        }
        throw new AssertionError(
                "The client did not load every chunk within " + radius + " chunks of the player");
    }

    /** Draws all four directions outside a stage. During a stage, waits without turning the camera. */
    public static void waitForWholeView(ClientGameTestContext context, int idleTicks, int timeoutTicks) {
        Objects.requireNonNull(context, "context");
        requirePositive(idleTicks, "idleTicks");
        requirePositive(timeoutTicks, "timeoutTicks");
        context.waitFor(client -> client.level != null && client.player != null && FilmChunks.isWholeViewLoaded(client),
                timeoutTicks);
        if (RuntimeChecks.isStageOpen()) {
            waitForRenderSettled(context, idleTicks, timeoutTicks);
            return;
        }
        final Pose original = context.computeOnClient(client -> new Pose(client.player));
        context.runOnClient(_ -> ClientGameTestSpeed.drawingWholeView(true));
        try {
            try {
                for (final Direction direction : Direction.Plane.HORIZONTAL) {
                    context.runOnClient(client -> face(client.player, direction.toYRot(), 0));
                    context.waitTick();
                    waitForRenderSettled(context, idleTicks, timeoutTicks);
                }
            } finally {
                context.runOnClient(client -> original.restore(client.player));
            }
            context.waitTick();
            waitForRenderSettled(context, idleTicks, timeoutTicks);
        } finally {
            context.runOnClient(_ -> ClientGameTestSpeed.drawingWholeView(false));
        }
    }

    private static void face(final LocalPlayer player, final float yaw, final float pitch) {
        player.setYRot(yaw);
        player.setXRot(pitch);
        player.setOldRot();
    }

    private record Pose(LocalPlayer player, float yaw, float pitch, float headYaw, float bodyYaw) {
        private Pose(final LocalPlayer player) {
            this(player, player.getYRot(), player.getXRot(), player.yHeadRot, player.yBodyRot);
        }

        private void restore(final LocalPlayer current) {
            if (current == this.player) {
                face(current, this.yaw, this.pitch);
                current.yHeadRot = current.yHeadRotO = this.headYaw;
                current.yBodyRot = current.yBodyRotO = this.bodyYaw;
            }
        }
    }

    public static void waitForRenderSettled(ClientGameTestContext context, int idleTicks, int timeoutTicks) {
        Objects.requireNonNull(context, "context");
        requirePositive(idleTicks, "idleTicks");
        requirePositive(timeoutTicks, "timeoutTicks");
        int consecutiveIdleTicks = 0;
        for (int tick = 0; tick < timeoutTicks; tick++) {
            boolean idle = context.computeOnClient(client -> client.levelRenderer.hasRenderedAllSections());
            consecutiveIdleTicks = idle ? consecutiveIdleTicks + 1 : 0;
            if (consecutiveIdleTicks >= idleTicks) {
                return;
            }
            context.waitTick();
        }
        throw new AssertionError("The client did not finish building the chunk meshes around the player");
    }

    public static void waitForRegionLoaded(
            ClientGameTestContext context,
            int minChunkX,
            int minChunkZ,
            int maxChunkX,
            int maxChunkZ,
            int timeoutTicks) {
        Objects.requireNonNull(context, "context");
        if (minChunkX > maxChunkX || minChunkZ > maxChunkZ) {
            throw new IllegalArgumentException(
                    "The region is empty: " + minChunkX + "," + minChunkZ + " to " + maxChunkX + "," + maxChunkZ);
        }
        requirePositive(timeoutTicks, "timeoutTicks");
        for (int tick = 0; tick < timeoutTicks; tick++) {
            boolean loaded = context.computeOnClient(client -> {
                for (int chunkX = minChunkX; chunkX <= maxChunkX; chunkX++) {
                    for (int chunkZ = minChunkZ; chunkZ <= maxChunkZ; chunkZ++) {
                        if (client.level.getChunkSource().getChunk(chunkX, chunkZ, ChunkStatus.FULL, false) == null) {
                            return false;
                        }
                    }
                }
                return true;
            });
            if (loaded) {
                return;
            }
            context.waitTick();
        }
        throw new AssertionError(
                "The client did not load the chunks " + minChunkX + "," + minChunkZ + " to "
                        + maxChunkX + "," + maxChunkZ);
    }

    /**
     * Waits until something happens on the server. The film's event log names it, so that R18 does not take a scene that
     * waits for a blast, a fire or a falling drop for one in which nothing happens.
     */
    public static void waitForServer(
            ClientGameTestContext context,
            TestServerContext server,
            Predicate<MinecraftServer> condition,
            int timeoutTicks,
            String description) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(server, "server");
        Objects.requireNonNull(condition, "condition");
        requirePositive(timeoutTicks, "timeoutTicks");
        for (int tick = 0; tick < timeoutTicks; tick++) {
            if (server.computeOnServer(condition::test)) {
                if (tick > 0) {
                    RecordingEvents.outcome(description);
                }
                return;
            }
            context.waitTick();
        }
        throw new AssertionError("The server never reached the stage's expected state: " + description);
    }

    public static void holdFor(ClientGameTestContext context, long millis) {
        Objects.requireNonNull(context, "context");
        if (millis < 0) {
            throw new IllegalArgumentException("millis must not be negative: " + millis);
        }
        if (ClientGameTestSpeed.isActive()) {
            // Fabric drops the ticks a slow frame missed, so only counted ticks are the ticks of this hold.
            context.waitTicks(holdTicks(millis));
            return;
        }
        long end = GameCapture.gameTimeMillis(Util.getMillis()) + millis;
        while (GameCapture.gameTimeMillis(Util.getMillis()) < end) {
            context.waitTick();
        }
    }

    static int holdTicks(long millis) {
        return Math.toIntExact(Math.ceilDiv(millis, SharedConstants.MILLIS_PER_TICK));
    }

    static boolean chunkWindowLoaded(int centreChunkX, int centreChunkZ, int radius, ChunkLoaded loaded) {
        for (int chunkX = centreChunkX - radius; chunkX <= centreChunkX + radius; chunkX++) {
            for (int chunkZ = centreChunkZ - radius; chunkZ <= centreChunkZ + radius; chunkZ++) {
                int dx = chunkX - centreChunkX;
                int dz = chunkZ - centreChunkZ;
                if (dx * dx + dz * dz > radius * radius) {
                    continue;
                }
                if (!loaded.isLoaded(chunkX, chunkZ)) {
                    return false;
                }
            }
        }
        return true;
    }

    @FunctionalInterface
    public interface ChunkLoaded {
        boolean isLoaded(int chunkX, int chunkZ);
    }

    private static void requirePositive(int value, String name) {
        if (value <= 0) {
            throw new IllegalArgumentException(name + " must be positive: " + value);
        }
    }
}
