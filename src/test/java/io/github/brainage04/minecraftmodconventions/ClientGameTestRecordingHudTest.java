package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.function.ToIntFunction;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ClientGameTestRecordingHudTest {
    /** 1920x1080 at GUI scale 3, the overlay standard for every recording. */
    private static final int SHOWCASE_GUI_WIDTH = 640;
    private static final int SHOWCASE_GUI_HEIGHT = 360;
    /** 854x480 at GUI scale 2, the diagnostic profile of an unrecorded client GameTest run. */
    private static final int TEST_GUI_WIDTH = 427;
    private static final int TEST_GUI_HEIGHT = 240;
    /** The widest text the panel draws and the lines a diagnostic step fills it with. */
    private static final int WIDEST_TEXT = 360;
    private static final int SHOWCASE_LINES = 4;
    private static final int DIAGNOSTIC_LINES = 10;

    /** The overlay's three lines in a panel about as wide as their text. */
    private static final int OVERLAY_WIDTH = 130;
    private static final int OVERLAY_HEIGHT = ClientGameTestRecordingHud.panelHeight(3);
    private static final int SHOWCASE_CAPTION_BOTTOM =
            5 + ClientGameTestRecordingHud.panelHeight(ClientGameTestRecordingHud.captionLinesAtMost(true));
    private static final int CHAR_WIDTH = 6;
    private static final ToIntFunction<String> MONOSPACE_WIDTH = text -> text.length() * CHAR_WIDTH;

    @AfterEach
    void resetPlacement() {
        ClientGameTestRecordingHud.clear();
    }

    @Test
    void theCaptionTextBlocksAreItsNonBlankTitleAndSubtitle() {
        assertEquals(0, ClientGameTestRecordingHud.captionTextLines());

        ClientGameTestRecordingHud.showStep("a", "Rule on: the bed explodes", "Drops go to your inventory");
        assertEquals(2, ClientGameTestRecordingHud.captionTextLines());

        ClientGameTestRecordingHud.showStep("b", "Rule on: the bed explodes", "  ");
        assertEquals(1, ClientGameTestRecordingHud.captionTextLines());

        ClientGameTestRecordingHud.showStep("c", "Rule on: the bed explodes", "Drops go to your inventory", "hits 3 of 3");
        assertEquals(3, ClientGameTestRecordingHud.captionTextLines());

        ClientGameTestRecordingHud.clear();
        assertEquals(0, ClientGameTestRecordingHud.captionTextLines());
    }

    @Test
    void theCaptionLineJoinsTheTitleSubtitleAndDetailThatAreNotBlank() {
        assertEquals("a | b | c", ClientGameTestRecordingHud.captionOf(" a ", "b", "c"));
        assertEquals("a | c", ClientGameTestRecordingHud.captionOf("a", " ", "c"));
        assertEquals("a | b", ClientGameTestRecordingHud.captionOf("a", "b", ""));
        assertEquals("a", ClientGameTestRecordingHud.captionOf("a", ""));
    }

    @Test
    void theDetailBlockIsHeldToTheSameWordingRuleAsTheTitle() {
        assertThrows(IllegalArgumentException.class,
                () -> ClientGameTestRecordingHud.showStep("a", "Rule on", "", "the rule was removed"));
    }

    @Test
    void theCaptionPanelNeverReachesLeftOfTheMiddleOfTheScreen() {
        for (int guiWidth : new int[] {SHOWCASE_GUI_WIDTH, TEST_GUI_WIDTH, 360, 800}) {
            int panelLeft = guiWidth - ClientGameTestRecordingHud.panelWidth(ClientGameTestRecordingHud.maxTextWidth(guiWidth)) - 5;
            assertTrue(panelLeft >= guiWidth / 2, "gui " + guiWidth + " panel left " + panelLeft);
        }
        assertEquals(307, ClientGameTestRecordingHud.maxTextWidth(SHOWCASE_GUI_WIDTH));
        assertEquals(WIDEST_TEXT, ClientGameTestRecordingHud.maxTextWidth(2000));
    }

    @Test
    void aLongLineWrapsAtSpacesAndEveryWrappedLineFits() {
        String text = "Trident Riptide III, invincibility and attack cooldown removed: hit 2, health 190.0";
        List<String> lines = ClientGameTestRecordingHud.wrap(text, 30 * CHAR_WIDTH, 4, MONOSPACE_WIDTH);

        assertEquals(List.of("Trident Riptide III,", "invincibility and attack", "cooldown removed: hit 2,", "health 190.0"), lines);
        for (String line : lines) {
            assertTrue(MONOSPACE_WIDTH.applyAsInt(line) <= 30 * CHAR_WIDTH, line);
        }
        assertEquals(text, String.join(" ", lines));
    }

    @Test
    void aLineThatFitsIsNotWrappedAndABlankLineHasNoLines() {
        assertEquals(List.of("short"), ClientGameTestRecordingHud.wrap(" short ", 100, 4, MONOSPACE_WIDTH));
        assertEquals(List.of(), ClientGameTestRecordingHud.wrap("  ", 100, 4, MONOSPACE_WIDTH));
    }

    @Test
    void aWordWiderThanTheLineIsSplitInsideTheWord() {
        List<String> lines = ClientGameTestRecordingHud.wrap("abcdefghij", 4 * CHAR_WIDTH, 4, MONOSPACE_WIDTH);

        assertEquals(List.of("abcd", "efgh", "ij"), lines);
    }

    @Test
    void aTextOverTheLineLimitEndsItsLastLineWithAnEllipsis() {
        List<String> lines = ClientGameTestRecordingHud.wrap("one two three four five six", 8 * CHAR_WIDTH, 2, MONOSPACE_WIDTH);

        assertEquals(2, lines.size());
        assertEquals("one two", lines.get(0));
        assertTrue(lines.get(1).endsWith("…"), lines.get(1));
        assertTrue(MONOSPACE_WIDTH.applyAsInt(lines.get(1)) <= 8 * CHAR_WIDTH, lines.get(1));
    }

    @Test
    void everyBlockKeepsItsColourOverItsWrappedLines() {
        List<ClientGameTestRecordingHud.HudLine> wrapped = ClientGameTestRecordingHud.wrapped(
                List.of(new ClientGameTestRecordingHud.HudLine("aaaa bbbb", 1), new ClientGameTestRecordingHud.HudLine("cc", 2)),
                5 * CHAR_WIDTH, MONOSPACE_WIDTH);

        assertEquals(List.of(new ClientGameTestRecordingHud.HudLine("aaaa", 1),
                new ClientGameTestRecordingHud.HudLine("bbbb", 1),
                new ClientGameTestRecordingHud.HudLine("cc", 2)), wrapped);
    }

    @Test
    void theCaptionAgeCountsClientTicksSinceItWasShown() {
        RuntimeChecks.reset();
        ClientGameTestRecordingHud.showStep("a", "Rule on: the bed explodes", "");
        assertEquals(0, ClientGameTestRecordingHud.captionAgeTicks());

        for (int tick = 0; tick < 7; tick++) {
            RuntimeChecks.startClientTick();
        }
        assertEquals(7, ClientGameTestRecordingHud.captionAgeTicks());

        ClientGameTestRecordingHud.showStep("b", "Rule on: the bed explodes", "");
        assertEquals(0, ClientGameTestRecordingHud.captionAgeTicks());
        RuntimeChecks.reset();
    }

    @Test
    void everyCaptionGetsTheNextIdAndAClearRestartsThem() {
        ClientGameTestRecordingHud.clear();

        assertEquals(1, ClientGameTestRecordingHud.nextCaptionId());
        assertEquals(2, ClientGameTestRecordingHud.nextCaptionId());
        ClientGameTestRecordingHud.clear();
        assertEquals(1, ClientGameTestRecordingHud.nextCaptionId());
    }

    @Test
    void theCaptionDrawnInAFrameIsReadOnceAndThenForgotten() {
        ClientGameTestRecordingHud.noteDrawnCaption(4);

        assertEquals(4, ClientGameTestRecordingHud.consumeDrawnCaptionId());
        // A frame that skipped the HUD draws no caption, so it must not repeat the one before it.
        assertEquals(ClientGameTestRecordingHud.NO_CAPTION, ClientGameTestRecordingHud.consumeDrawnCaptionId());
    }

    @Test
    void theOverlaySitsUnderTheCaptionPanelInTheTopRightByDefault() {
        assertEquals(PerformanceOverlayPlacement.TOP_RIGHT, ClientGameTestRecordingHud.performanceOverlayPlacement());
        // A title card holds at most a header, a title and a subtitle: 39 pixels from y 5, so the overlay starts at 46.
        assertArrayEquals(new int[] {SHOWCASE_GUI_WIDTH - OVERLAY_WIDTH - 5, 46}, panel(PerformanceOverlayPlacement.TOP_RIGHT, false));
    }

    @Test
    void theOverlayFollowsTheCornerATestChooses() {
        RecordingTestContext context = new RecordingTestContext();
        int bottom = SHOWCASE_GUI_HEIGHT - OVERLAY_HEIGHT - 5;

        ClientGameTestRecorder.placePerformanceOverlay(context, PerformanceOverlayPlacement.BOTTOM_LEFT);
        assertEquals(PerformanceOverlayPlacement.BOTTOM_LEFT, ClientGameTestRecordingHud.performanceOverlayPlacement());
        assertArrayEquals(new int[] {5, bottom}, panel(ClientGameTestRecordingHud.performanceOverlayPlacement(), false));
        assertArrayEquals(new int[] {SHOWCASE_GUI_WIDTH - OVERLAY_WIDTH - 5, bottom},
                panel(PerformanceOverlayPlacement.BOTTOM_RIGHT, false));
        assertArrayEquals(new int[] {5, ClientGameTestRecordingHud.BELOW_STOPWATCH}, panel(PerformanceOverlayPlacement.TOP_LEFT, false));

        ClientGameTestRecorder.placePerformanceOverlay(context, PerformanceOverlayPlacement.HIDDEN);
        assertNull(panel(ClientGameTestRecordingHud.performanceOverlayPlacement(), false));

        // The next recording starts with the overlay back in its default place.
        ClientGameTestRecordingHud.clear();
        assertEquals(PerformanceOverlayPlacement.TOP_RIGHT, ClientGameTestRecordingHud.performanceOverlayPlacement());
    }

    @Test
    void aBottomOverlayRisesAboveTheChatInputWhileChatIsOpen() {
        int[] open = panel(PerformanceOverlayPlacement.BOTTOM_RIGHT, true);
        assertEquals(SHOWCASE_GUI_HEIGHT - ClientGameTestRecordingHud.CHAT_INPUT_HEIGHT - 5, open[1] + OVERLAY_HEIGHT);
        assertEquals(panel(PerformanceOverlayPlacement.TOP_RIGHT, false)[1], panel(PerformanceOverlayPlacement.TOP_RIGHT, true)[1]);
    }

    @Test
    void aBottomRightOverlayStaysAboveTheKeysWithChatOpenOrClosed() {
        int keysTop = SHOWCASE_GUI_HEIGHT - 5 - InputOverlay.panelHeight(InputOverlay.caps(InputOverlayLayoutTest.FONT_WIDTH));
        for (boolean chatOpen : new boolean[] {false, true}) {
            int[] position = ClientGameTestRecordingHud.performancePanel(true, PerformanceOverlayPlacement.BOTTOM_RIGHT,
                    SHOWCASE_GUI_WIDTH, SHOWCASE_GUI_HEIGHT, SHOWCASE_CAPTION_BOTTOM, ClientGameTestRecordingHud.NO_TABLE,
                    OVERLAY_WIDTH, OVERLAY_HEIGHT, chatOpen, keysTop);
            assertEquals(keysTop - 2, position[1] + OVERLAY_HEIGHT, "chat open " + chatOpen);
        }
    }

    @Test
    void aTopLeftOverlaySitsUnderTheTablePanelWhenOneIsShowing() {
        int tableLines = 5;
        int tableBottom = 5 + ClientGameTestRecordingHud.panelHeight(tableLines);
        int[] underTable = ClientGameTestRecordingHud.performancePanel(true, PerformanceOverlayPlacement.TOP_LEFT,
                SHOWCASE_GUI_WIDTH, SHOWCASE_GUI_HEIGHT, SHOWCASE_CAPTION_BOTTOM, tableBottom,
                OVERLAY_WIDTH, OVERLAY_HEIGHT, false, SHOWCASE_GUI_HEIGHT);
        assertArrayEquals(new int[] {5, tableBottom + 2}, underTable);
        int[] topRight = ClientGameTestRecordingHud.performancePanel(true, PerformanceOverlayPlacement.TOP_RIGHT,
                SHOWCASE_GUI_WIDTH, SHOWCASE_GUI_HEIGHT, SHOWCASE_CAPTION_BOTTOM, tableBottom,
                OVERLAY_WIDTH, OVERLAY_HEIGHT, false, SHOWCASE_GUI_HEIGHT);
        assertArrayEquals(panel(PerformanceOverlayPlacement.TOP_RIGHT, false), topRight);
    }

    @Test
    void noOverlayIsDrawnOutsideARecording() {
        for (PerformanceOverlayPlacement placement : PerformanceOverlayPlacement.values()) {
            assertNull(ClientGameTestRecordingHud.performancePanel(false, placement, SHOWCASE_GUI_WIDTH,
                    SHOWCASE_GUI_HEIGHT, SHOWCASE_CAPTION_BOTTOM, ClientGameTestRecordingHud.NO_TABLE,
                    OVERLAY_WIDTH, OVERLAY_HEIGHT, false, SHOWCASE_GUI_HEIGHT), placement.name());
        }
    }

    private static int[] panel(PerformanceOverlayPlacement placement, boolean chatOpen) {
        return ClientGameTestRecordingHud.performancePanel(true, placement, SHOWCASE_GUI_WIDTH, SHOWCASE_GUI_HEIGHT,
                SHOWCASE_CAPTION_BOTTOM, ClientGameTestRecordingHud.NO_TABLE, OVERLAY_WIDTH, OVERLAY_HEIGHT, chatOpen, SHOWCASE_GUI_HEIGHT);
    }

    @Test
    void theCaptionPanelFitsA1920x1080RecordingAtScaleThree() {
        assertTrue(ClientGameTestRecordingHud.fits(SHOWCASE_GUI_WIDTH, SHOWCASE_GUI_HEIGHT, WIDEST_TEXT, SHOWCASE_LINES));
        // Even a diagnostic step's log lines fit, so nothing is ever cut off in a recording.
        assertTrue(ClientGameTestRecordingHud.fits(SHOWCASE_GUI_WIDTH, SHOWCASE_GUI_HEIGHT, WIDEST_TEXT, DIAGNOSTIC_LINES));
    }

    @Test
    void theCaptionPanelFitsAnUnscaledTestWindow() {
        assertTrue(ClientGameTestRecordingHud.fits(TEST_GUI_WIDTH, TEST_GUI_HEIGHT, WIDEST_TEXT, DIAGNOSTIC_LINES));
    }

    @Test
    void aNarrowerGuiWouldNotFitThePanel() {
        // The panel is 368 pixels wide with a 5 pixel margin, so a GUI narrower than 373 cannot hold it.
        assertFalse(ClientGameTestRecordingHud.fits(360, 270, WIDEST_TEXT, SHOWCASE_LINES));
        // A GUI too short for the panel's lines.
        assertFalse(ClientGameTestRecordingHud.fits(SHOWCASE_GUI_WIDTH, 60, WIDEST_TEXT, DIAGNOSTIC_LINES));
    }

    @Test
    void thePanelGrowsWithItsTextAndLinesButStopsAtItsMaximumWidth() {
        assertTrue(ClientGameTestRecordingHud.panelWidth(100) < ClientGameTestRecordingHud.panelWidth(300));
        // Beyond the maximum the text is shortened with an ellipsis, so the panel stops at 360 plus padding.
        assertTrue(ClientGameTestRecordingHud.panelWidth(1200) == ClientGameTestRecordingHud.panelWidth(WIDEST_TEXT));
        assertTrue(ClientGameTestRecordingHud.panelHeight(6) > ClientGameTestRecordingHud.panelHeight(2));
    }

    @Test
    void sixColumnTableSpreadsSpareWidthAcrossGapsToMatchWiderStatus() {
        List<String> columns = List.of("", "x", "y", "z", "yaw", "pitch");
        List<List<String>> rows = List.of(
                List.of("you", "2.500", "64.000", "0.500", "90.0", "0.0"),
                List.of("friend", "2.500", "64.000", "0.500", "90.0", "0.0"));
        String status = "Same pos/rot: YES (0.000 blocks, 0.0 deg), tick 19600";

        int[] columnX = new int[columns.size()];
        int innerWidth = ClientGameTestRecordingHud.tableLayout(
                "Server values", columns, rows, status, MONOSPACE_WIDTH, columnX);

        int[] columnWidths = {36, 30, 36, 30, 24, 30};
        assertEquals(MONOSPACE_WIDTH.applyAsInt(status), innerWidth);
        assertArrayEquals(new int[] {0, 63, 120, 182, 238, 288}, columnX);
        int lastColumn = columnWidths.length - 1;
        assertEquals(innerWidth, columnX[lastColumn] + columnWidths[lastColumn]);

        int minGap = Integer.MAX_VALUE;
        int maxGap = Integer.MIN_VALUE;
        for (int col = 0; col < lastColumn; col++) {
            int gap = columnX[col + 1] - (columnX[col] + columnWidths[col]);
            minGap = Math.min(minGap, gap);
            maxGap = Math.max(maxGap, gap);
        }
        assertTrue(minGap >= ClientGameTestRecordingHud.MIN_COLUMN_GAP);
        assertTrue(maxGap - minGap <= 1);
    }

    @Test
    void tableWiderThanStatusUsesMinimumGapBetweenColumns() {
        List<String> columns = List.of("player", "x", "y", "z");
        List<List<String>> rows = List.of(List.of("tpaFriend", "1234.500", "64.000", "-987.250"));

        int[] columnX = new int[columns.size()];
        int innerWidth = ClientGameTestRecordingHud.tableLayout(
                "Stats", columns, rows, "OK", MONOSPACE_WIDTH, columnX);

        int[] columnWidths = {54, 48, 36, 48};
        assertEquals(210, innerWidth);
        assertArrayEquals(new int[] {0, 62, 118, 162}, columnX);
        for (int col = 0; col < columnWidths.length - 1; col++) {
            int gap = columnX[col + 1] - (columnX[col] + columnWidths[col]);
            assertEquals(ClientGameTestRecordingHud.MIN_COLUMN_GAP, gap);
        }
    }

    @Test
    void oneColumnTableStartsAtTheLeftEdge() {
        String status = "All values within tolerance";
        // The render path reuses a buffer sized for the widest table so far.
        int[] columnX = {-1, -1};
        int innerWidth = ClientGameTestRecordingHud.tableLayout(
                "Single", List.of("value"), List.of(List.of("42"), List.of("100")), status, MONOSPACE_WIDTH, columnX);

        assertEquals(MONOSPACE_WIDTH.applyAsInt(status), innerWidth);
        assertEquals(0, columnX[0]);
    }

    @Test
    void tableRejectsRowsWithWrongCellCount() {
        assertThrows(IllegalArgumentException.class, () -> ClientGameTestRecorder.showTable(
                "Header", List.of("a", "b"), List.of(List.of("1")), null, true));
        assertThrows(IllegalArgumentException.class, () -> ClientGameTestRecorder.showTable(
                "Header", List.of("a", "b"), List.of(List.of("1", "2", "3")), null, true));
        assertThrows(IllegalArgumentException.class, () -> ClientGameTestRecordingHud.tableLayout(
                "Header", List.of("a", "b"), List.of(List.of("1")), null, MONOSPACE_WIDTH, new int[2]));
        assertThrows(IllegalArgumentException.class, () -> ClientGameTestRecorder.showTable(
                "Header", List.of(), List.of(), null, true));
    }

    @Test
    void panelsThatShareAPixelOverlap() {
        int[] caption = {320, 5, 315, 40};
        int[] table = {5, 5, 330, 100};
        String message = ClientGameTestRecordingHud.overlapOf("caption", caption, "table", table);
        assertTrue(message.startsWith("R7 FAIL"), message);
        assertTrue(message.contains("caption panel (x 320..635, y 5..45)"), message);
        assertTrue(message.contains("table panel (x 5..335, y 5..105)"), message);
    }

    @Test
    void panelsThatOnlyTouchOrAreApartDoNotOverlap() {
        assertNull(ClientGameTestRecordingHud.overlapOf("caption", new int[] {320, 5, 315, 40}, "table", new int[] {5, 5, 315, 100}));
        assertNull(ClientGameTestRecordingHud.overlapOf("caption", new int[] {320, 5, 315, 40}, "table", new int[] {5, 45, 330, 100}));
        assertNull(ClientGameTestRecordingHud.overlapOf("caption", new int[] {320, 5, 315, 40}, "table", null));
    }

    @Test
    void anOverlapIsKeptOnceAndForgottenWhenTaken() {
        ClientGameTestRecordingHud.noteOverlap(true, "first");
        ClientGameTestRecordingHud.noteOverlap(true, "second");
        assertEquals("first", ClientGameTestRecordingHud.takeOverlap());
        assertNull(ClientGameTestRecordingHud.takeOverlap());
    }

    @Test
    void anOverlapOutsideTheShowcaseProfileIsNotKept() {
        ClientGameTestRecordingHud.noteOverlap(false, "rehearsal");
        assertNull(ClientGameTestRecordingHud.takeOverlap());
    }

    @Test
    void wrapEndsWithAnEllipsisInsteadOfAnExtraLineWhenTheRestFitsOnOne() {
        List<String> lines = ClientGameTestRecordingHud.wrap("aaaa bbbb cccc dddd eeee", 4 * CHAR_WIDTH + 6, 4, MONOSPACE_WIDTH);
        assertEquals(4, lines.size(), lines.toString());
        assertTrue(lines.getLast().endsWith("\u2026"), lines.toString());
        List<String> two = ClientGameTestRecordingHud.wrap("one two three four", 8 * CHAR_WIDTH, 2, MONOSPACE_WIDTH);
        assertEquals(2, two.size(), two.toString());
        assertTrue(two.getLast().endsWith("\u2026"), two.toString());
    }

    @Test
    void wrapKeepsAWordThatIsWiderThanTheWidthInsteadOfEmitingEmptyLines() {
        assertEquals(List.of("a"), ClientGameTestRecordingHud.wrap("a", CHAR_WIDTH - 1, 4, MONOSPACE_WIDTH));
    }
}
