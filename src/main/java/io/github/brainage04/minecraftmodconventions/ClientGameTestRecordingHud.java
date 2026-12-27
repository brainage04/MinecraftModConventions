package io.github.brainage04.minecraftmodconventions;

import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.LevelLoadingScreen;
import net.minecraft.resources.Identifier;
import net.minecraft.util.ARGB;

import io.github.brainage04.minecraftmodconventions.RecordingPerformanceStats.OverlayLine;
import io.github.brainage04.minecraftmodconventions.mixin.ChatScreenAccessor;
import io.github.brainage04.minecraftmodconventions.mixin.HudAccessor;
import org.jspecify.annotations.Nullable;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.ToIntFunction;
import java.util.stream.IntStream;

public final class ClientGameTestRecordingHud {
    static final Identifier HUD_ID = Identifier.fromNamespaceAndPath(MinecraftModConventions.MOD_ID, "gametest_recording_feedback");
    private static final boolean SHOWCASE_PROFILE =
            "showcase".equals(System.getenv(GameTestRecorderEnvironment.RECORDING_PROFILE_ENV));
    /** As the game's own backdrop has it (GuiGraphicsExtractor.java:296-297 in 26.3). */
    private static final int ACTION_BAR_PADDING = 2;
    private static final int SCREEN_MARGIN = ShowcaseStandard.SCREEN_MARGIN;
    private static final int PANEL_PADDING = ShowcaseStandard.PANEL_PADDING;
    private static final int LINE_GAP = ShowcaseStandard.LINE_GAP;
    static final int CHAT_INPUT_HEIGHT = 14;
    static final int FONT_LINE_HEIGHT = 9;
    /** The rows of a line below its letters, which are 7 high. */
    private static final int EMPTY_ROWS = 2;
    /** Font.width counts the empty column behind the last letter. */
    private static final int EMPTY_COLUMNS = 1;
    static final int MIN_COLUMN_GAP = 8;
    // ChatComponent.BOTTOM_MARGIN, private at ChatComponent.java:47 in 26.3.
    private static final int CHAT_BOTTOM_MARGIN = 40;
    /** Blinks behind the text (TextCursorUtils.java:8 in 26.3). */
    private static final String CHAT_CURSOR = "_";
    private static FilmVersion filmVersion;
    private static List<String> widestCaption = List.of();
    private static int performanceBottom;
    /** The search field of a config editor ends here, at every GUI scale. */
    private static final int EDITOR_HEADER = 58;
    private static int[][] besideTheKeyboard = {};
    private static final String[] EDITOR_PANELS = {"stopwatch", "caption", "performance overlay", "table", "keyboard", "mouse"};
    /** Where these stand while a config editor is open. */
    private static int[][] inEditorAt = {};
    private static int leastCaptionTop;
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
    private static volatile String caption = "";
    private static volatile int captionTextLines;
    private static volatile int captionShownTick;
    private static volatile int captionShownGuiTick;
    private static volatile PerformanceOverlayPlacement overlayPlacement = PerformanceOverlayPlacement.TOP_LEFT;
    private static final AtomicInteger CAPTION_IDS = new AtomicInteger();
    private static volatile int drawnCaptionId = NO_CAPTION;
    private static int warnedCaptionId = NO_CAPTION;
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
        if (ClientGameTestRecordingSession.isEnabled()) {
            filmVersion = FilmVersion.ofRunningGame();
            ClientGameTestRecordingSession.describeFilm(filmVersion.evidence());
        }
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
        measuredStep(id, title, subtitle, null, detail);
    }

    static void measuredStep(final String id, final String title, final String subtitle,
                             final @Nullable String largestSubtitle, final String detail) {
        CaptionWording.requireWording(title);
        CaptionWording.requireWording(subtitle);
        CaptionWording.requireWording(detail);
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

        Step step = new Step(clean(id), clean(title), clean(subtitle),
                largestSubtitle == null ? null : clean(largestSubtitle), clean(detail), nextCaptionId());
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

    static void captionTop(int top) {
        leastCaptionTop = top;
    }

    static int performanceBottom() {
        return performanceBottom;
    }

    static PerformanceOverlayPlacement performanceOverlayPlacement() {
        return overlayPlacement;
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

    static void noteCutOff(String line, int lineWidth, int mostWidth) {
        noteEllipsis(line);
        if (lineWidth > mostWidth) {
            RecordingFaults.note(RecordingFaults.Rule.R8, String.format(Locale.ROOT,
                    "a panel line is %d wide in a box of %d: \"%s\"", lineWidth, mostWidth, line));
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
        overlap.set(null);
        caption = "";
        leastCaptionTop = 0;
        captionTextLines = 0;
        captionShownTick = 0;
        captionShownGuiTick = 0;
        besideTheKeyboard = new int[0][];
        inEditorAt = new int[0][];
        CAPTION_IDS.set(0);
        drawnCaptionId = NO_CAPTION;
        warnedCaptionId = NO_CAPTION;
        overlayPlacement = PerformanceOverlayPlacement.TOP_LEFT;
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
        // A recording draws the panels last of all, or a menu's background would darken them.
        if (!ClientGameTestRecordingSession.isEnabled()) {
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
        int captionTop = Math.max(leastCaptionTop, EffectIcons.takeCaptionTop());
        inEditorAt = new int[0][];
        Minecraft client = Minecraft.getInstance();
        if (client.player == null || !isEnabledForEnvironment() || UiTrace.isChecking()
                || client.gui.hud.isHidden() && !scenic || client.gui.screen() instanceof LevelLoadingScreen) {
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
        int guiHeight = client.getWindow().getGuiScaledHeight();
        int guiScale = client.getWindow().getGuiScale();
        int mostBesideClock = maxTextWidth(guiWidth, guiHeight, guiScale);
        int[] clockPlace = FilmClock.place(panelWidth(performanceTextWidth(font, mostBesideClock)), guiScale);
        RecordingEvents.stopwatch(clockPlace[0], clockPlace[1]);
        int[] clock = FilmClock.rect(clockPlace, guiHeight, guiScale);
        // An editor's list has the names at the left and the buttons at the right, so the panels stand between them. They are
        // stacked on the keyboard, because a search leaves its results at the top, and there their tooltips open.
        int[][] keys = InputOverlay.rects(client);
        boolean inEditor = keys[1] != null && KeyboardPlace.inEditor(client);
        int mostWidth = inEditor ? textWidth(FilmKeyboard.WIDTH / guiScale) : mostBesideClock;
        List<HudLine> wrapped = wrapped(lines, mostWidth, font::width);
        widestCaption = FixedNumbers.widest(widestCaption, wrapped.stream().map(HudLine::widest).toList(), font::width);
        int width = 0;
        for (String line : widestCaption) {
            int lineWidth = font.width(line);
            noteCutOff(line, lineWidth, mostWidth);
            width = Math.max(width, lineWidth);
        }

        int lineHeight = FONT_LINE_HEIGHT + LINE_GAP;
        int panelWidth = panelWidth(width);
        int panelHeight = panelHeight(wrapped.size());
        int panelX = inEditor ? KeyboardPlace.editorLeft(client) : guiWidth - panelWidth - SCREEN_MARGIN;
        int panelY = inEditor ? keys[1][1] - LINE_GAP - panelHeight : captionTop;
        graphics.fill(
                panelX, panelY, panelX + panelWidth, panelY + panelHeight, BACKGROUND_COLOR);

        int textY = panelY + PANEL_PADDING;
        OverlayStillness.Frame shown =
                new OverlayStillness.Frame("caption panel",
                        List.of(inEditor, inEditor ? keys[1][1] : captionTop, mayGrow(wrapped, widestCaption)),
                        panelX, panelY, panelWidth, panelHeight);
        for (int index = 0; index < wrapped.size(); index++) {
            HudLine line = wrapped.get(index);
            List<FixedNumbers.Part> parts = FixedNumbers.placed(line.text(), widestCaption.get(index), font::width);
            int textX = panelX + panelWidth - PANEL_PADDING + EMPTY_COLUMNS - font.width(widestCaption.get(index));
            for (FixedNumbers.Part part : parts) {
                graphics.text(font, part.text(), textX + part.x(), textY, line.color(), true);
            }
            shown.wrappedLine(parts, textX, textY);
            textY += lineHeight;
        }
        OverlayStillness.drawn(shown);
        int[] captionRect = {panelX, panelY, panelWidth, panelHeight};
        int[] performanceRect = renderPerformance(
                graphics,
                font,
                client,
                inEditor,
                mostWidth,
                inEditor ? panelY : captionTop + panelHeight(Math.max(captionLinesAtMost(SHOWCASE_PROFILE), wrapped.size())));
        performanceBottom = performanceRect == null ? 0 : performanceRect[1] + performanceRect[3];
        int[] tableRect = renderTable(graphics, font, clock,
                overlayPlacement == PerformanceOverlayPlacement.TOP_LEFT && !inEditor ? performanceRect : null);
        if (inEditor) {
            inEditorAt = new int[][] {clock, captionRect, performanceRect, tableRect, keys[0], keys[1]};
            noteOverlap(SHOWCASE_PROFILE, overlapOf(
                    "search field", new int[] {0, 0, guiWidth, EDITOR_HEADER}, "performance overlay", performanceRect));
        }
        noteOverlap(SHOWCASE_PROFILE, firstOverlap(
                new String[] {"stopwatch", "caption", "performance overlay", "table", "chat", "keyboard", "mouse"},
                clock, captionRect, performanceRect, tableRect, chatRect(client),
                keys[0], keys[1]));
        int[] subtitles = FilmSubtitles.takeRect();
        int[] actionBar = actionBarRect(client, font);
        besideTheKeyboard = new int[][] {performanceRect, tableRect, subtitles, actionBar};
        noteOverlap(SHOWCASE_PROFILE, overlapOf("subtitles", subtitles, "caption", captionRect));
        noteOverlap(SHOWCASE_PROFILE, overlapOf("subtitles", subtitles, "table", tableRect));
        noteOverlap(SHOWCASE_PROFILE, overlapOf("subtitles", subtitles, "keyboard", keys[0]));
        noteOverlap(SHOWCASE_PROFILE, overlapOf("subtitles", subtitles, "mouse", keys[1]));
        noteOverlap(SHOWCASE_PROFILE, overlapOf("action bar", actionBar, "keyboard", keys[0]));
        noteOverlap(SHOWCASE_PROFILE, overlapOf("action bar", actionBar, "mouse", keys[1]));
        noteOverlap(SHOWCASE_PROFILE, overlapOf("typed line", typedLineRect(client, font), "keyboard", keys[0]));
        int[][] sides = HotbarSides.rects(client);
        noteOverlap(SHOWCASE_PROFILE, firstOverlap(
                new String[] {"attack indicator", "offhand slot", "keyboard"}, sides[0], sides[1], keys[0]));
    }

    /**
     * What the keyboard may not stand on when it makes room for a menu, with nulls for what is not in the picture. In an editor
     * the performance overlay stands above the keyboard, wherever it was before.
     */
    static int[][] shownBesideTheKeyboard(Minecraft client, boolean inEditor) {
        int[][] shown = Arrays.copyOf(besideTheKeyboard, besideTheKeyboard.length + 1);
        shown[besideTheKeyboard.length] = chatRect(client);
        if (inEditor && besideTheKeyboard.length > 0) {
            shown[0] = null;
        }
        return shown;
    }

    /** A config editor explains its settings in tooltips, so the film's panels stay clear of them. */
    static void noteTooltip(int[] tooltip) {
        for (int index = 0; index < inEditorAt.length; index++) {
            noteOverlap(SHOWCASE_PROFILE, overlapOf("tooltip", tooltip, EDITOR_PANELS[index], inEditorAt[index]));
        }
    }

    static String firstOverlap(String[] names, int[]... rects) {
        for (int first = 0; first < rects.length; first++) {
            for (int second = first + 1; second < rects.length; second++) {
                String message = overlapOf(names[first], rects[first], names[second], rects[second]);
                if (message != null) {
                    return message;
                }
            }
        }
        return null;
    }

    /** The backdrop of the chat lines in the picture, or null while there are none. */
    private static int[] chatRect(Minecraft client) {
        if (client.gui.hud.isHidden()) {
            return null;
        }
        int lines = ClientGameTestCommands.shownChatLines(client);
        double scale = client.options.chatScale().get();
        int height = (int) Math.ceil(lines * FONT_LINE_HEIGHT * (client.options.chatLineSpacing().get() + 1.0) * scale);
        return lines == 0 ? null : new int[] {0, client.getWindow().getGuiScaledHeight() - CHAT_BOTTOM_MARGIN
                - ChatAboveIcons.lift(client) - height,
                InputOverlay.chatColumnWidth(client), height};
    }

    /** The dark backdrop that chat has. The game's option for it would also darken titles and item names. */
    public static void drawActionBarBackdrop(
            GuiGraphicsExtractor graphics, int textX, int textY, int textWidth, int textColour) {
        if (ClientGameTestRecordingSession.isEnabled()) {
            float opacity = Minecraft.getInstance().options.textBackgroundOpacity().get().floatValue();
            graphics.fill(
                    textX - ACTION_BAR_PADDING,
                    textY - ACTION_BAR_PADDING,
                    textX + textWidth + ACTION_BAR_PADDING,
                    textY + FONT_LINE_HEIGHT + ACTION_BAR_PADDING,
                    ARGB.multiply(ARGB.colorFromFloat(opacity, 0.0F, 0.0F, 0.0F), textColour));
        }
    }

    /** The text above the hotbar, or null while there is none. */
    private static int[] actionBarRect(Minecraft client, Font font) {
        HudAccessor hud = (HudAccessor) client.gui.hud;
        if (client.gui.hud.isHidden() || hud.minecraftmodconventions$actionBar() == null
                || hud.minecraftmodconventions$actionBarTicks() <= 0) {
            return null;
        }
        return actionBarRect(client.getWindow().getGuiScaledWidth(), client.getWindow().getGuiScaledHeight(),
                font.width(hud.minecraftmodconventions$actionBar()));
    }

    private static int[] typedLineRect(Minecraft client, Font font) {
        if (!(client.gui.screen() instanceof ChatScreen chat)) {
            return null;
        }
        String line = ((ChatScreenAccessor) chat).minecraftmodconventions$input().getValue();
        return typedLineRect(client.getWindow().getGuiScaledHeight(), font.width(line + CHAT_CURSOR));
    }

    // ChatScreen.java:56 in 26.3.
    static int[] typedLineRect(int guiHeight, int textWidth) {
        return new int[] {4, guiHeight - 12, textWidth, 12};
    }

    // Hud.extractOverlayMessage, Hud.java:345-350 in 26.3.
    static int[] actionBarRect(int guiWidth, int guiHeight, int textWidth) {
        return new int[] {
                guiWidth / 2 - textWidth / 2 - ACTION_BAR_PADDING,
                guiHeight - 72 - ACTION_BAR_PADDING,
                textWidth + 2 * ACTION_BAR_PADDING,
                FONT_LINE_HEIGHT + 2 * ACTION_BAR_PADDING};
    }

    private static int[] renderTable(GuiGraphicsExtractor graphics, Font font, int[] clock, int[] overlayAbove) {
        HudTable table = currentTable;
        if (table == null) {
            return null;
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
        int panelWidth = panelWidth(innerWidth);
        int panelHeight = panelHeight(lineCount);
        int panelX = SCREEN_MARGIN;
        int panelY = tableTop(clock, panelWidth, overlayAbove);
        graphics.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, BACKGROUND_COLOR);
        OverlayStillness.Frame shown =
                new OverlayStillness.Frame("table panel", panelY, panelX, panelY, panelWidth, panelHeight);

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
        return new int[] {panelX, panelY, panelWidth, panelHeight};
    }

    /** Under an overlay in the same corner, or else beside the stopwatch if the table is narrow enough, or below it. */
    static int tableTop(int[] clock, int panelWidth, int[] overlayAbove) {
        if (overlayAbove != null) {
            return overlayAbove[1] + overlayAbove[3] + LINE_GAP;
        }
        return panelWidth <= clock[0] - 2 * SCREEN_MARGIN ? SCREEN_MARGIN : clock[1] + clock[3] + LINE_GAP;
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

    private static int[] renderPerformance(
            GuiGraphicsExtractor graphics, Font font, Minecraft client, boolean inEditor, int mostWidth, int captionEdge) {
        boolean recording = ClientGameTestRecordingSession.isEnabled();
        List<OverlayLine> lines = new ArrayList<>();
        if (recording) {
            lines.addAll(RecordingPerformance.sample(client));
            if (!inEditor) {
                lines.addAll(filmVersion.lines(font::width, mostWidth));
            }
        }
        int width = inEditor ? RecordingPerformanceStats.WIDEST_READING.width(font::width) : performanceTextWidth(font, mostWidth);
        for (OverlayLine line : lines) {
            width = Math.max(width, line.width(font::width));
        }
        int panelWidth = panelWidth(width);
        int panelHeight = panelHeight(lines.size());
        int[] position = performancePanel(recording, overlayPlacement, client.getWindow().getGuiScaledWidth(),
                client.getWindow().getGuiScaledHeight(), captionEdge, panelWidth, panelHeight,
                client.gui.screen() instanceof ChatScreen, InputOverlay.top(client));
        if (position == null) {
            return null;
        }
        if (inEditor) {
            position = new int[] {KeyboardPlace.editorLeft(client), captionEdge - LINE_GAP - panelHeight};
        }
        lines.forEach(line -> noteCutOff(line.text(), line.width(font::width), mostWidth));
        int panelX = position[0];
        int panelY = position[1];
        graphics.fill(panelX, panelY, panelX + panelWidth, panelY + panelHeight, BACKGROUND_COLOR);
        int textY = panelY + PANEL_PADDING;
        OverlayStillness.Frame shown = new OverlayStillness.Frame("performance overlay",
                List.of(inEditor, overlayPlacement, captionEdge, client.gui.screen() instanceof ChatScreen),
                panelX, panelY, panelWidth, panelHeight);
        for (OverlayLine line : lines) {
            List<FixedNumbers.Part> parts = FixedNumbers.placed(line, textWidth(panelWidth), font::width);
            for (FixedNumbers.Part part : parts) {
                graphics.text(font, part.text(), panelX + PANEL_PADDING + part.x(), textY, LABEL_COLOR, true);
            }
            shown.line(parts, panelX + PANEL_PADDING, textY);
            textY += FONT_LINE_HEIGHT + LINE_GAP;
        }
        OverlayStillness.drawn(shown);
        return new int[] {panelX, panelY, panelWidth, panelHeight};
    }

    /** Without the readings, which stay narrower, so that the stopwatch beside the overlay never moves. */
    private static int performanceTextWidth(Font font, int mostWidth) {
        int width = RecordingPerformanceStats.WIDEST_READING.width(font::width);
        if (filmVersion != null) {
            for (OverlayLine line : filmVersion.lines(font::width, mostWidth)) {
                width = Math.max(width, line.width(font::width));
            }
        }
        return width;
    }

    static int[] performancePanel(boolean recording, PerformanceOverlayPlacement placement, int guiWidth,
            int guiHeight, int captionBottom, int panelWidth, int panelHeight, boolean chatOpen, int keysTop) {
        if (!recording) {
            return null;
        }
        int left = SCREEN_MARGIN;
        int right = guiWidth - panelWidth - SCREEN_MARGIN;
        int bottom = guiHeight - panelHeight - SCREEN_MARGIN - (chatOpen ? CHAT_INPUT_HEIGHT : 0);
        return switch (placement) {
            case TOP_RIGHT -> new int[] {right, captionBottom + LINE_GAP};
            case TOP_LEFT -> new int[] {left, SCREEN_MARGIN};
            case BOTTOM_LEFT -> new int[] {left, bottom};
            case BOTTOM_RIGHT -> new int[] {right, Math.min(bottom, keysTop - panelHeight - LINE_GAP)};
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
                lines.add(new HudLine(step.title(), TITLE_COLOR, true));
            }
            if (!step.subtitle().isBlank()) {
                lines.add(new HudLine(step.subtitle(), SUBTITLE_COLOR, true, step.largestSubtitle()));
            }
            if (!step.detail().isBlank()) {
                lines.add(new HudLine(step.detail(), DETAIL_COLOR, true));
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

    /** The panel around text of this {@code Font.width}, with the same space at both sides of the letters. */
    static int panelWidth(int textWidth) {
        return textWidth - EMPTY_COLUMNS + PANEL_PADDING * 2;
    }

    private static int textWidth(int panelWidth) {
        return panelWidth + EMPTY_COLUMNS - PANEL_PADDING * 2;
    }

    /** The panel around these lines, with as much space below the letters as above them. */
    static int panelHeight(int lineCount) {
        int lineHeight = FONT_LINE_HEIGHT + LINE_GAP;
        return lineCount * lineHeight - LINE_GAP - EMPTY_ROWS + PANEL_PADDING * 2;
    }

    static int maxTextWidth(int guiWidth, int guiHeight, int guiScale) {
        return textWidth(FilmClock.mostPanelWidth(guiWidth, guiHeight, guiScale));
    }

    static List<HudLine> wrapped(List<HudLine> lines, int maxWidth, ToIntFunction<String> textWidth) {
        return wrapped(lines, maxWidth, textWidth,
                text -> MinecraftModConventions.LOGGER.warn("Caption leaves one word on its last line: {}", text));
    }

    static List<HudLine> wrapped(final List<HudLine> lines, final int maxWidth,
                                 final ToIntFunction<String> textWidth, final Consumer<String> warn) {
        final ArrayList<HudLine> out = new ArrayList<>(lines.size());
        final int id = drawnCaptionId;
        boolean warned = false;
        for (HudLine line : lines) {
            final List<String> parts = wrap(line.widest(), maxWidth, MAX_BLOCK_LINES, textWidth);
            if (id != warnedCaptionId && line.caption() && parts.size() > 1
                    && !parts.getLast().contains(" ") && !parts.getLast().endsWith(ELLIPSIS)) {
                warned = true;
                warn.accept(line.text());
            }
            if (line.largest() == null) {
                for (final String part : parts) {
                    out.add(new HudLine(part, line.color(), line.caption()));
                }
            } else {
                final List<String> shown = FixedNumbers.withNumbersOf(line.text(), parts);
                for (int index = 0; index < parts.size(); index++) {
                    out.add(new HudLine(shown.get(index), line.color(), line.caption(), parts.get(index)));
                }
            }
        }
        if (warned) {
            warnedCaptionId = id;
        }
        return out;
    }

    /** The lines that R15 lets grow with their numbers, because no caption says how far they count. */
    static List<String> mayGrow(final List<HudLine> lines, final List<String> widest) {
        return IntStream.range(0, lines.size()).filter(index -> lines.get(index).largest() == null)
                .mapToObj(widest::get).toList();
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

    private record Step(String id, String title, String subtitle, @Nullable String largestSubtitle, String detail,
                        int captionId) {
    }

    record HudLine(String text, int color, boolean caption, @Nullable String largest) {
        HudLine(final String text, final int color) {
            this(text, color, false);
        }

        HudLine(final String text, final int color, final boolean caption) {
            this(text, color, caption, null);
        }

        String widest() {
            return this.largest == null ? this.text : this.largest;
        }
    }
}
