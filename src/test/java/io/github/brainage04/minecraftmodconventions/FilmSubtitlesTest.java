package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FilmSubtitlesTest {
    private static final int ROWS = 8;
    private static final int LONG_HALF_WIDTH = 90;

    @Test
    void eightLongRowsStayBetweenTheCaptionAndTheKeysAtEveryGuiScale() {
        for (int guiScale = 2; guiScale <= 4; guiScale++) {
            int guiWidth = ShowcaseStandard.SHOWCASE_WIDTH / guiScale;
            int guiHeight = ShowcaseStandard.SHOWCASE_HEIGHT / guiScale;
            int[] mouse = InputOverlay.guiRect(InputOverlay.videoRects(InputOverlay.corner(guiWidth, guiHeight, guiScale, false))[1], guiScale);
            float x = guiWidth - LONG_HALF_WIDTH - 2;
            float lowest = guiHeight - FilmSubtitles.VANILLA_BOTTOM - FilmSubtitles.lift(guiHeight, mouse[1]);
            assertNull(ClientGameTestRecordingHud.overlapOf(
                    "subtitles", FilmSubtitles.rowRect(guiWidth, x, lowest), "mouse", mouse));
            int[] highest = FilmSubtitles.rowRect(guiWidth, x, lowest - (ROWS - 1) * FilmSubtitles.ROW_SPACING);
            int captionBottom = ShowcaseStandard.SCREEN_MARGIN + ClientGameTestRecordingHud.panelHeight(ROWS / 2);
            assertTrue(highest[1] > captionBottom, "at GUI scale " + guiScale + " a row reaches y " + highest[1]);
        }
    }

    @Test
    void theRowsKeepTheGamesPlaceWithoutKeys() {
        assertEquals(0, FilmSubtitles.lift(360, 360));
        assertArrayEquals(new int[] {457, 320, 182, 10}, FilmSubtitles.rowRect(640, 548.0F, 325.0F));
    }
}
