package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.OptionalInt;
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
    void theOverlayFollowsTheCornerATestChooses() {
        RecordingTestContext context = new RecordingTestContext();
        int bottom = SHOWCASE_GUI_HEIGHT - OVERLAY_HEIGHT - 5;

        ClientGameTestRecorder.placePerformanceOverlay(context, PerformanceOverlayPlacement.BOTTOM_LEFT);
        assertEquals(PerformanceOverlayPlacement.BOTTOM_LEFT, ClientGameTestRecordingHud.performanceOverlayPlacement());
        assertArrayEquals(new int[] {5, bottom}, panel(ClientGameTestRecordingHud.performanceOverlayPlacement(), false));
        assertArrayEquals(new int[] {SHOWCASE_GUI_WIDTH - OVERLAY_WIDTH - 5, bottom},
                panel(PerformanceOverlayPlacement.BOTTOM_RIGHT, false));
        assertArrayEquals(new int[] {5, 5}, panel(PerformanceOverlayPlacement.TOP_LEFT, false));

        ClientGameTestRecorder.placePerformanceOverlay(context, PerformanceOverlayPlacement.HIDDEN);
        assertNull(panel(ClientGameTestRecordingHud.performanceOverlayPlacement(), false));

        // The next recording starts with the overlay back in its default place.
        ClientGameTestRecordingHud.clear();
        assertEquals(PerformanceOverlayPlacement.TOP_LEFT, ClientGameTestRecordingHud.performanceOverlayPlacement());
    }

    @Test
    void aBottomOverlayRisesAboveTheChatInputWhileChatIsOpen() {
        int[] open = panel(PerformanceOverlayPlacement.BOTTOM_RIGHT, true);
        assertEquals(SHOWCASE_GUI_HEIGHT - ClientGameTestRecordingHud.CHAT_INPUT_HEIGHT - 5, open[1] + OVERLAY_HEIGHT);
        assertEquals(panel(PerformanceOverlayPlacement.TOP_RIGHT, false)[1], panel(PerformanceOverlayPlacement.TOP_RIGHT, true)[1]);
    }

    @Test
    void aBottomRightOverlayStaysAboveTheKeysWithChatOpenOrClosed() {
        int keysTop = SHOWCASE_GUI_HEIGHT - InputOverlay.SCREEN_MARGIN - Math.ceilDiv(FilmKeyboard.TOTAL_HEIGHT, 3);
        for (boolean chatOpen : new boolean[] {false, true}) {
            int[] position = ClientGameTestRecordingHud.performancePanel(true, PerformanceOverlayPlacement.BOTTOM_RIGHT,
                    SHOWCASE_GUI_WIDTH, SHOWCASE_GUI_HEIGHT, SHOWCASE_CAPTION_BOTTOM,
                    OVERLAY_WIDTH, OVERLAY_HEIGHT, chatOpen, keysTop);
            assertEquals(keysTop - 2, position[1] + OVERLAY_HEIGHT, "chat open " + chatOpen);
        }
    }

    @Test
    void noOverlayIsDrawnOutsideARecording() {
        for (PerformanceOverlayPlacement placement : PerformanceOverlayPlacement.values()) {
            assertNull(ClientGameTestRecordingHud.performancePanel(false, placement, SHOWCASE_GUI_WIDTH,
                    SHOWCASE_GUI_HEIGHT, SHOWCASE_CAPTION_BOTTOM,
                    OVERLAY_WIDTH, OVERLAY_HEIGHT, false, SHOWCASE_GUI_HEIGHT), placement.name());
        }
    }

    private static int[] panel(PerformanceOverlayPlacement placement, boolean chatOpen) {
        return ClientGameTestRecordingHud.performancePanel(true, placement, SHOWCASE_GUI_WIDTH, SHOWCASE_GUI_HEIGHT,
                SHOWCASE_CAPTION_BOTTOM, OVERLAY_WIDTH, OVERLAY_HEIGHT, chatOpen, SHOWCASE_GUI_HEIGHT);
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

    /** The longest values of any film: DimensionStructureVariants, ProceduralDungeon's version style and a full heap. */
    private static List<RecordingPerformanceStats.OverlayLine> longestLines(int mostWidth) {
        List<RecordingPerformanceStats.OverlayLine> lines = new ArrayList<>(RecordingPerformanceStats.overlayLines(
                OptionalInt.of(999), new ServerTickWindow.Reading(20.0, 99_999.0, 99_999.0, 99_999.0), false, 1L << 36, 1L << 36));
        lines.addAll(new FilmVersion("DimensionStructureVariants", "10.12.14-beta.1+26.4-snapshot-2",
                List.of("Fabric Loader 0.20.1", "Fabric API 0.170.0+26.4-snapshot-2"), "26.4-snapshot-2", "3.12.0")
                .lines(GameFont.WIDTH, mostWidth));
        return lines;
    }

    @Test
    void everyNameAndValueKeepFourSpacesApartWithTheLongestValues() {
        int leastGap = GameFont.WIDTH.applyAsInt("    ");
        for (int guiWidth : new int[] {640, 427}) {
            int mostWidth = ClientGameTestRecordingHud.maxTextWidth(guiWidth, 360, 1);
            List<RecordingPerformanceStats.OverlayLine> lines = longestLines(mostWidth);
            assertEquals(List.of("FPS", "TPS", "Minimum MSPT", "MSPT", "Maximum MSPT", "Heap", "Mod", "Modloader",
                    "Minecraft Version"), lines.stream().map(line -> line.name()).filter(name -> !name.isEmpty()).toList());
            int width = lines.stream().mapToInt(line -> line.width(GameFont.WIDTH)).max().orElseThrow();
            assertTrue(width <= mostWidth, "a line is " + width + " wide of " + mostWidth);
            for (RecordingPerformanceStats.OverlayLine line : lines) {
                assertFalse(line.value().endsWith("\u2026"), line.text());
                List<FixedNumbers.Part> parts = FixedNumbers.placed(line, width, GameFont.WIDTH);
                int gap = parts.get(1).x() - GameFont.WIDTH.applyAsInt(line.name());
                assertTrue(line.name().isEmpty() || gap >= leastGap, line.text() + " has a gap of " + gap);
            }
        }
    }

    @Test
    void nothingAtTheTopOverlapsWithTheLongestTexts() {
        for (int[] gui : new int[][] {{640, 360, 3}, {960, 540, 2}, {427, 240, 2}, {854, 480, 1}, {1920, 1080, 1}}) {
            int guiWidth = gui[0];
            int widest = FilmClock.mostPanelWidth(guiWidth, gui[1], gui[2]);
            int[] clock = FilmClock.rect(FilmClock.place(widest, gui[2]), gui[1], gui[2]);
            int[] debug = {5, 5, widest, ClientGameTestRecordingHud.panelHeight(longestLines(widest - 7).size())};
            int[] caption = {guiWidth - 5 - widest, 5, widest, ClientGameTestRecordingHud.panelHeight(12)};
            for (int tableWidth : new int[] {60, widest, widest + 60}) {
                int[] table = {5, ClientGameTestRecordingHud.tableTop(clock, tableWidth, debug), tableWidth, 60};
                int[] alone = {5, ClientGameTestRecordingHud.tableTop(clock, tableWidth, null), tableWidth, 60};
                String[] names = {"stopwatch", "caption", "debug", "table"};
                assertEquals(debug[1] + debug[3] + 2, table[1]);
                assertNull(ClientGameTestRecordingHud.overlapOf(names[0], clock, names[3], alone));
                assertNull(ClientGameTestRecordingHud.firstOverlap(
                        names, clock, caption, debug, tableWidth <= widest ? table : null));
            }
        }
    }

    @Test
    void anOpenChatStaysBelowTheDebugPanelAndLeftOfTheKeyboard() {
        int chatLines = 20;
        int[] chat = {0, SHOWCASE_GUI_HEIGHT - 40 - 9 * chatLines, InputOverlay.chatColumnWidth(1.0, 1.0), 9 * chatLines};
        int widest = FilmClock.mostPanelWidth(SHOWCASE_GUI_WIDTH, SHOWCASE_GUI_HEIGHT, 3);
        int[] debug = {5, 5, widest, ClientGameTestRecordingHud.panelHeight(longestLines(widest - 7).size())};
        int[][] keys = showcaseKeys();
        assertNull(ClientGameTestRecordingHud.firstOverlap(new String[] {"chat", "debug", "keyboard", "mouse"},
                chat, debug, keys[0], keys[1]));
    }

    private static int[][] showcaseKeys() {
        int[][] video = InputOverlay.videoRects(InputOverlay.corner(SHOWCASE_GUI_WIDTH, SHOWCASE_GUI_HEIGHT, 3, false));
        return new int[][] {InputOverlay.guiRect(video[0], 3), InputOverlay.guiRect(video[1], 3)};
    }

    @Test
    void aTableMayUseTheFreeSpaceBesideTheMouse() {
        int[][] keys = showcaseKeys();
        int[] table = {5, 200, keys[1][0] - 5, keys[0][1] - 200};
        String[] names = {"table", "keyboard", "mouse"};
        assertNull(ClientGameTestRecordingHud.firstOverlap(names, table, keys[0], keys[1]));
        table[2]++;
        assertTrue(ClientGameTestRecordingHud.firstOverlap(names, table, keys[0], keys[1]).contains("mouse"));
        table[2]--;
        table[3]++;
        assertTrue(ClientGameTestRecordingHud.firstOverlap(names, table, keys[0], keys[1]).contains("keyboard"));
    }

    @Test
    void anActionBarTextThatReachesTheKeyboardFails() {
        int[] keyboard = showcaseKeys()[0];
        String shortText = "Damage: 234";
        String longText = "Arrows in the last second: 10, damage: 234";
        assertNull(ClientGameTestRecordingHud.overlapOf("action bar", ClientGameTestRecordingHud.actionBarRect(
                SHOWCASE_GUI_WIDTH, SHOWCASE_GUI_HEIGHT, GameFont.WIDTH.applyAsInt(shortText)), "keyboard", keyboard));
        String fault = ClientGameTestRecordingHud.overlapOf("action bar", ClientGameTestRecordingHud.actionBarRect(
                SHOWCASE_GUI_WIDTH, SHOWCASE_GUI_HEIGHT, GameFont.WIDTH.applyAsInt(longText)), "keyboard", keyboard);
        assertTrue(fault.startsWith("R7 FAIL"), fault);
    }

    @Test
    void aTypedLineThatRunsUnderTheKeyboardFails() {
        int[] keyboard = showcaseKeys()[0];
        int fits = keyboard[0] - 4;
        assertNull(ClientGameTestRecordingHud.overlapOf(
                "typed line", ClientGameTestRecordingHud.typedLineRect(SHOWCASE_GUI_HEIGHT, fits), "keyboard", keyboard));
        String fault = ClientGameTestRecordingHud.overlapOf(
                "typed line", ClientGameTestRecordingHud.typedLineRect(SHOWCASE_GUI_HEIGHT, fits + 1), "keyboard", keyboard);
        assertTrue(fault.startsWith("R7 FAIL"), fault);
    }

    @Test
    void theCaptionMovesBelowTheEffectIconsOnlyWhileTheyAreDrawn() {
        EffectIcons.takeCaptionTop();
        assertEquals(5, EffectIcons.takeCaptionTop());
        EffectIcons.drawnAt(1);
        assertEquals(30, EffectIcons.takeCaptionTop());
        EffectIcons.drawnAt(27);
        EffectIcons.drawnAt(1);
        assertEquals(56, EffectIcons.takeCaptionTop());
        assertEquals(5, EffectIcons.takeCaptionTop());
    }
}
