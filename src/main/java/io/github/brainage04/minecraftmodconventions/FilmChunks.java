package io.github.brainage04.minecraftmodconventions;

import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;

/**
 * R13: once the first scene has started, no chunk may arrive near the player, nor be missing there during a scene. A film loads its whole area before that
 * and keeps it inside the view distance. Chunks that arrive at the far edge while the player travels don't count, nor
 * do farther ones behind the camera, which the film cannot show.
 */
public final class FilmChunks {
    private static final double NEAR_SHARE = 0.75D;
    // Around the player in every direction, since the camera can turn there or stand behind the player.
    private static final int AROUND_PLAYER = 6;
    // Half the width of a 16:9 picture at the widest FOV of 110, 68 degrees, and a chunk's own width.
    private static final double HALF_VIEW_DEGREES = 80.0D;

    private static ClientLevel filmed;
    private static volatile boolean stageBegan;

    private FilmChunks() {
    }

    /** Before a film and after it, so that a world the film has left can be freed. */
    static void forgetFilm() {
        filmed = null;
        stageBegan = false;
    }

    /**
     * The client holds one dimension at a time, so a film that changes it may load until its next stage starts. The test
     * thread calls this, and only the client thread may read the client.
     */
    static void beginStage() {
        stageBegan = true;
    }

    private static boolean isFilmed(Minecraft client) {
        if (stageBegan) {
            stageBegan = false;
            filmed = client.level;
        }
        return filmed != null && client.level == filmed && client.player != null;
    }

    public static void arrived(Minecraft client, int chunkX, int chunkZ) {
        if (!RuntimeChecks.isFilmActive() || !isFilmed(client)) {
            return;
        }
        ChunkPos player = client.player.chunkPosition();
        if (counts(chunkX - player.x(), chunkZ - player.z(), cameraYaw(client),
                client.options.getEffectiveRenderDistance())) {
            note(chunkX, chunkZ, player, "loaded");
        }
    }

    static void checkPresent(Minecraft client) {
        if (!isFilmed(client) || RecordingFaults.isNoted(RecordingFaults.Rule.R13)) {
            return;
        }
        ChunkPos player = client.player.chunkPosition();
        ClientLevel level = client.level;
        ChunkPos hole = hole((x, z) -> level.getChunkSource().getChunk(x, z, false) != null, player, cameraYaw(client),
                client.options.getEffectiveRenderDistance());
        if (hole != null) {
            note(hole.x(), hole.z(), player, "is missing");
        }
    }

    /** Whether the client holds every chunk the server sends to this place, a circle as in ChunkTrackingView. */
    static boolean isWholeViewLoaded(Minecraft client) {
        ChunkPos player = client.player.chunkPosition();
        int radius = client.options.getEffectiveRenderDistance() - 1;
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                if (Math.hypot(x, z) <= radius
                        && client.level.getChunkSource().getChunk(player.x() + x, player.z() + z, false) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    interface Loaded {
        boolean test(int chunkX, int chunkZ);
    }

    static ChunkPos hole(Loaded loaded, ChunkPos player, float yaw, int viewDistance) {
        int radius = Math.max(AROUND_PLAYER, Mth.ceil(NEAR_SHARE * viewDistance) - 1);
        for (int x = -radius; x <= radius; x++) {
            for (int z = -radius; z <= radius; z++) {
                if (!loaded.test(player.x() + x, player.z() + z) && counts(x, z, yaw, viewDistance)) {
                    return new ChunkPos(player.x() + x, player.z() + z);
                }
            }
        }
        return null;
    }

    private static float cameraYaw(Minecraft client) {
        return client.player.getYRot() + (client.options.getCameraType().isMirrored() ? 180.0F : 0.0F);
    }

    private static void note(int chunkX, int chunkZ, ChunkPos player, String what) {
        RecordingFaults.note(RecordingFaults.Rule.R13, String.format(Locale.ROOT, "chunk %d, %d %s %d chunks from the"
                + " player after the first scene had started; load the film's whole area before it and keep it within"
                + " the view distance", chunkX, chunkZ, what,
                Math.round(Math.hypot(chunkX - player.x(), chunkZ - player.z()))));
    }

    static boolean counts(int x, int z, float yaw, int viewDistance) {
        double away = Math.hypot(x, z);
        if (away <= AROUND_PLAYER) {
            return true;
        }
        boolean inView = Math.abs(Mth.wrapDegrees(PlayerActionGeometry.yawTo(x, z) - yaw)) <= HALF_VIEW_DEGREES;
        return inView && away < NEAR_SHARE * viewDistance;
    }
}
