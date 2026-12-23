package io.github.brainage04.minecraftmodconventions;

import net.minecraft.SharedConstants;

public final class ShowcaseStandard {
    public static final String OVERLAY_STANDARD_VERSION = "2";

    public static final int SCREEN_MARGIN = 5;
    public static final int PANEL_PADDING = 4;
    public static final int LINE_GAP = 2;

    public static final int SHOWCASE_WIDTH = 1920;
    public static final int SHOWCASE_HEIGHT = 1080;
    public static final int SHOWCASE_GUI_SCALE = 3;
    public static final int SHOWCASE_FPS = 60;
    public static final int DEFAULT_FOV = 70;

    /** One second, so that a viewer can look around before the first action of a scene and after the last one. */
    public static final int SCENARIO_PADDING_TICKS = SharedConstants.TICKS_PER_SECOND;
    public static final int END_OF_SCENARIO_FILLER_TICKS = SCENARIO_PADDING_TICKS;

    private ShowcaseStandard() {}
}
