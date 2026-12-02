package io.github.brainage04.minecraftmodconventions;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.resources.Identifier;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.ToIntFunction;

public final class ClientGameTestRecordingHud {
    private static final Identifier HUD_ID = Identifier.fromNamespaceAndPath(MinecraftModConventions.MOD_ID, "gametest_recording_feedback");
    private static final boolean SHOWCASE_PROFILE =
            "showcase".equals(System.getenv(GameTestRecorderEnvironment.RECORDING_PROFILE_ENV));
    private static final int SCREEN_MARGIN = 5;
    private static final int PANEL_PADDING = 4;
    private static final int LINE_GAP = 2;
    /**
     * The height of the chat screen's input box above the bottom of the GUI: {@code ChatScreen.java:275} in the 26.3
     * sources fills it from {@code height - 14}, and vanilla exposes no constant for it.
     */
    static final int CHAT_INPUT_HEIGHT = 14;
    /** Minecraft's default font line height, which the panel's height is computed from. */
    static final int FONT_LINE_HEIGHT = 9;
    /** Minimum horizontal gap in GUI pixels between adjacent table columns. */
    static final int MIN_COLUMN_GAP = 8;
    /** Passed as {@code tableBottom} when no table panel is showing. */
    static final int NO_TABLE = 0;
    private static final int MAX_WIDTH = 360;
    private static final int MAX_LOG_LINES = 6;
    private static final int BACKGROUND_COLOR = 0xA0000000;
    private static final int HEADER_COLOR = 0xFF55FFFF;
    private static final int LABEL_COLOR = 0xFFAAAAAA;
    private static final int TITLE_COLOR = 0xFFFFFFFF;
    private static final int SUBTITLE_COLOR = 0xFF90EE90;
    private static final int STATUS_BAD_COLOR = 0xFFFF5555;
    private static final int LOG_COLOR = 0xFFFFD54F;
    /** The id of a frame in which no caption was drawn; every caption has an id of 1 or more. */
    static final int NO_CAPTION = 0;
    private static final Object LOG_LOCK = new Object();
    private static final ArrayDeque<String> LOG_LINES = new ArrayDeque<>(MAX_LOG_LINES);
    private static volatile Step currentStep;
    private static volatile HudTable currentTable;
    private static volatile TableCache tableCache;
    /** The step's title and subtitle as one line, kept so the event log reads a string it need not build every tick. */
    private static volatile String caption = "";
    private static volatile int captionTextLines;
    private static volatile int captionShownTick;
    private static volatile int captionShownGuiTick;
    private static volatile PerformanceOverlayPlacement overlayPlacement = PerformanceOverlayPlacement.TOP_RIGHT;
    private static final AtomicInteger CAPTION_IDS = new AtomicInteger();
    /** The id of the caption this frame's panel drew, or {@link #NO_CAPTION}. */
    private static volatile int drawnCaptionId = NO_CAPTION;
    /** This frame's performance panel, {@code x, y, width, height}, or null when it was not drawn. */
    private static volatile int[] performancePanelRect;
    private static boolean registered;

    private ClientGameTestRecordingHud() {
    }

    public static void initialize() {
        if (registered || !isEnabledForEnvironment()) {
            return;
        }

        HudElementRegistry.attachElementBefore(VanillaHudElements.SCOREBOARD, HUD_ID, ClientGameTestRecordingHud::render);
        registered = true;
    }

    public static boolean isInitialized() {
        return registered;
    }

    public static boolean isEnabledForEnvironment() {
        return GameTestRecorderEnvironment.isEnabled();
    }

    public static void showStep(String id, String title, String subtitle) {
        CaptionWording.requireDescribesTheMod(title);
        CaptionWording.requireDescribesTheMod(subtitle);
        String text = captionOf(title, subtitle);
        captionTextLines = (clean(title).isBlank() ? 0 : 1) + (clean(subtitle).isBlank() ? 0 : 1);
        captionShownTick = RuntimeChecks.clientTicks();
        Minecraft client = Minecraft.getInstance();
        captionShownGuiTick = client == null ? 0 : client.gui.hud.getGuiTicks();
        if (!isEnabledForEnvironment()) {
            RuntimeChecks.caption(id, text);
            return;
        }

        Step step = new Step(clean(id), clean(title), clean(subtitle), nextCaptionId());
        RecordingEvents.caption(step.captionId(), text, RuntimeChecks.stageOpenedByCaption());
        RuntimeChecks.caption(id, text);
        currentStep = step;
        caption = text;
        log(step.id().isBlank() ? step.title() : step.id() + " - " + step.title());
    }

