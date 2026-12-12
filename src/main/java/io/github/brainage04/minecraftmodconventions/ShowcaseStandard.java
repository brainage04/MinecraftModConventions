package io.github.brainage04.minecraftmodconventions;

import net.minecraft.SharedConstants;

/**
 * Shared showcase recording constants. Kept free of Fabric API imports so NeoForge recording
 * runtimes can compile it directly.
 */
public final class ShowcaseStandard {
    /** Bump on any visible overlay change so delta-review manifests invalidate cached clips. */
    public static final String OVERLAY_STANDARD_VERSION = "2";

    public static final int SCREEN_MARGIN = 5;
    public static final int PANEL_PADDING = 4;
    public static final int LINE_GAP = 2;

    public static final int SHOWCASE_WIDTH = 1920;
    public static final int SHOWCASE_HEIGHT = 1080;
    public static final int SHOWCASE_GUI_SCALE = 3;
    public static final int SHOWCASE_FPS = 30;
    public static final int DEFAULT_FOV = 70;

    /** One-second end-of-scenario settle beat (20 ticks at vanilla's 20 TPS). */
    public static final int END_OF_SCENARIO_FILLER_TICKS = SharedConstants.TICKS_PER_SECOND;

    private ShowcaseStandard() {}
}
