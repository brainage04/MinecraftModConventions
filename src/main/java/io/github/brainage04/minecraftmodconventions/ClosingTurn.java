package io.github.brainage04.minecraftmodconventions;

import java.util.Locale;

/**
 * R22: the camera does not turn after a scene's last input. The result is in the picture where the player acts, or the
 * scene stands somewhere else. Client thread only.
 */
final class ClosingTurn {
    private static final double VISIBLE_DEGREES = 0.1D;

    private static double degrees;
    private static boolean allowed;

    private ClosingTurn() {
    }

    static void beginStage() {
        degrees = 0.0D;
        allowed = false;
    }

    static void allow() {
        allowed = true;
    }

    static void turned(double by) {
        if (RuntimeChecks.isStageOpen() && by >= VISIBLE_DEGREES) {
            degrees = Math.max(degrees, by);
        }
    }

    static void input() {
        degrees = 0.0D;
    }

    static String fault() {
        return degrees == 0.0D || allowed ? null
                : String.format(Locale.ROOT, "the camera turns by %.1f degrees after the scene's last input.", degrees)
                        + " Stand or aim so that the result is in the picture from the start, or name the reason with"
                        + " ClientGameTestStages.allowClosingTurn(context, \"<what it shows>\", \"<reason>\")";
    }
}
