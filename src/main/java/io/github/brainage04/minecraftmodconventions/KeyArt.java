package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;

import java.util.Map;
import java.util.function.ToIntFunction;

/** Draws the legends of {@link FilmKeyboard}: symbols, and the game's font. */
final class KeyArt {
    static final int PIXEL = 2;
    private static final int SHADOW = 0xFF3F3F3F;
    private static final int TRAILING_ADVANCE = 1;
    private static final int CAPITAL_ROWS = 7;

    private static final Map<String, String[]> SYMBOLS = Map.ofEntries(
            symbol("@up", "..#..", ".###.", "#####"), symbol("@down", "#####", ".###.", "..#.."),
            symbol("@left", "..#", ".##", "###", ".##", "..#"), symbol("@right", "#..", "##.", "###", "##.", "#.."),
            symbol("@back", "..#......", ".##......", "#########", ".##......", "..#......"),
            symbol("@tab", ".....#..#", ".....##.#", "#########", ".....##.#", ".....#..#"),
            symbol("@caps", "..#..", ".###.", "#####", "..#..", ".....", "#####"),
            symbol("@shift", "..#..", ".###.", "#####", "..#..", "..#.."),
            symbol("@enter", "........#", "..#.....#", ".##.....#", "#########", ".##......", "..#......"),
            symbol("@menu", "#######", ".......", "#######", ".......", "#######"),
            symbol("@win", "##.##", "##.##", ".....", "##.##", "##.##"),
            symbol("@print", "..###....", "#########", "#...#...#", "#..#.#..#", "#...#...#", "#########"),
            symbol("@pause", "##.##", "##.##", "##.##", "##.##", "##.##", "##.##", "##.##"),
            symbol("@scroll", "..#..", ".###.", "#####", "..#..", "..#..", "#####", ".###.", "..#.."),
            symbol("@insert", "##.##", "..#..", "..#..", "..#..", "..#..", "..#..", "##.##"),
            symbol("@home", "#######", "#......", "#.###..", "#.##...", "#.#.#..", "#....#.", "#.....#"),
            symbol("@end", "#.....#", ".#....#", "..#.#.#", "...##.#", "..###.#", "......#", "#######"),
            symbol("@pageup", "...#...", "..###..", ".#####.", "...#...", ".#####.", "...#...", ".#####.", "...#..."),
            symbol("@pagedown", "...#...", ".#####.", "...#...", ".#####.", "...#...", ".#####.", "..###..", "...#..."),
            symbol("@delete", "######...", "#.....#..", "#.#.#..#.", "#..#....#", "#.#.#..#.", "#.....#..", "######..."),
            symbol("@num", ".###.", "#...#", "#...#", "#####", "##.##", "#####"),
            symbol("@mode", "...#...", ".#...#.", "..###..", "#.###.#", "..###..", ".#...#.", "...#..."));

    private KeyArt() {
    }

    private static Map.Entry<String, String[]> symbol(String name, String... rows) {
        return Map.entry(name, rows);
    }

    static void draw(GuiGraphicsExtractor graphics, Font font, String label, int left, int top, int width, int height,
            int colour, boolean shadow) {
        if (label.isEmpty()) {
            return;
        }
        int x = left + Math.round((width - width(label, font::width)) / 2.0F);
        if (label.startsWith("@")) {
            String[] rows = SYMBOLS.get(label);
            dots(graphics, String.join("", rows), rows[0].length(), x,
                    top + Math.round((height - rows.length * PIXEL) / 2.0F), colour, shadow);
            return;
        }
        graphics.pose().pushMatrix();
        graphics.pose().translate(x, top + Math.round((height - CAPITAL_ROWS * PIXEL) / 2.0F));
        graphics.pose().scale(PIXEL, PIXEL);
        graphics.text(font, label, 0, 0, colour, shadow);
        graphics.pose().popMatrix();
    }

    /** The width of a legend's ink in video pixels. */
    static int width(String label, ToIntFunction<String> fontWidth) {
        return PIXEL * (label.startsWith("@") ? SYMBOLS.get(label)[0].length() : fontWidth.applyAsInt(label) - TRAILING_ADVANCE);
    }

    private static void dots(
            GuiGraphicsExtractor graphics, String dots, int width, int left, int top, int colour, boolean shadow) {
        if (shadow) {
            dots(graphics, dots, width, left + PIXEL, top + PIXEL, SHADOW);
        }
        dots(graphics, dots, width, left, top, colour);
    }

    /** Fills each horizontal run of dots at once. */
    private static void dots(GuiGraphicsExtractor graphics, String dots, int width, int left, int top, int colour) {
        for (int row = 0; row * width < dots.length(); row++) {
            for (int column = 0; column < width; column++) {
                int end = column;
                while (end < width && dots.charAt(row * width + end) == '#') {
                    end++;
                }
                if (end > column) {
                    graphics.fill(left + column * PIXEL, top + row * PIXEL, left + end * PIXEL, top + (row + 1) * PIXEL, colour);
                    column = end;
                }
            }
        }
    }
}
