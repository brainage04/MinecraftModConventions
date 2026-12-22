package io.github.brainage04.minecraftmodconventions;

import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ChunkPos;

/**
 * R13: once the first scene has started, no chunk may arrive near the player. A film loads its whole area before that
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

    private FilmChunks() {
    }

    static void beginFilm() {
        filmed = null;
    }

    /** The client holds one dimension at a time, so a film that changes it may load until its next stage starts. */
    static void beginStage(Minecraft client) {
        filmed = client == null ? null : client.level;
    }

    public static void arrived(Minecraft client, int chunkX, int chunkZ) {
        if (!RuntimeChecks.isFilmActive() || filmed == null || client.level != filmed || client.player == null) {
            return;
        }
        ChunkPos player = client.player.chunkPosition();
        RecordingFaults.note(RecordingFaults.Rule.R13, fault(chunkX, chunkZ, player.x(), player.z(),
                client.player.getYRot() + (client.options.getCameraType().isMirrored() ? 180.0F : 0.0F),
                client.options.getEffectiveRenderDistance()));
    }

    static String fault(int chunkX, int chunkZ, int playerX, int playerZ, float yaw, int viewDistance) {
        int away = Math.max(Math.abs(chunkX - playerX), Math.abs(chunkZ - playerZ));
        double towards = PlayerActionGeometry.yawTo(chunkX - playerX, chunkZ - playerZ);
        boolean inView = Math.abs(Mth.wrapDegrees(towards - yaw)) <= HALF_VIEW_DEGREES;
        return away <= AROUND_PLAYER || inView && away < NEAR_SHARE * viewDistance
                ? String.format(Locale.ROOT, "chunk %d, %d loaded %d chunks from the player after the first scene had"
                        + " started; load the film's whole area before it and keep it within the view distance of %d",
                        chunkX, chunkZ, away, viewDistance)
                : null;
    }
}
