package io.github.brainage04.minecraftmodconventions;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** The box right of the performance overlay's corner where {@code scripts/film_clock.py} draws the stopwatch on the cut film. */
final class FilmClock {
    private static final String BOX = "/assets/minecraftmodconventions/film_clock.json";
    static final int WIDTH;
    static final int HEIGHT;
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
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private FilmClock() {
    }

    /**
     * The left and top edge in video pixels, one margin right of a performance overlay of this width in the top left corner. Even,
     * because the cut film stores the colour of two columns at once and ffmpeg moves an overlay at an odd one.
     */
    static int[] place(int overlayWidth, int guiScale) {
        int left = (2 * ShowcaseStandard.SCREEN_MARGIN + overlayWidth) * guiScale;
        int top = ShowcaseStandard.SCREEN_MARGIN * guiScale;
        return new int[] {left + left % 2, top + top % 2};
    }

    /** The GUI pixels that the stopwatch covers. Its size follows the picture's height, not the GUI scale. */
    static int[] rect(int[] place, int guiHeight, int guiScale) {
        int scale = scale(guiHeight, guiScale);
        return InputOverlay.guiRect(new int[] {place[0], place[1], WIDTH * scale, HEIGHT * scale}, guiScale);
    }

    private static int scale(int guiHeight, int guiScale) {
        return Math.max(1, Math.round((float) guiHeight * guiScale / ROWS));
    }

    /** The widest that the panels in both top corners can be with the stopwatch and its margins between them. */
    static int mostPanelWidth(int guiWidth, int guiHeight, int guiScale) {
        int width = Math.ceilDiv(WIDTH * scale(guiHeight, guiScale), guiScale);
        return (guiWidth - width) / 2 - 2 * ShowcaseStandard.SCREEN_MARGIN;
    }
}
