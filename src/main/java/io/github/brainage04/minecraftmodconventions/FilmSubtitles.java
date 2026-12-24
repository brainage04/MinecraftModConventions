package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.Minecraft;

/** Keeps the game's subtitles, which start above the hotbar at the right edge, clear of the film's keyboard. */
public final class FilmSubtitles {
    /** From the middle of the lowest row to the GUI's bottom edge (SubtitleOverlay.java:87 in 26.3). */
    static final int VANILLA_BOTTOM = 35;
    static final int ROW_SPACING = 10;
    /** From a row's middle to the edge of its backdrop (SubtitleOverlay.java:89). */
    private static final int HALF_ROW = 5;
    private static final int RIGHT_MARGIN = 2;

    private static int[] drawn;

    private FilmSubtitles() {
    }

    /** The height of the middle of a row that the game puts at these coordinates. */
    public static float placeRow(float x, float y) {
        if (!ClientGameTestRecordingSession.isEnabled()) {
            return y;
        }
        Minecraft client = Minecraft.getInstance();
        int guiHeight = client.getWindow().getGuiScaledHeight();
        float placed = InputOverlay.isShownOnRight() ? y - lift(guiHeight, InputOverlay.top(client)) : y;
        noteDrawn(rowRect(client.getWindow().getGuiScaledWidth(), x, placed));
        return placed;
    }

    static int lift(int guiHeight, int keysTop) {
        return Math.max(0, guiHeight - VANILLA_BOTTOM + HALF_ROW - (keysTop - ShowcaseStandard.SCREEN_MARGIN));
    }

    /** Every row has the same width. */
    private static void noteDrawn(int[] row) {
        if (drawn != null) {
            int bottom = Math.max(row[1] + row[3], drawn[1] + drawn[3]);
            row[1] = Math.min(row[1], drawn[1]);
            row[3] = bottom - row[1];
        }
        drawn = row;
    }

    static int[] rowRect(int guiWidth, float x, float y) {
        int halfWidth = (int) (guiWidth - RIGHT_MARGIN - x);
        return new int[] {(int) x - halfWidth - 1, (int) y - HALF_ROW, 2 * (halfWidth + 1), 2 * HALF_ROW};
    }

    /** The rows drawn since the last call, or null without any. */
    static int[] takeRect() {
        int[] rect = drawn;
        drawn = null;
        return rect;
    }
}
