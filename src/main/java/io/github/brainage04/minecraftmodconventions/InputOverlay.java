package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.SharedConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;

import java.util.Arrays;
import java.util.List;

public final class InputOverlay {
    public static final String ENABLED_PROPERTY = "minecraftmodconventions.clientGameTestRecorder.inputOverlay";

    static final int SCREEN_MARGIN = ShowcaseStandard.SCREEN_MARGIN;

    static final int BACKDROP_OPACITY = 115;

    static final int HELD_OPACITY = 230;

    private static final int BODY_COLOUR = ARGB.color(89, 0, 0, 0);

    static final int TEXT_COLOUR = 0xFFFFFFFF;

    static final int HELD_TEXT_COLOUR = 0xFF000000;

    static final float HELD_SHADOW_OFF_PROGRESS = 0.5F;

    static final long TRANSITION_NANOS = 100_000_000L;
    /** How long a key other than a move or a hit stays lit, so that a viewer can find it. */
    static final long READABLE_MILLIS = 700L;
    /** How long a key lights for a letter typed into a text field. */
    static final long TYPED_MILLIS = 100L;

    static final InputOverlayState STATE = new InputOverlayState();
    private static volatile boolean enabled = true;

    /** The keys of the player's moves and hits, which light only while they are down so that their timing shows. */
    private static final List<String> TIMED_MAPPINGS =
            List.of("forward", "left", "back", "right", "jump", "attack", "use", "sneak", "sprint");

    private static final float[] KEY_PROGRESS = new float[FilmKeyboard.KEYS.size()];

    private static final float[] MOUSE_PROGRESS = new float[FilmKeyboard.MOUSE_WITH_SIDES.size()];

    /** Whether the film has used a side button or the wheel, which then stay in the picture. */
    private static boolean sidesUsed;

    private static final InputOverlayState.Frame FRAME = new InputOverlayState.Frame();

