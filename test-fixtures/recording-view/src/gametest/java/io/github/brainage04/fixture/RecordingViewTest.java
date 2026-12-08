package io.github.brainage04.fixture;

import io.github.brainage04.minecraftmodconventions.ClientGameTestServers;
import io.github.brainage04.minecraftmodconventions.GameTestRecorderEnvironment;
import io.github.brainage04.minecraftmodconventions.RecordingView;
import java.util.Properties;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;

/**
 * Runs with the mixins of the recording view applied (a recording) or not (a plain run) and checks
 * what the game does: the fog distances, the blindness fog and the chunk sections below a clip.
 */
public final class RecordingViewTest implements FabricClientGameTest {
    private static final int CLIP_Y = 64;
    private static final int SETTLE_TICKS = 200;
    private static final int VIEW_DISTANCE = 10;
    private static final int RENDER_DISTANCE = 12;
    private static final int SPAWN_Y = 75;

    private static FogData fog(ClientGameTestContext context) {
        return context.computeOnClient(client -> {
            FogRenderer renderer = new FogRenderer();
            try {
                return renderer.setupFog(
                        client.gameRenderer.mainCamera(),
                        RENDER_DISTANCE, client.getDeltaTracker(), 0f, client.level);
            } finally {
                renderer.close();
            }
        });
    }

    private static int sectionsWithGeometryBelow(ClientGameTestContext context, int y) {
        return context.computeOnClient(client -> {
            int count = 0;
            for (var section : client.levelRenderer.visibleSections()) {
                if (section.getRenderOrigin().getY() + 15 < y && section.getSectionMesh().hasRenderableLayers()) {
                    count++;
                }
            }
            return count;
        });
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (System.getenv("CLIP_MEASURE") != null) {
            return;
        }
        boolean recording = GameTestRecorderEnvironment.isFilm();
        Properties properties = ClientGameTestServers.flatServerProperties();
        properties.setProperty("view-distance", Integer.toString(VIEW_DISTANCE));
        ClientGameTestServers.withDedicatedServer(context, properties, "View", server -> {
            server.runCommand("gamemode spectator @a");
            server.runCommand("execute in minecraft:the_nether run tp @a 0 " + SPAWN_Y + " 0 -45 25");
            context.waitTicks(SETTLE_TICKS);

            FogData air = fog(context);
            System.out.println("VIEW recording=" + recording + " airEnd=" + air.environmentalEnd + " renderEnd="
                    + air.renderDistanceEnd + " skyEnd=" + air.skyEnd);
            check(recording == (air.environmentalEnd == Float.MAX_VALUE), "atmospheric fog off exactly in a recording");
            check(recording == (air.renderDistanceEnd == Float.MAX_VALUE), "render distance fog off exactly in a recording");

            int below = sectionsWithGeometryBelow(context, CLIP_Y);
            check(below > 0, "the nether has sections below y " + CLIP_Y + " before the clip");
            RecordingView.clipBelow(CLIP_Y);
            context.waitTicks(SETTLE_TICKS);
            int clipped = sectionsWithGeometryBelow(context, CLIP_Y);
            System.out.println("VIEW sectionsWithGeometryBelow before=" + below + " after=" + clipped);
            check(recording ? clipped == 0 : clipped > 0, "sections below the clip have geometry exactly outside a recording");
            RecordingView.clearClip();
            context.waitTicks(SETTLE_TICKS);
            check(sectionsWithGeometryBelow(context, CLIP_Y) > 0, "sections below the clip come back");

            server.runCommand("effect give @a minecraft:blindness 60 0 true");
            context.waitTicks(40);
            FogData blind = fog(context);
            System.out.println("VIEW blindEnd=" + blind.environmentalEnd);
            check(blind.environmentalEnd != Float.MAX_VALUE, "blindness fog stays in a recording");
        });
    }
}
