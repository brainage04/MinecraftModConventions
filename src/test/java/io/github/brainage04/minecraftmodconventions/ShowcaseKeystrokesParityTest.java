package io.github.brainage04.minecraftmodconventions;

import net.minecraft.SharedConstants;
import org.junit.jupiter.api.Test;

import javax.imageio.ImageIO;
import java.awt.image.BufferedImage;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pixel-level and cross-module parity checks for the unified showcase standard:
 * pressed keystrokes have zero drop shadow, WASD glyphs centre to the exact pixel,
 * modifier labels are uppercase SHIFT and CTRL, and HUD padding and recording settings
 * stay aligned across Java runtime, Gradle plugin options, and Python verification scripts.
 */
class ShowcaseKeystrokesParityTest {
    private static final int ATLAS_CELL = 8;
    private static final int SPACE_ADVANCE = 4;
    private static final int INK_TO_ADVANCE = 2;
    private static final int LINE_HEIGHT = 9;
    private static final int SHADOW_SENTINEL_RGB = 0xFF3F3F3F;
    private static final int UNPRESSED_BG_RGB = 0xFF101010;
    private static final int PRESSED_BG_RGB = 0xFFD0D0D0;
    private static final String[] ASCII_ROWS = {
        "", "", " !\"#$%&'()*+,-./", "0123456789:;<=>?",
        "@ABCDEFGHIJKLMNO", "PQRSTUVWXYZ[\\]^_", "`abcdefghijklmno", "pqrstuvwxyz{|}~ "
    };

    @Test
    void pressedCapsRasterizeWithZeroDropShadowAndExactPixelCentering() throws IOException {
        BufferedImage atlas = loadAsciiAtlas();
        List<InputOverlay.Cap> caps = InputOverlay.caps(InputOverlayLayoutTest.FONT_WIDTH);

        for (String id : List.of("forward", "left", "back", "right", "sneak", "sprint", "attack", "use")) {
            InputOverlay.Cap cap = caps.stream().filter(c -> c.id().equals(id)).findFirst().orElseThrow();
            assertFalse(InputOverlay.textShadow(1.0F), "Pressed key must disable drop shadow");
            assertEquals(0xFF000000, InputOverlay.textColour(1.0F), "Pressed key text must be pure black");

            BufferedImage pressed = rasterizeCap(atlas, cap, 1.0F);
            int shadowPixels = countColor(pressed, SHADOW_SENTINEL_RGB);
            assertEquals(0, shadowPixels, cap.label() + " pressed cap drew shadow pixels");

            int[] bounds = inkBounds(pressed, InputOverlay.textColour(1.0F));
            assertNotNull(bounds, cap.label() + " drew no ink pixels");
            int leftMargin = bounds[0];
            int rightMargin = cap.width() - 1 - bounds[2];
            int topMargin = bounds[1];
            int bottomMargin = cap.height() - 1 - bounds[3];

            assertEquals(leftMargin, rightMargin,
                    cap.label() + " horizontal centering drift: left=" + leftMargin + " right=" + rightMargin);
            assertEquals(topMargin, bottomMargin,
                    cap.label() + " vertical centering drift: top=" + topMargin + " bottom=" + bottomMargin);

            if (List.of("forward", "left", "back", "right").contains(id)) {
                assertEquals(8, leftMargin, cap.label() + " WASD left margin must be exact 8px in 21px cap");
                assertEquals(8, rightMargin, cap.label() + " WASD right margin must be exact 8px in 21px cap");
                assertEquals(7, topMargin, cap.label() + " WASD top margin must be exact 7px in 21px cap");
                assertEquals(7, bottomMargin, cap.label() + " WASD bottom margin must be exact 7px in 21px cap");
            }

            BufferedImage unpressed = rasterizeCap(atlas, cap, 0.0F);
            assertTrue(countColor(unpressed, SHADOW_SENTINEL_RGB) > 0,
                    cap.label() + " unpressed white text should keep its drop shadow");
        }
    }

