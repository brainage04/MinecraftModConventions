package io.github.brainage04.fixture;

import io.github.brainage04.minecraftmodconventions.ClientGameTestSpeed;
import io.github.brainage04.minecraftmodconventions.ClientGameTestWaits;
import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Path;
import javax.imageio.ImageIO;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.SharedConstants;
import net.minecraft.core.SectionPos;
import net.minecraft.util.Util;
import net.minecraft.world.level.ChunkPos;

/** At 100 ticks per second: the same ticks in less time, and normal speed while chunks load. At 20: real time. */
public final class FastTest implements FabricClientGameTest {
    private static final int HOLD_MILLIS = 10_000;
    private static final int HOLD_TICKS = HOLD_MILLIS / SharedConstants.MILLIS_PER_TICK;
    private static final int NANOS_PER_MILLI = 1_000_000;
    private static final int LOAD_TICKS = 400;
    private static final int IDLE_TICKS = 5;
    private static final int LOOK_UP = -90;
    private static final int LOOK_DOWN = 90;

    static boolean isSelected() {
        return Boolean.getBoolean("fixture.fast");
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            ClientGameTestWaits.waitForWholeView(context, IDLE_TICKS, LOAD_TICKS);
            if (!isSelected()) {
                holdsInRealTime(context);
                return;
            }
            context.runOnClient(client -> {
                client.player.setYRot(0);
                client.levelExtractor.allChanged();
            });
            ClientGameTestWaits.waitForWholeView(context, IDLE_TICKS, LOAD_TICKS);
            check(context.computeOnClient(client -> client.levelRenderer.isSectionCompiledAndVisible(
                    client.player.getOnPos().north(2 * SectionPos.SECTION_SIZE), 0)),
                    "the fast test skipped drawing the section behind the player");
            holdsTheSameTicksInLessTime(context, world.getServer());
            screenshotShowsTheViewOfNow(context);
            loadsChunksAtNormalSpeed(context, world.getServer());
        }
    }

    private static void holdsInRealTime(ClientGameTestContext context) {
        // The clock that holdFor reads: another one can round to a millisecond less.
        long start = Util.getMillis();
        ClientGameTestWaits.holdFor(context, HOLD_MILLIS);
        long millis = Util.getMillis() - start;
        System.out.println("FAST_TEST held " + HOLD_MILLIS + " ms in " + millis + " ms at normal speed");
        check(!ClientGameTestSpeed.isFast(), "the test ran fast at 20 ticks per second");
        check(millis >= HOLD_MILLIS, "a hold of " + HOLD_MILLIS + " ms took " + millis + " ms at 20 ticks per second");
    }

    private static void holdsTheSameTicksInLessTime(ClientGameTestContext context, TestServerContext server) {
        int serverTick = server.computeOnServer(running -> running.getTickCount());
        long clientTick = context.computeOnClient(client -> client.player.tickCount);
        long start = System.nanoTime();
        ClientGameTestWaits.holdFor(context, HOLD_MILLIS);
        long millis = (System.nanoTime() - start) / NANOS_PER_MILLI;
        long clientTicks = context.computeOnClient(client -> client.player.tickCount) - clientTick;
        int serverTicks = server.computeOnServer(running -> running.getTickCount()) - serverTick;
        System.out.println("FAST_TEST held " + clientTicks + " client and " + serverTicks + " server ticks in " + millis + " ms");
        check(clientTicks == HOLD_TICKS, "the client ran " + clientTicks + " ticks in a hold of " + HOLD_TICKS);
        check(serverTicks == HOLD_TICKS, "the server ran " + serverTicks + " ticks in a hold of " + HOLD_TICKS);
        check(millis < HOLD_MILLIS, "a hold of " + HOLD_MILLIS + " ms took " + millis + " ms at 100 ticks per second");
    }

    private static void screenshotShowsTheViewOfNow(ClientGameTestContext context) {
        int ground = centre(context, LOOK_DOWN, "fast-ground");
        int sky = centre(context, LOOK_UP, "fast-sky");
        check(ground != sky, "the screenshot after a turn shows the view before it");
    }

    private static int centre(ClientGameTestContext context, int pitch, String name) {
        context.runOnClient(client -> {
            client.player.setXRot(pitch);
            client.player.xRotO = pitch;
        });
        Path file = context.takeScreenshot(name);
        try {
            var image = ImageIO.read(file.toFile());
            // Beside the crosshair.
            return image.getRGB(image.getWidth() / 3, image.getHeight() / 3);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    private static void loadsChunksAtNormalSpeed(ClientGameTestContext context, TestServerContext server) {
        server.runCommand("tp @a 5000 100 5000");
        boolean missingBefore = false;
        int missingTicks = 0;
        for (int tick = 0; tick < LOAD_TICKS; tick++) {
            context.waitTick();
            boolean missing = context.computeOnClient(client -> {
                ChunkPos centre = client.player.chunkPosition();
                int edge = client.options.getEffectiveRenderDistance() - 1;
                return client.level.getChunkSource().getChunkNow(centre.x() + edge, centre.z()) == null;
            });
            if (missing) {
                missingTicks++;
            }
            check(!(missing && missingBefore && ClientGameTestSpeed.isFast()), "the test ran fast while a chunk in view was missing");
            if (missingTicks > 0 && !missing && ClientGameTestSpeed.isFast()) {
                System.out.println("FAST_TEST waited " + missingTicks + " ticks for chunks at normal speed");
                return;
            }
            missingBefore = missing;
        }
        throw new AssertionError("after a teleport the test saw " + missingTicks + " ticks without chunks and never ran fast again");
    }
}
