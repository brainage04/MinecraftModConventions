package io.github.brainage04.minecraftmodconventions;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.util.function.ToIntFunction;

/** The default font's widths, read from the game's own {@code ascii.png} as {@code BitmapProvider} reads them. */
final class GameFont {
    private static final int CELL = 8;
    private static final int COLUMNS = 16;
    private static final int SPACE_ADVANCE = 4;
    private static final BufferedImage ATLAS = atlas();
    static final ToIntFunction<String> WIDTH = text -> text.chars().map(GameFont::advance).sum();

    private GameFont() {
    }

    private static BufferedImage atlas() {
        try (InputStream in = GameFont.class.getClassLoader()
                .getResourceAsStream("assets/minecraft/textures/font/ascii.png")) {
            return ImageIO.read(in);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private static int advance(int ch) {
        if (ch == ' ') {
            return SPACE_ADVANCE;
        }
        if (ch >= COLUMNS * COLUMNS / 2) {
            throw new IllegalArgumentException("ascii.png has no glyph for " + (char) ch);
        }
        for (int x = CELL - 1; x >= 0; x--) {
            for (int y = 0; y < CELL; y++) {
                if ((ATLAS.getRGB(ch % COLUMNS * CELL + x, ch / COLUMNS * CELL + y) >>> 24) != 0) {
                    return x + 2;
                }
            }
        }
        throw new IllegalArgumentException("ascii.png has no glyph for " + (char) ch);
    }
}
