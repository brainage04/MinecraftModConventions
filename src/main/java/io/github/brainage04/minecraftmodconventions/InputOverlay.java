package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.function.ToIntFunction;

public final class InputOverlay {
    public static final String ENABLED_PROPERTY = "minecraftmodconventions.clientGameTestRecorder.inputOverlay";

    static final int KEY_SIZE = 21;

    static final int KEY_PADDING = 3;

    static final int SPARE_PIXEL = 1;

    static final int TRAILING_ADVANCE = 1;

    static final int SPARE_LINE_ROWS = 2;

    static final int HOTBAR_HEIGHT = 22;

    static final int SCREEN_MARGIN = ShowcaseStandard.SCREEN_MARGIN;
    private static final int LINE_GAP = ShowcaseStandard.LINE_GAP;

    static final int BACKDROP_OPACITY = 100;

    static final int TEXT_COLOUR = 0xFFFFFFFF;

    static final int HELD_TEXT_COLOUR = 0xFF000000;

    static final float HELD_SHADOW_OFF_PROGRESS = 0.5F;

    static final String SNEAK_LABEL = "SHIFT";

    static final String SPRINT_LABEL = "CTRL";

    static final long TRANSITION_NANOS = 100_000_000L;

    private static final int CURSOR_FILL_COLOUR = 0xFFFFFFFF;
    private static final int CURSOR_OUTLINE_COLOUR = 0xFF000000;

    static final InputOverlayState STATE = new InputOverlayState();
    private static volatile boolean enabled = true;

    private static final int CAP_COUNT = 10;

    private static final float[] PROGRESS = new float[CAP_COUNT];

    private static final int[] LIT_FRAMES = new int[CAP_COUNT];

    private static final String[] KEY_NAMES = new String[CAP_COUNT];

    private static final InputOverlayState.Frame[] FRAMES = newFrames();

    private static long lastNanos;

    private static final String WIDEST_CPS_LABEL = cpsLabel(99, 99);

    private static final String[] LAYOUT_LABELS = {"LMB", "RMB", SNEAK_LABEL, SPRINT_LABEL, "Space", WIDEST_CPS_LABEL};

    private static final int[] layoutWidths = new int[LAYOUT_LABELS.length];
    private static List<Cap> layout;
    private static int layoutWidth;
    private static int layoutHeight;

    private InputOverlay() {
    }

    public static void initialize() {
        enabled = Boolean.parseBoolean(System.getProperty(ENABLED_PROPERTY, "true"));
    }