    @Test
    void modifierLabelsAreUppercaseShiftAndCtrl() {
        List<InputOverlay.Cap> caps = InputOverlay.caps(InputOverlayLayoutTest.FONT_WIDTH);
        String sneak = caps.stream().filter(c -> c.id().equals("sneak")).findFirst().orElseThrow().label();
        String sprint = caps.stream().filter(c -> c.id().equals("sprint")).findFirst().orElseThrow().label();

        assertEquals("SHIFT", sneak);
        assertEquals("CTRL", sprint);
    }

    @Test
    void hudAndOverlayShareSingleShowcaseStandardConstants() throws IOException {
        assertEquals(ShowcaseStandard.SCREEN_MARGIN, InputOverlay.SCREEN_MARGIN);
        assertEquals(ShowcaseStandard.DEFAULT_FOV, (int) FilmProfile.FOV.value());
        assertEquals(SharedConstants.TICKS_PER_SECOND / 2, ShowcaseStandard.END_OF_SCENARIO_FILLER_TICKS);

        String optionsSource = Files.readString(Path.of(
                "gradle-plugin/production-gametests/src/main/java/io/github/brainage04/"
                        + "minecraftmodconventions/gradle/production/ClientGameTestOptions.java"));
        assertEquals(
                ShowcaseStandard.SHOWCASE_WIDTH + "x" + ShowcaseStandard.SHOWCASE_HEIGHT + "x24",
                matchGroup(optionsSource, "DEFAULT_RECORDER_SCREEN = \"([^\"]+)\""));
        assertEquals(
                Integer.toString(ShowcaseStandard.SHOWCASE_FPS),
                matchGroup(optionsSource, "DEFAULT_CAPTURE_FPS = (\\d+)"));
        assertEquals(
                Integer.toString(ShowcaseStandard.SHOWCASE_GUI_SCALE),
                matchGroup(optionsSource, "SHOWCASE_GUI_SCALE = \"(\\d+)\""));

        String flipbookSource = Files.readString(Path.of("scripts/flipbook.py"));
        assertEquals(
                Integer.toString(ShowcaseStandard.SHOWCASE_GUI_SCALE),
                matchGroup(flipbookSource, "(?m)^RECORDING_GUI_SCALE = (\\d+)$"));
        assertEquals(
                Integer.toString(ShowcaseStandard.SCREEN_MARGIN),
                matchGroup(flipbookSource, "(?m)^SCREEN_MARGIN = (\\d+)$"));

        String verifySource = Files.readString(Path.of("scripts/verify_recording.py"));
        assertEquals(
                Integer.toString(ShowcaseStandard.SHOWCASE_WIDTH),
                matchGroup(verifySource, "(?m)^SHOWCASE_WIDTH = (\\d+)$"));
        assertEquals(
                Integer.toString(ShowcaseStandard.SHOWCASE_HEIGHT),
                matchGroup(verifySource, "(?m)^SHOWCASE_HEIGHT = (\\d+)$"));
        assertEquals(
                Integer.toString(ShowcaseStandard.SHOWCASE_FPS),
                matchGroup(verifySource, "(?m)^SHOWCASE_FPS = (\\d+)$"));
        assertEquals(
                Integer.toString(ShowcaseStandard.SHOWCASE_GUI_SCALE),
                matchGroup(verifySource, "(?m)^SHOWCASE_GUI_SCALE = (\\d+)$"));
        assertEquals(
                Integer.toString(ShowcaseStandard.DEFAULT_FOV),
                matchGroup(verifySource, "(?m)^SHOWCASE_FOV = (\\d+)$"));
        assertEquals(
                ShowcaseStandard.OVERLAY_STANDARD_VERSION,
                matchGroup(verifySource, "(?m)^OVERLAY_STANDARD_VERSION = \"([^\"]+)\"$"));

        String deltaSource = Files.readString(Path.of("scripts/delta_film.py"));
        assertEquals(
                ShowcaseStandard.OVERLAY_STANDARD_VERSION,
                matchGroup(deltaSource, "(?m)^OVERLAY_STANDARD_VERSION = \"([^\"]+)\"$"));
    }

    private static String matchGroup(String source, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(source);
        assertTrue(matcher.find(), "Missing expected constant pattern: " + regex);
        return matcher.group(1);
    }

