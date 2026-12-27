package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShowcaseKeystrokesParityTest {
    private static final int CLOCK_TIMEOUT_SECONDS = 30;

    @Test
    void thePanelsKeepOneMarginToTheStopwatchTheScriptDraws() throws IOException, InterruptedException {
        Process process = new ProcessBuilder("python3", "-c", "import sys; sys.path.insert(0, 'scripts');"
                + " import film_clock as c; from fractions import Fraction;"
                + " print(*{c.clock_picture(c.clock_text(Fraction(s)), 1)[:2] for s in (0, 5999)}.pop())").start();
        assertTrue(process.waitFor(CLOCK_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertEquals(FilmClock.WIDTH + " " + FilmClock.HEIGHT,
                new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip());
        for (int[] gui : new int[][] {{640, 360, 3}, {960, 540, 2}, {427, 240, 2}, {854, 480, 1}, {1920, 1080, 1}}) {
            int guiWidth = gui[0];
            int most = FilmClock.mostPanelWidth(guiWidth, gui[1], gui[2]);
            for (int width : new int[] {80, 121, 122, most}) {
                int[] place = FilmClock.place(width, gui[2]);
                int gap = place[0] - (ShowcaseStandard.SCREEN_MARGIN + width) * gui[2];
                assertEquals(ShowcaseStandard.SCREEN_MARGIN * gui[2], gap, 1.0, "left");
                assertEquals(0, place[0] % 2, "ffmpeg moves an overlay at an odd column");
                int[] clock = FilmClock.rect(place, gui[1], gui[2]);
                int rightPanel = guiWidth - ShowcaseStandard.SCREEN_MARGIN - most;
                assertTrue(rightPanel - clock[0] - clock[2] >= ShowcaseStandard.SCREEN_MARGIN - 1, "right");
            }
        }
    }
}
