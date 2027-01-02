package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import java.io.File;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShowcaseKeystrokesParityTest {
    private static final int CLOCK_TIMEOUT_SECONDS = 30;

    @Test
    void thePanelsKeepOneMarginToTheStopwatchTheScriptDraws() throws IOException, InterruptedException {
        Process process = new ProcessBuilder("python3", "-c", """
                from fractions import Fraction
                import delta_film, film_clock, flipbook, verify_recording
                video = verify_recording.build_parser().parse_args(['take.mp4'])
                delta = delta_film.build_parser().parse_args(['--manifest', 'take.json'])
                print(video.width, video.height, video.fps, video.gui_scale, video.fov,
                      video.overlay_version, delta.overlay_version)
                print(flipbook.overlay_geometry(video.width, video.height, 'showcase').caption[2])
                for seconds in (0, 5999):
                    print(*film_clock.clock_picture(film_clock.clock_text(Fraction(seconds)), 1)[:2])
                """).directory(new File("scripts")).redirectErrorStream(true).start();
        if (!process.waitFor(CLOCK_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
            process.destroyForcibly();
            throw new AssertionError("The film scripts timed out");
        }
        String output = new String(process.getInputStream().readAllBytes(), StandardCharsets.UTF_8).strip();
        assertEquals(0, process.exitValue(), output);
        int scale = ShowcaseStandard.SHOWCASE_GUI_SCALE;
        int videoWidth = ShowcaseStandard.SHOWCASE_WIDTH;
        int videoHeight = ShowcaseStandard.SHOWCASE_HEIGHT;
        String version = ShowcaseStandard.OVERLAY_STANDARD_VERSION;
        String clockSize = FilmClock.WIDTH + " " + FilmClock.HEIGHT;
        assertEquals(String.format(Locale.ROOT, """
                %d %d %d %d %d %s %s
                %d
                %s
                %s""", videoWidth, videoHeight, ShowcaseStandard.SHOWCASE_FPS, scale, ShowcaseStandard.DEFAULT_FOV,
                version, version, FilmClock.mostPanelWidth(videoWidth / scale, videoHeight / scale, scale) * scale,
                clockSize, clockSize), output.replace("\r\n", "\n"));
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
