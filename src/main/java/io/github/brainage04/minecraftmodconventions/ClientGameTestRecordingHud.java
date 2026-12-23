package io.github.brainage04.minecraftmodconventions;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.resources.Identifier;

import io.github.brainage04.minecraftmodconventions.RecordingPerformanceStats.OverlayLine;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.ToIntFunction;

public final class ClientGameTestRecordingHud {
    static final Identifier HUD_ID = Identifier.fromNamespaceAndPath(MinecraftModConventions.MOD_ID, "gametest_recording_feedback");
    private static final boolean SHOWCASE_PROFILE =
            "showcase".equals(System.getenv(GameTestRecorderEnvironment.RECORDING_PROFILE_ENV));
    private static final int SCREEN_MARGIN = ShowcaseStandard.SCREEN_MARGIN;
    private static final int PANEL_PADDING = ShowcaseStandard.PANEL_PADDING;
    private static final int LINE_GAP = ShowcaseStandard.LINE_GAP;
    static final int CHAT_INPUT_HEIGHT = 14;
    static final int FONT_LINE_HEIGHT = 9;
    static final int MIN_COLUMN_GAP = 8;
    static final int NO_TABLE = 0;
    private static final int MAX_WIDTH = 360;
    private static List<String> widestCaption = List.of();
    // scripts/film_clock.py draws the stopwatch in the top left corner of the cut film: 16 pixels of panel.
    static final int BELOW_STOPWATCH = SCREEN_MARGIN + 16 + LINE_GAP;
    static final int MAX_BLOCK_LINES = 4;
    private static final String ELLIPSIS = "…";
    private static final int MAX_LOG_LINES = 6;
    private static final int BACKGROUND_COLOR = 0xA0000000;
    private static final int HEADER_COLOR = 0xFF55FFFF;
    private static final int LABEL_COLOR = 0xFFAAAAAA;
    private static final int TITLE_COLOR = 0xFFFFFFFF;
    private static final int SUBTITLE_COLOR = 0xFF90EE90;
    private static final int STATUS_BAD_COLOR = 0xFFFF5555;
    private static final int LOG_COLOR = 0xFFFFD54F;
    private static final int DETAIL_COLOR = 0xFFFFD54F;
    static final int NO_CAPTION = RecordingHooks.NO_CAPTION;
    private static final Object LOG_LOCK = new Object();
    private static final ArrayDeque<String> LOG_LINES = new ArrayDeque<>(MAX_LOG_LINES);
    private static volatile Step currentStep;
    private static volatile HudTable currentTable;
    private static int[] tableColumnX = new int[0];
    private static String tableShape;
    private static int[] tableWidths;
    private static int[] tableRect;
    private static int[] captionRect;
    private static volatile String caption = "";
    private static volatile int captionTextLines;
    private static volatile int captionShownTick;
    private static volatile int captionShownGuiTick;
    private static volatile PerformanceOverlayPlacement overlayPlacement = PerformanceOverlayPlacement.TOP_RIGHT;
    private static final AtomicInteger CAPTION_IDS = new AtomicInteger();
    private static volatile int drawnCaptionId = NO_CAPTION;
    private static volatile int[] performancePanelRect;
    private static final AtomicReference<String> overlap = new AtomicReference<>();
    private static boolean registered;
    private static boolean scenic;
    private static boolean wasHidden;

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
        showStep(id, title, subtitle, "");
    }

    public static void showStep(String id, String title, String subtitle, String detail) {
        if (RuntimeChecks.isFilmActive()) {
            FilmMeasurements.requireUnmeasured(captionOf(title, subtitle, detail));
        }
        measuredStep(id, title, subtitle, detail);
    }

    static void measuredStep(String id, String title, String subtitle, String detail) {
        CaptionWording.requireDescribesTheMod(title);
        CaptionWording.requireDescribesTheMod(subtitle);
        CaptionWording.requireDescribesTheMod(detail);
        String text = captionOf(title, subtitle, detail);
        captionTextLines = (clean(title).isBlank() ? 0 : 1) + (clean(subtitle).isBlank() ? 0 : 1)
                + (clean(detail).isBlank() ? 0 : 1);
        captionShownTick = RuntimeChecks.clientTicks();
        Minecraft client = Minecraft.getInstance();
        captionShownGuiTick = client == null ? 0 : client.gui.hud.getGuiTicks();
        if (!isEnabledForEnvironment()) {
            RuntimeChecks.caption(id, text);
            return;
        }

        Step step = new Step(clean(id), clean(title), clean(subtitle), clean(detail), nextCaptionId());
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

    public static void clearTable() {
        currentTable = null;
    }

    public static void placePerformanceOverlay(PerformanceOverlayPlacement placement) {
        overlayPlacement = Objects.requireNonNull(placement, "placement");
    }

    static PerformanceOverlayPlacement performanceOverlayPlacement() {
        return overlayPlacement;
    }

    static void recordPerformancePanelRect(int[] rect) {
        performancePanelRect = rect;
    }

    static int[] consumePerformancePanelRect() {
        int[] rect = performancePanelRect;
        performancePanelRect = null;
        return rect;
    }

    static String overlapOf(String firstName, int[] first, String secondName, int[] second) {
        if (first == null || second == null) {
            return null;
        }
        boolean across = first[0] < second[0] + second[2] && second[0] < first[0] + first[2];
        boolean down = first[1] < second[1] + second[3] && second[1] < first[1] + first[3];
        if (!(across && down)) {
            return null;
        }
        return String.format(
                Locale.ROOT,
                "R7 FAIL HUD elements overlap: the %s panel (x %d..%d, y %d..%d) and the %s panel (x %d..%d, y %d..%d)"
                        + " share pixels, so the film hides text behind text",
                firstName, first[0], first[0] + first[2], first[1], first[1] + first[3],
                secondName, second[0], second[0] + second[2], second[1], second[1] + second[3]);
    }

    static void noteOverlap(boolean showcase, String message) {
        if (showcase && message != null) {
            overlap.compareAndSet(null, message);
        }
    }

    static void noteCutOff(String line, int lineWidth) {
        noteEllipsis(line);
        if (lineWidth > MAX_WIDTH) {
            RecordingFaults.note(RecordingFaults.Rule.R8, String.format(Locale.ROOT,
                    "a panel line is %d wide in a box of %d: \"%s\"", lineWidth, MAX_WIDTH, line));
        }
    }

    static void noteEllipsis(String text) {
        if (text.endsWith(ELLIPSIS) || text.endsWith("...")) {
            RecordingFaults.note(RecordingFaults.Rule.R8, "a panel line is cut off: \"" + text + "\"");
        }
    }

    static String takeOverlap() {
        return overlap.getAndSet(null);
    }

    static int nextCaptionId() {
        return CAPTION_IDS.incrementAndGet();
    }

    static void noteDrawnCaption(int captionId) {
        drawnCaptionId = captionId;
    }

    static int consumeDrawnCaptionId() {
        int captionId = drawnCaptionId;
        drawnCaptionId = NO_CAPTION;
        return captionId;
    }

    public static void clear() {
        currentStep = null;
        currentTable = null;
        tableShape = null;
        tableRect = null;
        captionRect = null;
        overlap.set(null);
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

    static int captionTextLines() {
        return captionTextLines;
    }

    static int captionAgeTicks() {
        return Math.max(0, RuntimeChecks.clientTicks() - captionShownTick);
    }

    static int captionShownGuiTick() {
        return captionShownGuiTick;
    }

    static String caption() {
        return caption;
    }

    private static void render(GuiGraphicsExtractor graphics, net.minecraft.client.DeltaTracker deltaTracker) {
        if (!scenic) {
            renderPanels(graphics);
        }
    }

    static void scenicView(Minecraft client, boolean enabled) {
        if (scenic == enabled) {
            return;
        }
        if (enabled) {
            wasHidden = client.gui.hud.isHidden();
        }
        scenic = enabled;
        if (client.gui.hud.isHidden() != (enabled || wasHidden)) {
            client.gui.hud.toggle();
        }
    }

    static boolean scenic() {
        return scenic;
    }

    static void renderPanels(GuiGraphicsExtractor graphics) {
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || !isEnabledForEnvironment() || UiTrace.isChecking()) {
            return;
        }

        Step step = currentStep;
        List<HudLine> lines = lines(step);
        if (lines.isEmpty()) {
            return;
        }
        noteDrawnCaption(step == null ? NO_CAPTION : step.captionId());

        Font font = client.font;
        int guiWidth = client.getWindow().getGuiScaledWidth();
        List<HudLine> wrapped = wrapped(lines, maxTextWidth(guiWidth), font::width);
        widestCaption = FixedNumbers.widest(widestCaption, wrapped.stream().map(HudLine::text).toList(), font::width);
        int width = 0;
        for (String line : widestCaption) {
            int lineWidth = font.width(line);
            noteCutOff(line, lineWidth);
            width = Math.max(width, lineWidth);
        }

        int lineHeight = FONT_LINE_HEIGHT + LINE_GAP;
        int panelWidth = panelWidth(width);
        int panelHeight = panelHeight(wrapped.size());
        int panelX = guiWidth - panelWidth - SCREEN_MARGIN;
        int panelY = SCREEN_MARGIN;
        graphics.fill(
                panelX, panelY, panelX + panelWidth, panelY + panelHeight, BACKGROUND_COLOR);

        int textY = panelY + PANEL_PADDING;
        OverlayStillness.Frame shown =
                new OverlayStillness.Frame("caption panel", widestCaption, panelX, panelY, panelWidth, panelHeight);
        for (int index = 0; index < wrapped.size(); index++) {
            HudLine line = wrapped.get(index);
            List<FixedNumbers.Part> parts = FixedNumbers.placed(line.text(), widestCaption.get(index), font::width);
            int textX = panelX + panelWidth - PANEL_PADDING - font.width(widestCaption.get(index));
            for (FixedNumbers.Part part : parts) {
                graphics.text(font, part.text(), textX + part.x(), textY, line.color(), true);
            }
            shown.line(parts, textX, textY);
            textY += lineHeight;
        }
        OverlayStillness.drawn(shown);
        captionRect = new int[] {panelX, panelY, panelWidth, panelHeight};
        int tableBottom = renderTable(graphics, font);
        noteOverlap(SHOWCASE_PROFILE, overlapOf("caption", captionRect, "table", tableRect));
        renderPerformance(
                graphics,
                font,
                client,
                SCREEN_MARGIN + panelHeight(Math.max(captionLinesAtMost(SHOWCASE_PROFILE), wrapped.size())),
                tableBottom);
    }

    private static int renderTable(GuiGraphicsExtractor graphics, Font font) {
        HudTable table = currentTable;
        if (table == null) {
            tableRect = null;
            return NO_TABLE;
        }
        List<String> columns = table.columns();
        if (tableColumnX.length < columns.size()) {
            tableColumnX = new int[columns.size()];
        }
        int[] columnX = tableColumnX;
        String shape = FixedNumbers.labels(table.header()) + columns;
        if (!shape.equals(tableShape)) {
            tableShape = shape;
            tableWidths = new int[columns.size() + 1];
        }
        int innerWidth = tableLayout(
                table.header(), columns, table.rows(), table.status(), font::width, columnX, tableWidths);

        int lineCount = tableLineCount(table);
        int panelWidth = innerWidth + PANEL_PADDING * 2;
        int panelHeight = panelHeight(lineCount);
        int panelX = SCREEN_MARGIN;
        int panelY = BELOW_STOPWATCH;
        graphics.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, BACKGROUND_COLOR);
        tableRect = new int[] {panelX, panelY, panelWidth, panelHeight};
        OverlayStillness.Frame shown =
                new OverlayStillness.Frame("table panel", "", panelX, panelY, panelWidth, panelHeight);

        int textX = panelX + PANEL_PADDING;
        int textY = panelY + PANEL_PADDING;
        int lineHeight = FONT_LINE_HEIGHT + LINE_GAP;
        if (!table.header().isBlank()) {
            noteEllipsis(table.header());
            shown.line(FixedNumbers.parts(table.header(), font::width), textX, textY);
            graphics.text(font, table.header(), textX, textY, HEADER_COLOR, true);
            textY += lineHeight;
        }
        for (int col = 0; col < columns.size(); col++) {
            String heading = columns.get(col);
            if (!heading.isEmpty()) {
                noteEllipsis(heading);
                shown.line(FixedNumbers.parts(heading, font::width), textX + columnX[col], textY);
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
                    noteEllipsis(cell);
                    shown.line(FixedNumbers.parts(cell, font::width), textX + columnX[col], textY);
                    graphics.text(font, cell, textX + columnX[col], textY, TITLE_COLOR, true);
                }
            }
            textY += lineHeight;
        }
        if (!table.status().isBlank()) {
            int statusColor = table.statusGood() ? SUBTITLE_COLOR : STATUS_BAD_COLOR;
            noteEllipsis(table.status());
            shown.line(FixedNumbers.parts(table.status(), font::width), textX, textY);
            graphics.text(font, table.status(), textX, textY, statusColor, true);
        }
        OverlayStillness.drawn(shown);
        return panelY + panelHeight;
    }

    private static int tableLineCount(HudTable table) {
        return (table.header().isBlank() ? 0 : 1)
                + 1
                + table.rows().size()
                + (table.status().isBlank() ? 0 : 1);
    }

    static int tableLayout(
            String header,
            List<String> columns,
            List<List<String>> rows,
            String status,
            ToIntFunction<String> textWidth,
            int[] columnX) {
        return tableLayout(header, columns, rows, status, textWidth, columnX, new int[columns.size() + 1]);
    }

    /** Never narrower than {@code widest}, which keeps each column's largest width so far and the panel's last. */
    static int tableLayout(
            String header,
            List<String> columns,
            List<List<String>> rows,
            String status,
            ToIntFunction<String> textWidth,
            int[] columnX,
            int[] widest) {
        Objects.requireNonNull(columns, "columns");
        Objects.requireNonNull(rows, "rows");
        Objects.requireNonNull(textWidth, "textWidth");
        if (columns.isEmpty()) {
            throw new IllegalArgumentException("columns must not be empty");
        }

        int columnCount = columns.size();
        for (int col = 0; col < columnCount; col++) {
            columnX[col] = widthOf(columns.get(col), textWidth);
        }
        for (int rowIndex = 0; rowIndex < rows.size(); rowIndex++) {
            List<String> row = Objects.requireNonNull(rows.get(rowIndex), "row");
            if (row.size() != columnCount) {
                throw new IllegalArgumentException(
                        "Row " + rowIndex + " has " + row.size() + " cells, expected " + columnCount);
            }
            for (int col = 0; col < columnCount; col++) {
                columnX[col] = Math.max(columnX[col], widthOf(row.get(col), textWidth));
            }
        }

        int totalColumnWidth = 0;
        for (int col = 0; col < columnCount; col++) {
            widest[col] = Math.max(widest[col], columnX[col]);
            columnX[col] = widest[col];
            totalColumnWidth += columnX[col];
        }
        int gapCount = columnCount - 1;
        int naturalWidth = totalColumnWidth + gapCount * MIN_COLUMN_GAP;
        int headerWidth = widthOf(header, textWidth);
        int statusWidth = widthOf(status, textWidth);
        int innerWidth = Math.max(widest[columnCount], Math.max(naturalWidth, Math.max(headerWidth, statusWidth)));
        widest[columnCount] = innerWidth;

        int spareWidth = innerWidth - naturalWidth;
        int extraGap = gapCount > 0 ? spareWidth / gapCount : 0;
        int remainder = gapCount > 0 ? spareWidth % gapCount : 0;
        int x = 0;
        for (int col = 0; col < columnCount; col++) {
            int width = columnX[col];
            columnX[col] = x;
            x += width + MIN_COLUMN_GAP + extraGap + (col < remainder ? 1 : 0);
        }
        return innerWidth;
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

    static int captionLinesAtMost(boolean showcase) {
        return showcase ? 3 : 4 + MAX_LOG_LINES;
    }

    private static void renderPerformance(
            GuiGraphicsExtractor graphics, Font font, Minecraft client, int captionBottom, int tableBottom) {
        boolean recording = ClientGameTestRecordingSession.isEnabled();
        List<OverlayLine> lines = recording ? RecordingPerformance.sample(client) : List.of();
        int width = RecordingPerformanceStats.WIDEST_MSPT_LINE.width(font::width);
        for (OverlayLine line : lines) {
            width = Math.max(width, line.width(font::width));
        }
        int panelWidth = panelWidth(width);
        int panelHeight = panelHeight(lines.size());
        int[] position = performancePanel(recording, overlayPlacement, client.getWindow().getGuiScaledWidth(),
                client.getWindow().getGuiScaledHeight(), captionBottom, tableBottom, panelWidth, panelHeight,
                client.gui.screen() instanceof ChatScreen);
        int[] performanceRect = position == null ? null : new int[] {position[0], position[1], panelWidth, panelHeight};
        recordPerformancePanelRect(performanceRect);
        if (position == null) {
            return;
        }
        lines.forEach(line -> noteCutOff(line.text(), line.width(font::width)));
        noteOverlap(SHOWCASE_PROFILE, overlapOf("performance overlay", performanceRect, "caption", captionRect));
        noteOverlap(SHOWCASE_PROFILE, overlapOf("performance overlay", performanceRect, "table", tableRect));
        int panelX = position[0];
        int panelY = position[1];
        graphics.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, BACKGROUND_COLOR);
        int textY = panelY + PANEL_PADDING;
        boolean softwareRenderer = RecordingPerformance.isSoftwareRenderer();
        OverlayStillness.Frame shown = new OverlayStillness.Frame("performance overlay",
                List.of(overlayPlacement, captionBottom, tableBottom, client.gui.screen() instanceof ChatScreen),
                panelX, panelY, panelWidth, panelHeight);
        for (OverlayLine line : lines) {
            int color = softwareRenderer && line.name().equals(RecordingPerformanceStats.GPU) ? STATUS_BAD_COLOR : LABEL_COLOR;
            List<FixedNumbers.Part> parts = line.placed(panelWidth - 2 * PANEL_PADDING, font::width);
            for (FixedNumbers.Part part : parts) {
                graphics.text(font, part.text(), panelX + PANEL_PADDING + part.x(), textY, color, true);
            }
            shown.line(parts, panelX + PANEL_PADDING, textY);
            textY += FONT_LINE_HEIGHT + LINE_GAP;
        }
        OverlayStillness.drawn(shown);
    }

    static int[] performancePanel(boolean recording, PerformanceOverlayPlacement placement, int guiWidth,
            int guiHeight, int captionBottom, int tableBottom, int panelWidth, int panelHeight, boolean chatOpen) {
        if (!recording) {
            return null;
        }
        int left = SCREEN_MARGIN;
        int right = guiWidth - panelWidth - SCREEN_MARGIN;
        int topLeft = tableBottom > NO_TABLE ? tableBottom + LINE_GAP : BELOW_STOPWATCH;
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
            if (!step.detail().isBlank()) {
                lines.add(new HudLine(step.detail(), DETAIL_COLOR));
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

    static int maxTextWidth(int guiWidth) {
        return Math.min(MAX_WIDTH, guiWidth / 2 - SCREEN_MARGIN - 2 * PANEL_PADDING);
    }

    static List<HudLine> wrapped(List<HudLine> lines, int maxWidth, ToIntFunction<String> textWidth) {
        ArrayList<HudLine> out = new ArrayList<>(lines.size());
        for (HudLine line : lines) {
            for (String part : wrap(line.text(), maxWidth, MAX_BLOCK_LINES, textWidth)) {
                out.add(new HudLine(part, line.color()));
            }
        }
        return out;
    }

    static List<String> wrap(String text, int maxWidth, int maxLines, ToIntFunction<String> textWidth) {
        Objects.requireNonNull(text, "text");
        Objects.requireNonNull(textWidth, "textWidth");
        if (maxWidth < 1 || maxLines < 1) {
            throw new IllegalArgumentException("maxWidth and maxLines must be at least 1: " + maxWidth + ", " + maxLines);
        }
        ArrayList<String> out = new ArrayList<>();
        String rest = text.strip();
        while (!rest.isEmpty()) {
            if (out.size() == maxLines) {
                break;
            }
            if (textWidth.applyAsInt(rest) <= maxWidth) {
                out.add(rest);
                return out;
            }
            int fit = Math.max(1, rest.length() - 1);
            while (fit > 1 && textWidth.applyAsInt(rest.substring(0, fit)) > maxWidth) {
                fit--;
            }
            int space = rest.lastIndexOf(' ', fit);
            int end = space > 0 ? space : fit;
            out.add(rest.substring(0, end).stripTrailing());
            rest = rest.substring(end).stripLeading();
        }
        if (!rest.isEmpty()) {
            String cut = out.removeLast();
            while (cut.length() > 1 && textWidth.applyAsInt(cut + ELLIPSIS) > maxWidth) {
                cut = cut.substring(0, cut.length() - 1);
            }
            out.add(cut.stripTrailing() + ELLIPSIS);
        }
        return out;
    }

    static String captionOf(String title, String subtitle) {
        return captionOf(title, subtitle, "");
    }

    static String captionOf(String title, String subtitle, String detail) {
        StringBuilder text = new StringBuilder(clean(title));
        for (String block : new String[] {clean(subtitle), clean(detail)}) {
            if (!block.isBlank()) {
                text.append(" | ").append(block);
            }
        }
        return text.toString();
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

    private record HudTable(
            String header,
            List<String> columns,
            List<List<String>> rows,
            String status,
            boolean statusGood) {
    }

    private record Step(String id, String title, String subtitle, String detail, int captionId) {
    }

    record HudLine(String text, int color) {
    }
}