    public static void log(String message) {
        if (!isEnabledForEnvironment()) {
            return;
        }

        String cleaned = clean(message);
        if (cleaned.isBlank()) {
            return;
        }

        synchronized (LOG_LOCK) {
            while (LOG_LINES.size() >= MAX_LOG_LINES) {
                LOG_LINES.removeFirst();
            }
            LOG_LINES.addLast(cleaned);
        }
    }

    /**
     * Shows a table panel in the top-left corner, replacing any earlier table. Safe to call from
     * the server thread without touching Minecraft client classes.
     */
    public static void showTable(
            String header,
            List<String> columns,
            List<List<String>> rows,
            String status,
            boolean statusGood) {
        Objects.requireNonNull(columns, "columns");
        Objects.requireNonNull(rows, "rows");
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("columns must not be empty");
        }
        List<String> cleanColumns = copyCells(columns);
        List<List<String>> cleanRows = copyRows(rows, cleanColumns.size());
        currentTable = new HudTable(clean(header), cleanColumns, cleanRows, clean(status), statusGood);
    }

    /** Removes the top-left table panel. Safe to call from the server thread. */
    public static void clearTable() {
        currentTable = null;
    }

    /** Puts the performance overlay at {@code placement} until the next call or the next recording. */
    public static void placePerformanceOverlay(PerformanceOverlayPlacement placement) {
        overlayPlacement = Objects.requireNonNull(placement, "placement");
    }

    static PerformanceOverlayPlacement performanceOverlayPlacement() {
        return overlayPlacement;
    }

    static void recordPerformancePanelRect(int[] rect) {
        performancePanelRect = rect;
    }

    /**
     * This frame's performance panel, or null when this frame did not draw it, and forgets it. The input
     * overlay calls this once a frame, after the HUD, so a frame that skipped the HUD (a hidden HUD, no
     * player) leaves nothing behind for the next one.
     */
    static int[] consumePerformancePanelRect() {
        int[] rect = performancePanelRect;
        performancePanelRect = null;
        return rect;
    }

    /** The next caption's id: 1 for the first caption of a recording, then one more each time. */
    static int nextCaptionId() {
        return CAPTION_IDS.incrementAndGet();
    }

    static void noteDrawnCaption(int captionId) {
        drawnCaptionId = captionId;
    }

    /**
     * The id of the caption this frame's panel drew, or {@link #NO_CAPTION} when it drew none, and forgets it. The
     * capture calls this once a frame, right before the present, so a frame that skipped the HUD (a hidden HUD, no
     * player) does not repeat the caption of the frame before it.
     */
    static int consumeDrawnCaptionId() {
        int captionId = drawnCaptionId;
        drawnCaptionId = NO_CAPTION;
        return captionId;
    }

    public static void clear() {
        currentStep = null;
        currentTable = null;
        tableCache = null;
        caption = "";
        captionTextLines = 0;
        captionShownTick = 0;
        captionShownGuiTick = 0;
        CAPTION_IDS.set(0);
        drawnCaptionId = NO_CAPTION;
        overlayPlacement = PerformanceOverlayPlacement.TOP_RIGHT;
        performancePanelRect = null;
        synchronized (LOG_LOCK) {
            LOG_LINES.clear();
        }
    }

    /**
     * The lines of text the current caption shows a viewer: its title and its subtitle when each is not blank. The
     * panel draws each on one line, cut with an ellipsis past {@link #MAX_WIDTH}, and its header, scenario id and
     * log lines are the recorder's own and not counted. Counted from the step even when the panel is not drawn, so a
     * rehearsal paces as the recording does.
     */
    static int captionTextLines() {
        return captionTextLines;
    }

    /** The client ticks since the current caption was shown, from the run's client tick count. */
    static int captionAgeTicks() {
        return Math.max(0, RuntimeChecks.clientTicks() - captionShownTick);
    }

    static int captionShownGuiTick() {
        return captionShownGuiTick;
    }

    /** The caption on screen, the title and subtitle of the current step joined by {@code " | "}, or empty. */
    static String caption() {
        return caption;
    }

    private static void render(GuiGraphicsExtractor graphics, net.minecraft.client.DeltaTracker deltaTracker) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || !isEnabledForEnvironment()) {
            return;
        }

        Step step = currentStep;
        List<HudLine> lines = lines(step);
        if (lines.isEmpty()) {
            return;
        }
        noteDrawnCaption(step == null ? NO_CAPTION : step.captionId());

        Font font = client.font;
        int width = 0;
        for (HudLine line : lines) {
            width = Math.max(width, Math.min(MAX_WIDTH, font.width(line.text())));
        }

        int lineHeight = FONT_LINE_HEIGHT + LINE_GAP;
        int panelWidth = panelWidth(width);
        int panelHeight = panelHeight(lines.size());
        int panelX = client.getWindow().getGuiScaledWidth() - panelWidth - SCREEN_MARGIN;
        int panelY = SCREEN_MARGIN;
        graphics.fill(
                panelX, panelY, panelX + panelWidth, panelY + panelHeight, BACKGROUND_COLOR);

        int textY = panelY + PANEL_PADDING;
        for (HudLine line : lines) {
            graphics.text(
                    font,
                    fit(font, line.text(), MAX_WIDTH),
                    panelX + PANEL_PADDING,
                    textY,
                    line.color(),
                    true);
            textY += lineHeight;
        }
        int tableBottom = renderTable(graphics, font);
        renderPerformance(
                graphics,
                font,
                client,
                SCREEN_MARGIN + panelHeight(captionLinesAtMost(SHOWCASE_PROFILE)),
                tableBottom);
    }

    private static int renderTable(GuiGraphicsExtractor graphics, Font font) {
        HudTable table = currentTable;
        if (table == null) {
            tableCache = null;
            return NO_TABLE;
        }
        TableCache cache = tableCache;
        TableLayout layout;
        if (cache != null && cache.table() == table && cache.font() == font) {
            layout = cache.layout();
        } else {
            layout = tableLayout(table.header(), table.columns(), table.rows(), table.status(), font::width);
            tableCache = new TableCache(table, font, layout);
        }

        int lineCount = tableLineCount(table);
        int panelWidth = layout.innerWidth() + PANEL_PADDING * 2;
        int panelHeight = panelHeight(lineCount);
        int panelX = SCREEN_MARGIN;
        int panelY = SCREEN_MARGIN;
        graphics.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, BACKGROUND_COLOR);

        int textX = panelX + PANEL_PADDING;
        int textY = panelY + PANEL_PADDING;
        int lineHeight = FONT_LINE_HEIGHT + LINE_GAP;
        if (!table.header().isBlank()) {
            graphics.text(font, table.header(), textX, textY, HEADER_COLOR, true);
            textY += lineHeight;
        }
        int[] columnX = layout.columnX();
        List<String> columns = table.columns();
        for (int col = 0; col < columns.size(); col++) {
            String heading = columns.get(col);
            if (!heading.isEmpty()) {
                graphics.text(font, heading, textX + columnX[col], textY, LABEL_COLOR, true);
            }
        }
        textY += lineHeight;
        List<List<String>> rows = table.rows();
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            List<String> row = rows.get(rowIndex);
            for (int col = 0; col < row.size(); col++) {
                String cell = row.get(col);
                if (!cell.isEmpty()) {
                    graphics.text(font, cell, textX + columnX[col], textY, TITLE_COLOR, true);
                }
            }
            textY += lineHeight;
        }
        if (!table.status().isBlank()) {
            int statusColor = table.statusGood() ? SUBTITLE_COLOR : STATUS_BAD_COLOR;
            graphics.text(font, table.status(), textX, textY, statusColor, true);
        }
        return panelY + panelHeight;
    }

    private static int tableLineCount(HudTable table) {
        return (table.header().isBlank() ? 0 : 1)
                + 1
                + table.rows().size()
                + (table.status().isBlank() ? 0 : 1);
    }

    /**
     * Computes the inner width and left-aligned column x positions for a table panel. The inner
     * width is the widest of the header, the status line and the table's natural width (each
     * column's widest cell including its heading, plus {@link #MIN_COLUMN_GAP} between columns).
     * Spare width spreads evenly across the gaps between columns, with any remainder added to the
     * first gaps, so the last column's widest cell ends at the inner right edge.
     */
    static TableLayout tableLayout(
            String header,
            List<String> columns,
            List<List<String>> rows,
            String status,
            ToIntFunction<String> textWidth) {
        Objects.requireNonNull(columns, "columns");
        Objects.requireNonNull(rows, "rows");
        Objects.requireNonNull(textWidth, "textWidth");
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("columns must not be empty");
        }

        int columnCount = columns.size();
        int[] columnWidths = new int[columnCount];
        for (int col = 0; col < columnCount; col++) {
            columnWidths[col] = widthOf(columns.get(col), textWidth);
        }
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            List<String> row = Objects.requireNonNull(rows.get(rowIndex), "row");
            if (row.size() != columnCount) {
                throw new IllegalArgumentException(
                        "Row " + rowIndex + " has " + row.size() + " cells, expected " + columnCount);
            }
            for (int col = 0; col < columnCount; col++) {
                columnWidths[col] = Math.max(columnWidths[col], widthOf(row.get(col), textWidth));
            }
        }

        int totalColumnWidth = 0;
        for (int width : columnWidths) {
            totalColumnWidth += width;
        }
        int gapCount = columnCount - 1;
        int naturalWidth = totalColumnWidth + gapCount * MIN_COLUMN_GAP;
        int headerWidth = widthOf(header, textWidth);
        int statusWidth = widthOf(status, textWidth);
        int innerWidth = Math.max(naturalWidth, Math.max(headerWidth, statusWidth));

        int[] columnX = new int[columnCount];
        if (gapCount > 0) {
            int spareWidth = innerWidth - naturalWidth;
            int extraGap = spareWidth / gapCount;
            int remainder = spareWidth % gapCount;
            for (int col = 1; col < columnCount; col++) {
                int gapWidth = MIN_COLUMN_GAP + extraGap + (col - 1 < remainder ? 1 : 0);
                columnX[col] = columnX[col - 1] + columnWidths[col - 1] + gapWidth;
            }
        }
        return new TableLayout(innerWidth, columnX);
    }

    private static int widthOf(String value, ToIntFunction<String> textWidth) {
        String cleaned = clean(value);
        return cleaned.isEmpty() ? 0 : textWidth.applyAsInt(cleaned);
    }

    private static List<String> copyCells(List<String> cells) {
        String[] copy = new String[cells.size()];
        for (int index = 0; index < cells.size(); index++) {
            copy[index] = clean(cells.get(index));
        }
        return List.of(copy);
    }

    private static List<List<String>> copyRows(List<List<String>> rows, int columnCount) {
        ArrayList<List<String>> copy = new ArrayList<>(rows.size());
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            List<String> row = Objects.requireNonNull(rows.get(rowIndex), "row");
            if (row.size() != columnCount) {
                throw new IllegalArgumentException(
                        "Row " + rowIndex + " has " + row.size() + " cells, expected " + columnCount);
            }
            copy.add(copyCells(row));
        }
        return List.copyOf(copy);
    }

    /**
     * The most lines the caption panel holds: a title card has a header, a title and a subtitle, and a diagnostic
     * panel adds the scenario id and its log lines. The overlay sits under that height, so it does not move when a
     * caption has fewer lines.
     */
    static int captionLinesAtMost(boolean showcase) {
        return showcase ? 3 : 4 + MAX_LOG_LINES;
    }

    private static void renderPerformance(
            GuiGraphicsExtractor graphics, Font font, Minecraft client, int captionBottom, int tableBottom) {
        boolean recording = ClientGameTestRecordingSession.isEnabled();
        List<String> lines = recording ? RecordingPerformance.sample(client) : List.of();
        int width = 0;
        for (String line : lines) {
            width = Math.max(width, font.width(line));
        }
        int panelWidth = panelWidth(width);
        int panelHeight = panelHeight(lines.size());
        int[] position = performancePanel(recording, overlayPlacement, client.getWindow().getGuiScaledWidth(),
                client.getWindow().getGuiScaledHeight(), captionBottom, tableBottom, panelWidth, panelHeight,
                client.gui.screen() instanceof ChatScreen);
        recordPerformancePanelRect(position == null ? null : new int[] {position[0], position[1], panelWidth, panelHeight});
        if (position == null) {
            return;
        }
        int panelX = position[0];
        int panelY = position[1];
        graphics.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, BACKGROUND_COLOR);
        int textY = panelY + PANEL_PADDING;
        for (String line : lines) {
            graphics.text(font, line, panelX + PANEL_PADDING, textY, LABEL_COLOR, true);
            textY += FONT_LINE_HEIGHT + LINE_GAP;
        }
    }

    /**
     * The performance overlay's top-left corner, or null when it is not drawn: outside a recording, or hidden.
     * {@link PerformanceOverlayPlacement#TOP_RIGHT} sits right under the caption panel at its tallest, whose bottom
     * edge is {@code captionBottom}. {@link PerformanceOverlayPlacement#TOP_LEFT} sits right under the table panel
     * when one is showing ({@code tableBottom > 0}), or at the top-left margin otherwise. A bottom placement rises
     * above the chat screen's input box while chat is open.
     */
    static int[] performancePanel(boolean recording, PerformanceOverlayPlacement placement, int guiWidth,
            int guiHeight, int captionBottom, int tableBottom, int panelWidth, int panelHeight, boolean chatOpen) {
        if (!recording) {
            return null;
        }
        int left = SCREEN_MARGIN;
        int right = guiWidth - panelWidth - SCREEN_MARGIN;
        int topLeft = tableBottom > NO_TABLE ? tableBottom + LINE_GAP : SCREEN_MARGIN;
        int bottom = guiHeight - panelHeight - SCREEN_MARGIN - (chatOpen ? CHAT_INPUT_HEIGHT : 0);
        return switch (placement) {
            case TOP_RIGHT -> new int[] {right, captionBottom + LINE_GAP};
            case TOP_LEFT -> new int[] {left, topLeft};
            case BOTTOM_LEFT -> new int[] {left, bottom};
            case BOTTOM_RIGHT -> new int[] {right, bottom};
            case HIDDEN -> null;
        };
    }

    private static List<HudLine> lines(Step step) {
        ArrayList<HudLine> lines = new ArrayList<>();
        lines.add(new HudLine(SHOWCASE_PROFILE ? "Feature showcase" : "GameTest Recording", HEADER_COLOR));

        if (step != null) {
            if (!SHOWCASE_PROFILE && !step.id().isBlank()) {
                lines.add(new HudLine("Scenario: " + step.id(), LABEL_COLOR));
            }
            if (!step.title().isBlank()) {
                lines.add(new HudLine(step.title(), TITLE_COLOR));
            }
            if (!step.subtitle().isBlank()) {
                lines.add(new HudLine(step.subtitle(), SUBTITLE_COLOR));
            }
        }

        if (SHOWCASE_PROFILE) {
            return lines;
        }

        List<String> logs;
        synchronized (LOG_LOCK) {
            logs = List.copyOf(LOG_LINES);
        }
        for (String log : logs) {
            lines.add(new HudLine("› " + log, LOG_COLOR));
        }

        return lines;
    }

    /**
     * Whether the caption panel fits a GUI of this size. The overlay standard is 1920x1080 at GUI scale 3,
     * a 640x360 GUI; a test run uses 854x480 at scale 2, a 427x240 GUI. The widest text the panel draws is
     * {@link #MAX_WIDTH} pixels and a diagnostic step fills {@link #MAX_LOG_LINES} log lines, so this is
     * the worst case the panel has to fit.
     */
    static boolean fits(int guiWidth, int guiHeight, int textWidth, int lineCount) {
        return panelWidth(textWidth) + SCREEN_MARGIN <= guiWidth
                && panelHeight(lineCount) + SCREEN_MARGIN <= guiHeight;
    }

    static int panelWidth(int textWidth) {
        return Math.min(MAX_WIDTH, textWidth) + PANEL_PADDING * 2;
    }

    static int panelHeight(int lineCount) {
        int lineHeight = FONT_LINE_HEIGHT + LINE_GAP;
        return lineCount * lineHeight + PANEL_PADDING * 2 - LINE_GAP;
    }

    private static String fit(Font font, String text, int maxWidth) {
        if (font.width(text) <= maxWidth) {
            return text;
        }

        String suffix = "…";
        int end = text.length();
        while (end > 0 && font.width(text.substring(0, end) + suffix) > maxWidth) {
            end--;
        }
        return end == 0 ? suffix : text.substring(0, end).stripTrailing() + suffix;
    }

    /** The caption's line, the title and subtitle as {@code showStep} cleans them, joined by {@code " | "}. */
    static String captionOf(String title, String subtitle) {
        String cleanTitle = clean(title);
        String cleanSubtitle = clean(subtitle);
        return cleanSubtitle.isBlank() ? cleanTitle : cleanTitle + " | " + cleanSubtitle;
    }

    private static String clean(String value) {
        return value == null ? "" : value.strip().replace('\n', ' ');
    }

    public static String enumLabel(Enum<?> value) {
        if (value == null) {
            return "";
        }
        String[] parts = value.name().toLowerCase(Locale.ROOT).split("_");
        for (int index = 0; index < parts.length; index++) {
            if (!parts[index].isEmpty()) {
                parts[index] = Character.toUpperCase(parts[index].charAt(0)) + parts[index].substring(1);
            }
        }
        return String.join(" ", parts);
    }

    record TableLayout(int innerWidth, int[] columnX) {
    }

    private record HudTable(
            String header,
            List<String> columns,
            List<List<String>> rows,
            String status,
            boolean statusGood) {
    }

    private record TableCache(HudTable table, Font font, TableLayout layout) {
    }

    private record Step(String id, String title, String subtitle, int captionId) {
    }

    private record HudLine(String text, int color) {
    }
}
