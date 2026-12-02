package io.github.brainage04.minecraftmodconventions;

/** The values a launched client holds in a test: every setting at its profile value, the launch settings at a number of the test's own. */
final class FilmProfileTestValues {
    static final long LAUNCH_GUI_SCALE = 3;
    static final long LAUNCH_RENDER_DISTANCE = 12;
    static final long DRIFTED_FOV = 30;
    static final long DRIFTED_FOV_AGAIN = 31;

    private FilmProfileTestValues() {
    }

    static long[] launched() {
        long[] values = new long[FilmProfile.COUNT];
        for (FilmProfile setting : FilmProfile.ALL) {
            values[setting.ordinal()] = setting.heldFromLaunch() ? LAUNCH_RENDER_DISTANCE : setting.value();
        }
        values[FilmProfile.GUI_SCALE.ordinal()] = LAUNCH_GUI_SCALE;
        return values;
    }
}