    private static BufferedImage loadAsciiAtlas() throws IOException {
        try (InputStream in = ShowcaseKeystrokesParityTest.class.getClassLoader()
                .getResourceAsStream("assets/minecraft/textures/font/ascii.png")) {
            assertNotNull(in, "ascii.png is not on the test classpath");
            return ImageIO.read(in);
        }
    }

    private static BufferedImage rasterizeCap(BufferedImage atlas, InputOverlay.Cap cap, float progress) {
        BufferedImage image = new BufferedImage(cap.width(), cap.height(), BufferedImage.TYPE_INT_ARGB);
        int bg = progress >= 0.5F ? PRESSED_BG_RGB : UNPRESSED_BG_RGB;
        for (int y = 0; y < cap.height(); y++) {
            for (int x = 0; x < cap.width(); x++) {
                image.setRGB(x, y, bg);
            }
        }
        int textWidth = InputOverlayLayoutTest.FONT_WIDTH.applyAsInt(cap.label());
        int startX = InputOverlay.labelX(cap.width(), textWidth);
        int startY = InputOverlay.labelY(cap.height(), LINE_HEIGHT);
        int textRgb = InputOverlay.textColour(progress);
        boolean shadow = InputOverlay.textShadow(progress);

        int cursorX = startX;
        for (char ch : cap.label().toCharArray()) {
            if (ch == ' ') {
                cursorX += SPACE_ADVANCE;
                continue;
            }
            int[] pos = glyphCell(ch);
            int maxInkX = -1;
            for (int gy = 0; gy < ATLAS_CELL; gy++) {
                for (int gx = 0; gx < ATLAS_CELL; gx++) {
                    int pixel = atlas.getRGB(pos[1] * ATLAS_CELL + gx, pos[0] * ATLAS_CELL + gy);
                    if ((pixel >>> 24) != 0) {
                        maxInkX = Math.max(maxInkX, gx);
                        if (shadow) {
                            setPixel(image, cursorX + gx + 1, startY + gy + 1, SHADOW_SENTINEL_RGB);
                        }
                    }
                }
            }
            for (int gy = 0; gy < ATLAS_CELL; gy++) {
                for (int gx = 0; gx < ATLAS_CELL; gx++) {
                    int pixel = atlas.getRGB(pos[1] * ATLAS_CELL + gx, pos[0] * ATLAS_CELL + gy);
                    if ((pixel >>> 24) != 0) {
                        setPixel(image, cursorX + gx, startY + gy, textRgb);
                    }
                }
            }
            cursorX += maxInkX + INK_TO_ADVANCE;
        }
        return image;
    }

    private static void setPixel(BufferedImage image, int x, int y, int rgb) {
        if (x >= 0 && x < image.getWidth() && y >= 0 && y < image.getHeight()) {
            image.setRGB(x, y, rgb);
        }
    }

    private static int[] glyphCell(char ch) {
        for (int row = 0; row < ASCII_ROWS.length; row++) {
            int col = ASCII_ROWS[row].indexOf(ch);
            if (col >= 0) {
                return new int[] {row, col};
            }
        }
        throw new IllegalArgumentException("No glyph for " + ch);
    }

    private static int countColor(BufferedImage image, int rgb) {
        int count = 0;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRGB(x, y) == rgb) {
                    count++;
                }
            }
        }
        return count;
    }

    private static int[] inkBounds(BufferedImage image, int rgb) {
        int minX = Integer.MAX_VALUE;
        int minY = Integer.MAX_VALUE;
        int maxX = -1;
        int maxY = -1;
        for (int y = 0; y < image.getHeight(); y++) {
            for (int x = 0; x < image.getWidth(); x++) {
                if (image.getRGB(x, y) == rgb) {
                    minX = Math.min(minX, x);
                    minY = Math.min(minY, y);
                    maxX = Math.max(maxX, x);
                    maxY = Math.max(maxY, y);
                }
            }
        }
        return maxX < 0 ? null : new int[] {minX, minY, maxX, maxY};
    }
}
