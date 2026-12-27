package io.github.brainage04.fixture;

import io.github.brainage04.minecraftmodconventions.ClientGameTestServers;
import io.github.brainage04.minecraftmodconventions.RecordingView;
import java.util.Properties;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

/** Measures loading a nether scene with {@code CLIP_MEASURE=clip} or {@code noclip}. */
public final class ClipMeasureTest implements FabricClientGameTest {
    private static final int CLIP_Y = 64;
    private static final int VIEW_DISTANCE = 10;
    private static final int STABLE_TICKS = 40;
    private static final int MAX_TICKS = 1500;
    private static final int FRAME_SAMPLES = 150;
    private static final int NANOS_PER_MILLI = 1_000_000;
    private static final int BYTES_PER_MB = 1 << 20;

    @Override
    public void runTest(ClientGameTestContext context) {
        final String mode = System.getenv("CLIP_MEASURE");
        if (mode == null) {
            return;
        }
        final boolean clip = switch (mode) {
            case "clip" -> true;
            case "noclip" -> false;
            default -> throw new IllegalArgumentException("CLIP_MEASURE must be clip or noclip, got: " + mode);
        };
        Properties properties = ClientGameTestServers.flatServerProperties();
        properties.setProperty("view-distance", Integer.toString(VIEW_DISTANCE));
        ClientGameTestServers.withDedicatedServer(context, properties, "Measure", server -> {
            if (clip) {
                RecordingView.clipBelow(CLIP_Y);
                context.waitTicks(2);
            }
            int builds = BuildCount.BUILDS.get();
            long start = System.nanoTime();
            server.runCommand("gamemode spectator @a");
            server.runCommand("execute in minecraft:the_nether run tp @a 0 75 0 -45 25");
            int stable = 0;
            int ticks = 0;
            while (stable < STABLE_TICKS && ticks < MAX_TICKS) {
                context.waitTick();
                ticks++;
                boolean done = context.computeOnClient(client -> client.level != null
                        && client.level.dimension().identifier().getPath().equals("the_nether")
                        && client.levelRenderer.hasRenderedAllSections()
                        && client.levelRenderer.visibleSections().size() > 0);
                stable = done ? stable + 1 : 0;
            }
            long loadMs = (System.nanoTime() - start) / NANOS_PER_MILLI;
            int loadBuilds = BuildCount.BUILDS.get() - builds;
            long sumNs = 0;
            for (int i = 0; i < FRAME_SAMPLES; i++) {
                context.waitTick();
                sumNs += context.computeOnClient(client -> client.getFrameTimeNs());
            }
            long[] data = context.computeOnClient(client -> {
                long all = 0;
                long below = 0;
                for (int cx = -VIEW_DISTANCE; cx <= VIEW_DISTANCE; cx++) {
                    for (int cz = -VIEW_DISTANCE; cz <= VIEW_DISTANCE; cz++) {
                        LevelChunk chunk = client.level.getChunkSource().getChunkNow(cx, cz);
                        if (chunk == null) {
                            continue;
                        }
                        LevelChunkSection[] sections = chunk.getSections();
                        for (int i = 0; i < sections.length; i++) {
                            int size = sections[i].getSerializedSize();
                            all += size;
                            if (((chunk.getSectionYFromSectionIndex(i) << 4) + 15) < CLIP_Y) {
                                below += size;
                            }
                        }
                    }
                }
                System.gc();
                Runtime runtime = Runtime.getRuntime();
                return new long[] {all, below, runtime.totalMemory() - runtime.freeMemory()};
            });
            int withGeometry = context.computeOnClient(client -> {
                int n = 0;
                for (var section : client.levelRenderer.visibleSections()) {
                    if (section.getSectionMesh().hasRenderableLayers()) {
                        n++;
                    }
                }
                return n;
            });
            System.out.println("MEASURE mode=" + mode + " loadMs=" + loadMs + " loadTicks=" + ticks
                    + " loadBuilds=" + loadBuilds + " meanFrameMs=" + (sumNs / FRAME_SAMPLES / (double) NANOS_PER_MILLI)
                    + " heapMB=" + (data[2] / BYTES_PER_MB) + " chunkDataKB=" + (data[0] >> 10)
                    + " chunkDataBelowClipKB=" + (data[1] >> 10) + " sectionsWithGeometry=" + withGeometry);
            RecordingView.clearClip();
        });
    }
}
