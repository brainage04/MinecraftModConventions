package io.github.brainage04.minecraftmodconventions;

/**
 * Shared showcase recording standard: HUD margins, overlay padding, resolution, GUI scale,
 * capture frame rate, default lens FOV, end-of-scenario filler length, and the overlay standard
 * version used by delta-review pipelines to invalidate cached scenario clips when the overlay
 * changes.
 *
 * <p>Kept free of Fabric API imports so NeoForge recording runtimes can compile it directly.
 */
public final class ShowcaseStandard {
    /** Version of MMC's showcase overlay layout and rendering; bump on any visible overlay change. */
    public static final String OVERLAY_STANDARD_VERSION = "2";

    /** Shared outer margin from every screen edge, in GUI pixels, for all recording HUD panels. */
    public static final int SCREEN_MARGIN = 5;

    /** Shared inner padding inside every recording HUD panel, in GUI pixels. */
    public static final int PANEL_PADDING = 4;

    /** Shared vertical gap between text lines and stacked HUD panels, in GUI pixels. */
    public static final int LINE_GAP = 2;

    /** Standard showcase recording width, in video pixels. */
    public static final int SHOWCASE_WIDTH = 1920;

    /** Standard showcase recording height, in video pixels. */
    public static final int SHOWCASE_HEIGHT = 1080;

    /** Standard showcase GUI scale (640x360 GUI at 1920x1080). */
    public static final int SHOWCASE_GUI_SCALE = 3;

    /** Standard showcase capture rate, in frames per second. */
    public static final int SHOWCASE_FPS = 30;

    /** Standard showcase lens FOV (Minecraft's default). */
    public static final int DEFAULT_FOV = 70;

    /**
     * Standard 1.0-second end-of-scenario filler hold, in client ticks (20 ticks at 20 TPS), so
     * every scenario ends with the same readable settle beat before cutting to the next scenario.
     */
    public static final int END_OF_SCENARIO_FILLER_TICKS = 20;

    private ShowcaseStandard() {}
}
