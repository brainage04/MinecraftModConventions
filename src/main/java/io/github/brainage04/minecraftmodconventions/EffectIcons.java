package io.github.brainage04.minecraftmodconventions;

/** Keeps the caption panel under the status effect icons for as long as the game draws them. Render thread only. */
public final class EffectIcons {
    // The height of an icon's background, Hud.java:518-520 in 26.3.
    private static final int ICON_HEIGHT = 24;
    private static int bottom;

    private EffectIcons() {
    }

    /** An icon was drawn in this frame, at this height. */
    public static void drawnAt(int y) {
        bottom = Math.max(bottom, y + ICON_HEIGHT);
    }

    /** Where the caption panel starts in this frame. The next frame starts without icons. */
    static int takeCaptionTop() {
        int top = bottom + ShowcaseStandard.SCREEN_MARGIN;
        bottom = 0;
        return top;
    }
}