    public static boolean isEnabled() {
        return enabled && ClientGameTestRecordingSession.isEnabled();
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static void clear() {
        STATE.clear();
        Arrays.fill(PROGRESS, 0.0F);
        lastNanos = 0L;
    }

    public static void onKey(InputConstants.Key key, int action) {
        if (key == null) {
            return;
        }
        RecordingEvents.key(key.getName(), action);
        RuntimeChecks.key(key.getName(), action);
        long now = Util.getMillis();
        if (action == InputConstants.RELEASE) {
            STATE.keyUp(key.getName());
        } else {
            STATE.keyDown(key.getName(), now);
        }
    }

    public static void onMouseButton(int button, int action) {
        onKey(InputConstants.Type.MOUSE.getOrCreate(button), action);
    }

    public static void render(GuiGraphicsExtractor graphics, Minecraft client) {
        if (!isEnabled()) {
            return;
        }
        long now = Util.getMillis();
        long nowNanos = System.nanoTime();
        int performanceTop = performancePanelTop(client);
        List<Cap> caps = layout(client.font);
        int[] origin = panelOrigin(
                graphics.guiWidth(),
                graphics.guiHeight(),
                layoutWidth,
                layoutHeight,
                performanceTop,
                chatColumnWidth(client));
        graphics.nextStratum();
        renderCaps(graphics, client, caps, origin, now, nowNanos);
        boolean pointing = cursorPointing(client);
        if (pointing && hasFreeCursor(client)) {
            renderCursor(graphics, client);
        }
    }

    private static List<Cap> layout(Font font) {
        boolean changed = layout == null;
        for (int index = 0; index < LAYOUT_LABELS.length; index++) {
            int width = font.width(LAYOUT_LABELS[index]);
            if (width != layoutWidths[index]) {
                layoutWidths[index] = width;
                changed = true;
            }
        }
        if (changed) {
            layout = caps(font::width);
            layoutWidth = panelWidth(layout);
            layoutHeight = panelHeight(layout);
        }
        return layout;
    }

    record Cap(String id, String label, int x, int y, int width, int height) {
    }

    static final String CPS_ID = "cps";

    static List<Cap> caps(ToIntFunction<String> textWidth) {
        int size = KEY_SIZE;
        int pad = KEY_PADDING;
        int half = (int) (size * 1.5 + (double) pad / 2);
        int widestButton = Math.max(
                Math.max(textWidth.applyAsInt("LMB"), textWidth.applyAsInt("RMB")),
                Math.max(textWidth.applyAsInt(SNEAK_LABEL), textWidth.applyAsInt(SPRINT_LABEL)));
        int button = Math.max(half, widestButton + SPARE_PIXEL);
        int span = Math.max(
                Math.max(size * 3 + pad * 2, button * 2 + pad),
                Math.max(
                        textWidth.applyAsInt("Space") + SPARE_PIXEL,
                        textWidth.applyAsInt(WIDEST_CPS_LABEL) + SPARE_PIXEL));
        List<Cap> caps = new ArrayList<>(CAP_COUNT);
        caps.add(new Cap("forward", "W", size + pad, 0, size, size));
        int row = size + pad;
        caps.add(new Cap("left", "A", 0, row, size, size));
        caps.add(new Cap("back", "S", size + pad, row, size, size));
        caps.add(new Cap("right", "D", (size + pad) * 2, row, size, size));
        row += size + pad;
        caps.add(new Cap("jump", "Space", 0, row, span, size));
        row += size + pad;
        caps.add(new Cap("attack", "LMB", 0, row, button, size));
        caps.add(new Cap("use", "RMB", span - button, row, button, size));
        row += size + pad;
        caps.add(new Cap(CPS_ID, cpsLabel(0, 0), 0, row, span, size));
        row += size + pad;
        caps.add(new Cap("sneak", SNEAK_LABEL, 0, row, button, size));
        caps.add(new Cap("sprint", SPRINT_LABEL, span - button, row, button, size));
        return caps;
    }

    static int panelWidth(List<Cap> caps) {
        int width = 0;
        for (Cap cap : caps) {
            width = Math.max(width, cap.x() + cap.width());
        }
        return width;
    }

    static int panelHeight(List<Cap> caps) {
        int height = 0;
        for (Cap cap : caps) {
            height = Math.max(height, cap.y() + cap.height());
        }
        return height;
    }

    private static KeyMapping mapping(Minecraft client, String id) {
        return switch (id) {
            case "forward" -> client.options.keyUp;
            case "left" -> client.options.keyLeft;
            case "back" -> client.options.keyDown;
            case "right" -> client.options.keyRight;
            case "jump" -> client.options.keyJump;
            case "sneak" -> client.options.keyShift;
            case "sprint" -> client.options.keySprint;
            case "attack" -> client.options.keyAttack;
            case "use" -> client.options.keyUse;
            default -> throw new IllegalArgumentException("No key mapping for cap " + id);
        };
    }

    static void framesFor(
            InputOverlayState state,
            String[] keyNames,
            int count,
            float[] progress,
            InputOverlayState.Frame[] out) {
        for (int index = 0; index < count; index++) {
            String key = keyNames[index];
            if (key == null) {
                continue;
            }
            int shared = 0;
            while (shared < index && !key.equals(keyNames[shared])) {
                shared++;
            }
            if (shared < index) {
                out[index].copyFrom(out[shared]);
            } else {
                state.frame(key, everyCapDark(key, keyNames, count, progress), out[index]);
            }
        }
    }

    private static boolean everyCapDark(String key, String[] keyNames, int count, float[] progress) {
        for (int index = 0; index < count; index++) {
            if (key.equals(keyNames[index]) && progress[index] != 0.0F) {
                return false;
            }
        }
        return true;
    }

    private static InputOverlayState.Frame[] newFrames() {
        InputOverlayState.Frame[] frames = new InputOverlayState.Frame[CAP_COUNT];
        for (int index = 0; index < frames.length; index++) {
            frames[index] = new InputOverlayState.Frame();
        }
        return frames;
    }

    private static void renderCaps(
            GuiGraphicsExtractor graphics,
            Minecraft client,
            List<Cap> caps,
            int[] origin,
            long now,
            long nowNanos) {
        Font font = client.font;
        long elapsed = lastNanos == 0L ? 0L : nowNanos - lastNanos;
        lastNanos = nowNanos;
        for (int index = 0; index < caps.size(); index++) {
            Cap cap = caps.get(index);
            KEY_NAMES[index] = cap.id().equals(CPS_ID) ? null : mapping(client, cap.id()).saveString();
        }
        framesFor(STATE, KEY_NAMES, caps.size(), PROGRESS, FRAMES);
        for (int index = 0; index < caps.size(); index++) {
            Cap cap = caps.get(index);
            boolean counter = cap.id().equals(CPS_ID);
            if (counter) {
                PROGRESS[index] = 0.0F;
            } else {
                PROGRESS[index] = progressAfter(
                        PROGRESS[index], FRAMES[index], mapping(client, cap.id()).isDown(), elapsed);
            }
            float progress = PROGRESS[index];
            String label = counter
                    ? cpsLabel(
                            clicksPerSecond(client.options.keyAttack, now),
                            clicksPerSecond(client.options.keyUse, now))
                    : cap.label();
            int x = origin[0] + cap.x();
            int y = origin[1] + cap.y();
            graphics.fill(x, y, x + cap.width(), y + cap.height(), backdropColour(progress));
            graphics.text(
                    font,
                    label,
                    x + labelX(cap.width(), font.width(label)),
                    y + labelY(cap.height(), font.lineHeight),
                    textColour(progress),
                    textShadow(progress));
        }
        countLitFrames(LIT_FRAMES, PROGRESS, caps.size());
    }

    static void countLitFrames(int[] counts, float[] progress, int capCount) {
        for (int index = 0; index < capCount; index++) {
            if (progress[index] > 0.0F) {
                counts[index]++;
            }
        }
    }

    public static int litFrames(String capId) {
        List<Cap> caps = layout;
        return caps == null ? 0 : litFramesOf(caps, LIT_FRAMES, capId);
    }

    static int litFramesOf(List<Cap> caps, int[] counts, String capId) {
        int index = capIndex(caps, capId);
        return index < 0 ? 0 : counts[index];
    }

    static int capIndex(List<Cap> caps, String capId) {
        for (int index = 0; index < caps.size(); index++) {
            if (caps.get(index).id().equals(capId)) {
                return index;
            }
        }
        return -1;
    }

    static int labelX(int capWidth, int labelWidth) {
        return Math.floorDiv(capWidth - (labelWidth - TRAILING_ADVANCE), 2);
    }

    static int labelY(int capHeight, int lineHeight) {
        return Math.floorDiv(capHeight - (lineHeight - SPARE_LINE_ROWS), 2);
    }

    static String cpsLabel(int attackClicks, int useClicks) {
        return "%d | %d CPS".formatted(attackClicks, useClicks);
    }

    private static int clicksPerSecond(KeyMapping mapping, long now) {
        return STATE.clicksPerSecond(mapping.saveString(), now);
    }

    static float advance(float progress, boolean down, long elapsedNanos) {
        float amount = Math.min(1.0F, (float) Math.max(0L, elapsedNanos) / TRANSITION_NANOS);
        return down ? Math.min(1.0F, progress + amount) : Math.max(0.0F, progress - amount);
    }

    static float progressAfter(
            float progress, InputOverlayState.Frame frame, boolean mappingDown, long elapsedNanos) {
        if (frame.instant()) {
            return 1.0F;
        }
        return advance(progress, frame.lit() || !frame.queued() && mappingDown, elapsedNanos);
    }

    static int backdropColour(float progress) {
        return ARGB.srgbLerp(
                progress,
                ARGB.color(BACKDROP_OPACITY, 0, 0, 0),
                ARGB.color(BACKDROP_OPACITY, 255, 255, 255));
    }

    static int textColour(float progress) {
        return ARGB.srgbLerp(progress, TEXT_COLOUR, HELD_TEXT_COLOUR);
    }

    static boolean textShadow(float progress) {
        return progress < HELD_SHADOW_OFF_PROGRESS;
    }

    private static void renderCursor(GuiGraphicsExtractor graphics, Minecraft client) {
        int x = (int) client.mouseHandler.getScaledXPos(client.getWindow());
        int y = (int) client.mouseHandler.getScaledYPos(client.getWindow());
        for (int row = 0; row < CURSOR_HEIGHT; row++) {
            int left = cursorRowLeft(row);
            int right = left + cursorRowWidth(row);
            graphics.fill(x + left, y + row, x + right, y + row + 1, CURSOR_FILL_COLOUR);
            graphics.fill(x + left - 1, y + row, x + left, y + row + 1, CURSOR_OUTLINE_COLOUR);
            graphics.fill(x + right, y + row, x + right + 1, y + row + 1, CURSOR_OUTLINE_COLOUR);
        }
        graphics.fill(x - 1, y - 1, x + cursorRowWidth(0) + 1, y, CURSOR_OUTLINE_COLOUR);
        int tailLeft = cursorRowLeft(CURSOR_HEIGHT - 1);
        graphics.fill(x + tailLeft - 1, y + CURSOR_HEIGHT, x + tailLeft + cursorRowWidth(CURSOR_HEIGHT - 1) + 1,
                y + CURSOR_HEIGHT + 1, CURSOR_OUTLINE_COLOUR);
    }

    public static void onScreenChanging(Minecraft client) {
        STATE.cursorScreenChanging(client.mouseHandler.xpos(), client.mouseHandler.ypos());
    }

    public static void onScreenChanged(Minecraft client) {
        STATE.cursorScreenChanged(client.gui.screen(), client.mouseHandler.xpos(), client.mouseHandler.ypos());
    }

    private static boolean cursorPointing(Minecraft client) {
        return STATE.cursorPointing(client.gui.screen(), client.mouseHandler.xpos(), client.mouseHandler.ypos());
    }

    private static boolean hasFreeCursor(Minecraft client) {
        return client.gui.screen() != null && !client.mouseHandler.isMouseGrabbed();
    }

    static final int CURSOR_HEIGHT = 12;
    static final int CURSOR_HEAD_ROWS = 9;

    static int cursorRowWidth(int row) {
        if (row < 0 || row >= CURSOR_HEIGHT) {
            return 0;
        }
        return row < CURSOR_HEAD_ROWS ? row / 2 + 1 : 2;
    }

    static int cursorRowLeft(int row) {
        if (row < 0 || row >= CURSOR_HEIGHT) {
            return 0;
        }
        return row < CURSOR_HEAD_ROWS ? 0 : row - CURSOR_HEAD_ROWS + 3;
    }

    static int[] panelOrigin(
            int guiWidth, int guiHeight, int panelWidth, int panelHeight, int performanceTop, int chatColumn) {
        int x = Math.max(SCREEN_MARGIN, guiWidth - panelWidth - SCREEN_MARGIN);
        if (fitsBesideChat(guiWidth, panelWidth, chatColumn)) {
            x = Math.max(x, chatColumn + SCREEN_MARGIN);
        }
        int y = guiHeight - panelHeight - SCREEN_MARGIN - HOTBAR_HEIGHT;
        if (performanceTop != Integer.MIN_VALUE) {
            y = Math.max(SCREEN_MARGIN, Math.min(y, performanceTop - panelHeight - LINE_GAP));
        }
        return new int[] {x, y};
    }

    static boolean fitsBesideChat(int guiWidth, int panelWidth, int chatColumn) {
        return chatColumn + SCREEN_MARGIN + panelWidth + SCREEN_MARGIN <= guiWidth;
    }

    private static int performancePanelTop(Minecraft client) {
        if (!ClientGameTestRecordingSession.isEnabled()) {
            return Integer.MIN_VALUE;
        }
        int[] performance = ClientGameTestRecordingHud.consumePerformancePanelRect();
        if (performance == null) {
            return Integer.MIN_VALUE;
        }
        boolean bottomRight = performance[0] > client.getWindow().getGuiScaledWidth() / 2
                && performance[1] > client.getWindow().getGuiScaledHeight() / 2;
        return bottomRight ? performance[1] : Integer.MIN_VALUE;
    }

    static int chatColumnWidth(double chatWidthPct, double chatScale) {
        // ChatComponent.java:147,160-162 divides in float and scales before translating 4px. Keep two float steps.
        float scale = chatScale <= 0.0 ? 1.0F : (float) chatScale;
        int maxWidth = Mth.ceil(ChatComponent.getWidth(chatWidthPct) / scale);
        return Mth.ceil(scale * (maxWidth + 8) + scale * 4.0F);
    }

    private static int chatColumnWidth(Minecraft client) {
        return chatColumnWidth(client.options.chatWidth().get(), client.options.chatScale().get());
    }
}
