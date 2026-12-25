package io.github.brainage04.minecraftmodconventions;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.client.Minecraft;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** The box below the top centre where {@code scripts/film_clock.py} draws the stopwatch on the cut film. */
final class FilmClock {
    private static final String BOX = "/assets/minecraftmodconventions/film_clock.json";
    static final int WIDTH;
    static final int HEIGHT;
    private static final int TOP;
    /** The height of the picture that is one step of the script's scale (film_clock.py, CLOCK_ROWS). */
    private static final int ROWS = 360;

    static {
        try (InputStream in = FilmClock.class.getResourceAsStream(BOX)) {
            if (in == null) {
                throw new IllegalStateException("The jar has no " + BOX);
            }
            Reader reader = new InputStreamReader(in, StandardCharsets.UTF_8);
            JsonObject box = JsonParser.parseReader(reader).getAsJsonObject();
            WIDTH = box.get("width").getAsInt();
            HEIGHT = box.get("height").getAsInt();
            TOP = box.get("top").getAsInt();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private FilmClock() {
    }

    /** The GUI pixels that the stopwatch covers. Its size follows the picture's height, not the GUI scale. */
    static int[] rect(int guiWidth, int guiHeight, int guiScale) {
        int scale = Math.max(1, Math.round((float) guiHeight * guiScale / ROWS));
        return InputOverlay.guiRect(new int[] {(guiWidth * guiScale - WIDTH * scale) / 2, TOP * scale, WIDTH * scale, HEIGHT * scale},
                guiScale);
    }

    static int[] rect(Minecraft client) {
        Window window = client.getWindow();
        return rect(window.getGuiScaledWidth(), window.getGuiScaledHeight(), window.getGuiScale());
    }

    /** The widest a panel in a top corner can be with one margin to the screen's edge and one to the stopwatch. */
    static int mostPanelWidth(int[] clock) {
        return clock[0] - 2 * ShowcaseStandard.SCREEN_MARGIN;
    }
}
