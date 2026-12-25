package io.github.brainage04.minecraftmodconventions;

import java.util.Locale;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ChunkTrackingView;
import net.minecraft.world.level.ChunkPos;

public final class FilmChunks {

    private static ClientLevel filmed;
    private static volatile boolean stageBegan;
    private static boolean arrivalsAllowed;

    private FilmChunks() {
    }

    /** Before a film and after it, so that a world the film has left can be freed. */
    static void forgetFilm() {
        filmed = null;
        stageBegan = false;
        arrivalsAllowed = false;
    }

    static void allowArrivals() {
        arrivalsAllowed = true;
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
        if (!RuntimeChecks.isFilmActive() || arrivalsAllowed || !isFilmed(client)) {
            return;
        }
        ChunkPos player = client.player.chunkPosition();
        if (ChunkTrackingView.isInViewDistance(player.x(), player.z(), client.options.getEffectiveRenderDistance(),
                chunkX, chunkZ)) {
            note(chunkX, chunkZ, player, "loaded");
        }
    }

    public static void firstMesh(long section) {
        if (!RuntimeChecks.isStageOpen()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        client.execute(() -> {
            if (arrivalsAllowed || !isFilmed(client) || RecordingFaults.isNoted(RecordingFaults.Rule.R13)) {
                return;
            }
            ChunkPos player = client.player.chunkPosition();
            int x = SectionPos.x(section);
            int z = SectionPos.z(section);
            if (ChunkTrackingView.isInViewDistance(player.x(), player.z(), client.options.getEffectiveRenderDistance(), x, z)) {
                note(x, z, player, "first built section " + SectionPos.y(section));
            }
        });
    }

    static void checkPresent(Minecraft client) {
        if (!isFilmed(client) || RecordingFaults.isNoted(RecordingFaults.Rule.R13)) {
            return;
        }
        ChunkPos player = client.player.chunkPosition();
        ChunkPos hole = missingChunk(client, player, false);
        if (hole != null) {
            note(hole.x(), hole.z(), player, "is missing");
        }
    }

    /**
     * The outermost chunks in view are drawn only once their neighbours have arrived (SectionUpdateTracker.java:42),
     * so the server sends one ring more than the view.
     */
    static boolean isWholeViewLoaded(Minecraft client) {
        return missingChunk(client, client.player.chunkPosition(), true) == null;
    }

    private static ChunkPos missingChunk(Minecraft client, ChunkPos player, boolean withNeighbours) {
        var source = client.level.getChunkSource();
        return hole((x, z) -> source.getChunk(x, z, false) != null, player, client.options.getEffectiveRenderDistance(),
                withNeighbours);
    }

    interface Loaded {
        boolean test(int chunkX, int chunkZ);
    }

    static ChunkPos hole(Loaded loaded, ChunkPos player, int viewDistance, boolean withNeighbours) {
        int reach = viewDistance + 1;
        for (int x = player.x() - reach; x <= player.x() + reach; x++) {
            for (int z = player.z() - reach; z <= player.z() + reach; z++) {
                if (ChunkTrackingView.isWithinDistance(player.x(), player.z(), viewDistance, x, z, withNeighbours)
                        && !loaded.test(x, z)) {
                    return new ChunkPos(x, z);
                }
            }
        }
        return null;
    }

    private static void note(int chunkX, int chunkZ, ChunkPos player, String what) {
        RecordingFaults.note(RecordingFaults.Rule.R13, String.format(Locale.ROOT, "chunk %d, %d %s %d chunks from the"
                + " player after the first scene had started; load the film's whole area before it and keep it within"
                + " the view distance", chunkX, chunkZ, what,
                Math.round(Math.hypot(chunkX - player.x(), chunkZ - player.z()))));
    }
}
