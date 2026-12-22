package io.github.brainage04.minecraftmodconventions;

import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/**
 * R13: once the first scene has started, no chunk may arrive near the player. A film loads its whole area before that
 * and keeps it inside the view distance. Chunks that arrive at the far edge while the player travels don't count, nor
 * do chunks without a block, which the film cannot show.
 */
public final class FilmChunks {
    private static final double NEAR_SHARE = 0.75D;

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
        LevelChunk chunk = filmed.getChunkSource().getChunk(chunkX, chunkZ, false);
        if (chunk == null || !hasBlocks(chunk)) {
            return;
        }
        ChunkPos player = client.player.chunkPosition();
        RecordingFaults.note(RecordingFaults.Rule.R13, fault(chunkX, chunkZ, player.x(), player.z(),
                client.options.getEffectiveRenderDistance()));
    }

    private static boolean hasBlocks(LevelChunk chunk) {
        for (LevelChunkSection section : chunk.getSections()) {
            if (!section.hasOnlyAir()) {
                return true;
            }
        }
        return false;
    }

    static String fault(int chunkX, int chunkZ, int playerX, int playerZ, int viewDistance) {
        int away = Math.max(Math.abs(chunkX - playerX), Math.abs(chunkZ - playerZ));
        return away < NEAR_SHARE * viewDistance
                ? String.format(Locale.ROOT, "chunk %d, %d loaded %d chunks from the player after the first scene had"
                        + " started; load the film's whole area before it and keep it within the view distance of %d",
                        chunkX, chunkZ, away, viewDistance)
                : null;
    }
}
