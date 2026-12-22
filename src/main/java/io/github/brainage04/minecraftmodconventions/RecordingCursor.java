package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;

/** The arrow a recording draws at the mouse: at the video's own resolution, not the GUI's. */
final class RecordingCursor {
    private static final Identifier TEXTURE =
            Identifier.fromNamespaceAndPath("minecraftmodconventions", "recording_cursor");

    private static final double OUTLINE = 2.5D;
    static final int MARGIN = 4;
    static final int SIZE = 48;
    private static final int SAMPLES = 8;

    /** The arrow's corners in pixels of a 1080p video, from its tip at 0, 0. */
    private static final double[][] CORNERS = {
        {0, 0}, {0, 29}, {6.8, 23.2}, {11.6, 34.2}, {17, 31.8}, {12.2, 21}, {21, 21}
    };

    private static boolean registered;
    private static int seenTick = -1;
    private static double fromX;
    private static double fromY;
    private static double toX;
    private static double toY;

    private RecordingCursor() {
    }

    /** Forgets the last position, so that the arrow does not glide in from an earlier screen. */
    static void reset() {
        seenTick = -1;
    }

    static void render(GuiGraphicsExtractor graphics, Minecraft client) {
        if (!registered) {
            client.getTextureManager().register(TEXTURE, new DynamicTexture(() -> "recording cursor", image()));
            registered = true;
        }
        // Scripted input moves the mouse once a tick. The arrow glides between those positions.
        int tick = RuntimeChecks.clientTicks();
        double x = client.mouseHandler.xpos();
        double y = client.mouseHandler.ypos();
        if (tick != seenTick) {
            boolean follows = tick == seenTick + 1 && seenTick >= 0;
            fromX = follows ? toX : x;
            fromY = follows ? toY : y;
            seenTick = tick;
        }
        toX = x;
        toY = y;
        float partialTick = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
        Window window = client.getWindow();
        float guiPerPixel = (float) window.getGuiScaledWidth() / window.getScreenWidth();
        graphics.pose().pushMatrix();
        graphics.pose().translate(
                Math.round(Mth.lerp(partialTick, fromX, toX)) * guiPerPixel,
                Math.round(Mth.lerp(partialTick, fromY, toY)) * guiPerPixel);
        graphics.pose().scale(guiPerPixel, guiPerPixel);
        graphics.blit(RenderPipelines.GUI_TEXTURED, TEXTURE, -MARGIN, -MARGIN, 0.0F, 0.0F, SIZE, SIZE, SIZE, SIZE);
        graphics.pose().popMatrix();
    }

    private static NativeImage image() {
        NativeImage image = new NativeImage(SIZE, SIZE, true);
        for (int y = 0; y < SIZE; y++) {
            for (int x = 0; x < SIZE; x++) {
                image.setPixel(x, y, colour(x - MARGIN, y - MARGIN));
            }
        }
        return image;
    }

    /** The colour of the pixel whose top left corner is {@code x, y} from the tip: black in a white line. */
    static int colour(int x, int y) {
        int black = 0;
        int white = 0;
        for (int row = 0; row < SAMPLES; row++) {
            for (int column = 0; column < SAMPLES; column++) {
                double sampleX = x + (column + 0.5D) / SAMPLES;
                double sampleY = y + (row + 0.5D) / SAMPLES;
                if (inside(sampleX, sampleY)) {
                    black++;
                } else if (distanceToEdge(sampleX, sampleY) <= OUTLINE) {
                    white++;
                }
            }
        }
        int covered = black + white;
        if (covered == 0) {
            return 0;
        }
        int shade = 255 * white / covered;
        return ARGB.color(255 * covered / (SAMPLES * SAMPLES), shade, shade, shade);
    }

    private static boolean inside(double x, double y) {
        boolean inside = false;
        for (int index = 0; index < CORNERS.length; index++) {
            double[] from = CORNERS[index];
            double[] to = CORNERS[(index + 1) % CORNERS.length];
            if (from[1] > y != to[1] > y && x < (to[0] - from[0]) * (y - from[1]) / (to[1] - from[1]) + from[0]) {
                inside = !inside;
            }
        }
        return inside;
    }

    private static double distanceToEdge(double x, double y) {
        double nearest = Double.MAX_VALUE;
        for (int index = 0; index < CORNERS.length; index++) {
            double[] from = CORNERS[index];
            double[] to = CORNERS[(index + 1) % CORNERS.length];
            double edgeX = to[0] - from[0];
            double edgeY = to[1] - from[1];
            double along = Math.clamp(
                    ((x - from[0]) * edgeX + (y - from[1]) * edgeY) / (edgeX * edgeX + edgeY * edgeY), 0.0D, 1.0D);
            nearest = Math.min(nearest, Math.hypot(x - from[0] - along * edgeX, y - from[1] - along * edgeY));
        }
        return nearest;
    }
}
