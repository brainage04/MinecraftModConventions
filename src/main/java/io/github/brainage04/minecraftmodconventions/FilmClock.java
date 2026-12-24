package io.github.brainage04.minecraftmodconventions;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.Reader;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

/** The box at the top centre where {@code scripts/film_clock.py} draws the stopwatch on the cut film. */
final class FilmClock {
    private static final String BOX = "/assets/minecraftmodconventions/film_clock.json";
    static final int WIDTH;
    static final int HEIGHT;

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

    static int[] rect(int guiWidth) {
        return new int[] {left(guiWidth), ShowcaseStandard.SCREEN_MARGIN, WIDTH, HEIGHT};
    }

    /** The widest a panel in a top corner can be with one margin to the screen's edge and one to the stopwatch. */
    static int mostPanelWidth(int guiWidth) {
        return left(guiWidth) - 2 * ShowcaseStandard.SCREEN_MARGIN;
    }

    private static int left(int guiWidth) {
        return (guiWidth - WIDTH) / 2;
    }
}
