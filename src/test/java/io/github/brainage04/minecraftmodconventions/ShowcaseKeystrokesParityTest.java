package io.github.brainage04.minecraftmodconventions;

import net.minecraft.SharedConstants;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.concurrent.TimeUnit;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** The recorder, the Gradle plugins and the scripts share one showcase standard. */
class ShowcaseKeystrokesParityTest {
    private static final int CLOCK_TIMEOUT_SECONDS = 30;

    @Test
    void hudAndOverlayShareSingleShowcaseStandardConstants() throws IOException {
        assertEquals(ShowcaseStandard.SCREEN_MARGIN, InputOverlay.SCREEN_MARGIN);
        assertEquals(ShowcaseStandard.DEFAULT_FOV, (int) FilmProfile.FOV.value());
        assertEquals(SharedConstants.TICKS_PER_SECOND, ShowcaseStandard.END_OF_SCENARIO_FILLER_TICKS);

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
                matchGroup(Files.readString(Path.of("scripts/film_checks.py")), "(?m)^FILM_FPS = (\\d+)$"));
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

    @Test
    void thePanelsKeepOneMarginToTheStopwatchTheScriptDraws() throws IOException, InterruptedException {
        Process process = new ProcessBuilder("python3", "-c", "import sys; sys.path.insert(0, 'scripts');"
                + " import film_clock as c; from fractions import Fraction;"
                + " print(*{c.clock_picture(c.clock_text(Fraction(s)), 1)[:2] for s in (0, 5999)}.pop())").start();
        assertTrue(process.waitFor(CLOCK_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertEquals(FilmClock.WIDTH + " " + FilmClock.HEIGHT,
                new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip());
        assertEquals(Integer.toString(FilmClock.WIDTH),
                matchGroup(Files.readString(Path.of("scripts/flipbook.py")), "(?m)^FILM_CLOCK_WIDTH = (\\d+)$"));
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

    private static String matchGroup(String source, String regex) {
        Matcher matcher = Pattern.compile(regex).matcher(source);
        assertTrue(matcher.find(), "Missing expected constant pattern: " + regex);
        return matcher.group(1);
    }
}