    private static long lastNanos;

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
        Arrays.fill(KEY_PROGRESS, 0.0F);
        Arrays.fill(MOUSE_PROGRESS, 0.0F);
        sidesUsed = false;
        lastNanos = 0L;
    }

    static int currentClicks(Minecraft client, boolean attack) {
        return clicksPerSecond(attack ? client.options.keyAttack : client.options.keyUse, shownTime());
    }

    /**
     * A film's click times are whole ticks, and the frames at the start of a tick are drawn before that tick's click
     * arrives. A click from exactly one second earlier counts until then, or a steady rate would flicker one lower.
     */
    private static long shownTime() {
        return RuntimeChecks.isFilmActive() ? clickTime() - 1L : clickTime();
    }

    private static long clickTime() {
        return RuntimeChecks.isFilmActive()
                ? (long) RuntimeChecks.clientTicks() * SharedConstants.MILLIS_PER_TICK : Util.getMillis();
    }

    public static void onKey(InputConstants.Key key, int action) {
        if (key == null) {
            return;
        }
        RecordingEvents.key(key.getName(), action);
        RuntimeChecks.key(key.getName(), action);
        long now = clickTime();
        sidesUsed |= FilmKeyboard.isSide(key.getName());
        if (action == InputConstants.RELEASE) {
            STATE.keyUp(key.getName());
        } else {
            STATE.keyDown(key.getName(), now);
        }
        Minecraft client = Minecraft.getInstance();
        if (client != null && action != InputConstants.REPEAT && causesChanges(client, key)) {
            HiddenChanges.visibleInput();
        }
    }

    /** A move or a hit changes no setting, so R20 does not take one as a cause. A click on a screen or a sent chat line may. */
    private static boolean causesChanges(Minecraft client, InputConstants.Key key) {
        if (client.gui.screen() != null && (key.getType() == InputConstants.Type.MOUSE
                || client.gui.screen() instanceof ChatScreen && key.getValue() == InputConstants.KEY_RETURN)) {
            return true;
        }
        return enabled && !ClientGameTestRecordingHud.scenic() && FilmKeyboard.has(key.getName())
                && timedMapping(client, key.getName()) == null;
    }

    private static KeyMapping timedMapping(Minecraft client, String keyName) {
        for (String id : TIMED_MAPPINGS) {
            KeyMapping mapping = mapping(client, id);
            if (mapping.saveString().equals(keyName)) {
                return mapping;
            }
        }
        return null;
    }

    /** Text that a script types letter by letter lights its keys. Text entered at once lights none. */
    public static void onTyped(int character) {
        STATE.typed(FilmKeyboard.keysFor(character), clickTime());
    }

    public static void onScroll(double amount) {
        if (amount != 0.0) {
            sidesUsed = true;
            STATE.scrolled(amount > 0.0 ? FilmKeyboard.WHEEL_UP : FilmKeyboard.WHEEL_DOWN, clickTime());
            if (Minecraft.getInstance().gui.screen() != null) {
                HiddenChanges.visibleInput();
            }
        }
    }

    public static void onMouseButton(int button, int action) {
        RuntimeChecks.mouseButton(button, action);
        if (action == InputConstants.PRESS
                && (button == InputConstants.MOUSE_BUTTON_LEFT || button == InputConstants.MOUSE_BUTTON_RIGHT)) {
            FilmMeasurements.press(button == InputConstants.MOUSE_BUTTON_LEFT);
        }
        onKey(InputConstants.Type.MOUSE.getOrCreate(button), action);
    }

    /** Draws the key caps while they are on, and the cursor in every recording. */
    public static void render(GuiGraphicsExtractor graphics, Minecraft client) {
        if (!ClientGameTestRecordingSession.isEnabled()) {
            return;
        }
        graphics.nextStratum();
        if (ClientGameTestRecordingHud.scenic()) {
            ClientGameTestRecordingHud.renderPanels(graphics);
            return;
        }
        if (enabled) {
            renderKeys(graphics, client);
        }
        boolean pointing = cursorPointing(client);
        if (pointing && hasFreeCursor(client)) {
            RecordingCursor.render(graphics, client);
        }
    }

    private static void renderKeys(GuiGraphicsExtractor graphics, Minecraft client) {
        long now = shownTime();
        long nowNanos = GameCapture.nanos();
        renderKeyboard(graphics, client, origin(client), now, nowNanos);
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
            default -> throw new IllegalArgumentException("No key mapping " + id);
        };
    }

    private static void renderKeyboard(
            GuiGraphicsExtractor graphics, Minecraft client, int[] origin, long now, long nowNanos) {
        long elapsed = lastNanos == 0L ? 0L : nowNanos - lastNanos;
        lastNanos = nowNanos;
        int guiScale = client.getWindow().getGuiScale();
        int mouseHeight = FilmKeyboard.mouseHeight(sidesUsed);
        int bottom = (client.getWindow().getGuiScaledHeight() - FilmKeyboard.ABOVE_BOTTOM) * guiScale;
        int keyboardTop = bottom - FilmKeyboard.HEIGHT;
        int right = (origin[0] + width(guiScale)) * guiScale;
        graphics.pose().pushMatrix();
        graphics.pose().scale(1.0F / guiScale, 1.0F / guiScale);
        renderPanel(graphics, client, FilmKeyboard.KEYS, KEY_PROGRESS, right - FilmKeyboard.WIDTH, keyboardTop,
                FilmKeyboard.WIDTH, FilmKeyboard.HEIGHT, now, elapsed);
        renderPanel(graphics, client, sidesUsed ? FilmKeyboard.MOUSE_WITH_SIDES : FilmKeyboard.MOUSE, MOUSE_PROGRESS,
                right - FilmKeyboard.MOUSE_WIDTH, keyboardTop - FilmKeyboard.PANEL_GAP - mouseHeight,
                FilmKeyboard.MOUSE_WIDTH, mouseHeight, now, elapsed);
        graphics.pose().popMatrix();
        OverlayStillness.drawn(new OverlayStillness.Frame("keyboard", List.of(origin[0], origin[1], sidesUsed),
                origin[0], origin[1], width(guiScale), height(guiScale)));
    }

    private static void renderPanel(GuiGraphicsExtractor graphics, Minecraft client, List<FilmKeyboard.Key> keys,
            float[] progress, int left, int top, int width, int height, long now, long elapsed) {
        graphics.fill(left, top, left + width, top + height, BODY_COLOUR);
        // Rows fill from the end, so that a key keeps its place in the array when the mouse gets another row.
        int offset = progress.length - keys.size();
        for (int index = 0; index < keys.size(); index++) {
            FilmKeyboard.Key key = keys.get(index);
            String label = key.label();
            float lit = 0.0F;
            if (key.name().equals(FilmKeyboard.CPS)) {
                int attack = clicksPerSecond(client.options.keyAttack, now);
                int use = clicksPerSecond(client.options.keyUse, now);
                FilmMeasurements.counter(attack, use);
                label = cpsLabel(attack, use);
            } else {
                KeyMapping timed = timedMapping(client, key.name());
                boolean down = STATE.typedWithin(key.name(), now, TYPED_MILLIS)
                        || (timed == null ? STATE.pressedWithin(key.name(), now, READABLE_MILLIS) : timed.isDown());
                STATE.frame(key.name(), progress[offset + index] == 0.0F, FRAME);
                lit = progressAfter(progress[offset + index], FRAME, down, elapsed);
                progress[offset + index] = lit;
            }
            int x = left + key.x();
            int y = top + key.y();
            graphics.fill(x, y, x + key.width(), y + key.height(), backdropColour(lit));
            KeyArt.draw(graphics, client.font, label, x, y, key.width(), key.height(), textColour(lit), textShadow(lit));
        }
    }

    /** In GUI pixels. The keyboard has the same size in the film at every GUI scale. */
    static int width(int guiScale) {
        return Math.ceilDiv(FilmKeyboard.WIDTH, guiScale);
    }

    private static int height(int guiScale) {
        return Math.ceilDiv(FilmKeyboard.height(sidesUsed), guiScale);
    }

    static String cpsLabel(int attackClicks, int useClicks) {
        return attackClicks + " | " + useClicks + " CPS";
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
                ARGB.color(HELD_OPACITY, 255, 255, 255));
    }

    static int textColour(float progress) {
        return ARGB.srgbLerp(progress, TEXT_COLOUR, HELD_TEXT_COLOUR);
    }

    static boolean textShadow(float progress) {
        return progress < HELD_SHADOW_OFF_PROGRESS;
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

    private static int[] origin(Minecraft client) {
        int guiScale = client.getWindow().getGuiScale();
        return panelOrigin(client.getWindow().getGuiScaledWidth(), client.getWindow().getGuiScaledHeight(),
                width(guiScale), height(guiScale));
    }

    private static boolean isShown() {
        return isEnabled() && !ClientGameTestRecordingHud.scenic();
    }

    /** The keyboard's rectangle, or null while it is not in the picture. */
    static int[] rect(Minecraft client) {
        if (!isShown()) {
            return null;
        }
        int guiScale = client.getWindow().getGuiScale();
        int[] origin = origin(client);
        return new int[] {origin[0], origin[1], width(guiScale), height(guiScale)};
    }

    /** The top edge of the keys, or the GUI's bottom edge while they are not in the picture. */
    static int top(Minecraft client) {
        return isShown() ? origin(client)[1] : client.getWindow().getGuiScaledHeight();
    }

    static int[] panelOrigin(int guiWidth, int guiHeight, int panelWidth, int panelHeight) {
        return new int[] {
            Math.max(SCREEN_MARGIN, guiWidth - panelWidth - SCREEN_MARGIN), guiHeight - panelHeight - FilmKeyboard.ABOVE_BOTTOM
        };
    }

    static int chatColumnWidth(double chatWidthPct, double chatScale) {
        // ChatComponent.java:147,160-162 divides in float and scales before translating 4px. Keep two float steps.
        float scale = chatScale <= 0.0 ? 1.0F : (float) chatScale;
        int maxWidth = Mth.ceil(ChatComponent.getWidth(chatWidthPct) / scale);
        return Mth.ceil(scale * (maxWidth + 8) + scale * 4.0F);
    }

    static int chatColumnWidth(Minecraft client) {
        return chatColumnWidth(client.options.chatWidth().get(), client.options.chatScale().get());
    }
}
