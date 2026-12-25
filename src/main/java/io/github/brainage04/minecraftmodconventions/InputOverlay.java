package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import net.minecraft.SharedConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.gui.screens.ChatScreen;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.util.ARGB;
import net.minecraft.util.Mth;
import net.minecraft.util.Util;

import java.util.Arrays;
import java.util.List;
import java.util.stream.Stream;

public final class InputOverlay {
    public static final String ENABLED_PROPERTY = "minecraftmodconventions.clientGameTestRecorder.inputOverlay";

    static final int SCREEN_MARGIN = ShowcaseStandard.SCREEN_MARGIN;

    /** Opaque, so that every key shows its edge over any background. */
    static final int BODY_COLOUR = 0xFF141414;

    static final int KEY_COLOUR = 0xFF444444;

    static final int HELD_KEY_COLOUR = 0xFFFFFFFF;

    static final int TEXT_COLOUR = 0xFFFFFFFF;

    static final int HELD_TEXT_COLOUR = 0xFF000000;

    /** The grey from which black text is easier to read than white. Both have 4.5 to 1 or more against their side of it. */
    private static final int BLACK_TEXT_FROM = 118;

    static final long TRANSITION_NANOS = 100_000_000L;
    /** How long a key other than a move or a hit stays lit, so that a viewer can find it. */
    static final long READABLE_MILLIS = 700L;
    /** How long a key lights for a letter typed into a text field. */
    static final long TYPED_MILLIS = 100L;

    static final InputOverlayState STATE = new InputOverlayState();
    private static volatile boolean enabled = true;
    private static volatile boolean onLeft;

    /** The keys of the player's moves and hits, which light only while they are down so that their timing shows. */
    private static final List<String> TIMED_MAPPINGS =
            List.of("forward", "left", "back", "right", "jump", "attack", "use", "sneak", "sprint");

    private static final float[] KEY_PROGRESS = new float[FilmKeyboard.KEYS.size()];

    private static final float[] MOUSE_PROGRESS = new float[FilmKeyboard.MOUSE.size()];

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

    /** Moves the keyboard to the bottom left corner until the film ends, for a mod with its own HUD at the right. */
    public static void setOnLeft(boolean value) {
        onLeft = value;
    }

    public static void setEnabled(boolean value) {
        enabled = value;
    }

    public static void clear() {
        STATE.clear();
        Arrays.fill(KEY_PROGRESS, 0.0F);
        Arrays.fill(MOUSE_PROGRESS, 0.0F);
        lastNanos = 0L;
        onLeft = false;
        KeyboardPlace.reset();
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
        if (action == InputConstants.RELEASE) {
            STATE.keyUp(key.getName());
        } else {
            STATE.keyDown(key.getName(), now);
        }
        if (action == InputConstants.PRESS && enabled && !ClientGameTestRecordingHud.scenic() && !FilmKeyboard.has(key.getName())) {
            HiddenChanges.unseenKey(key.getName());
        }
        Minecraft client = Minecraft.getInstance();
        if (client != null) {
            noteForClosingTurn(key.getName(), action, client.options.keyShift.saveString());
        }
        if (client != null && action != InputConstants.REPEAT && causesChanges(client, key)) {
            HiddenChanges.visibleInput();
        }
    }

    /** Standing up after a sneaking scene does nothing that the turn was for. */
    static void noteForClosingTurn(String key, int action, String sneakKey) {
        if (action == InputConstants.PRESS || action == InputConstants.RELEASE && !key.equals(sneakKey)) {
            ClosingTurn.input();
        }
    }

    private static Screen screenBefore;
    private static double cursorBeforeX;
    private static double cursorBeforeY;
    private static boolean causesChanges(Minecraft client, InputConstants.Key key) {
        return causesChanges(key, client.gui.screen() != null, client.gui.screen() instanceof ChatScreen,
                enabled && !ClientGameTestRecordingHud.scenic(),
                gameMappings(client.options).anyMatch(mapping -> mapping.saveString().equals(key.getName())));
    }

    /** A key of the game itself changes no setting outside a screen, so R20 does not take one as a cause. */
    static boolean causesChanges(
            InputConstants.Key key, boolean onScreen, boolean onChat, boolean keyboardShown, boolean gameKey) {
        // A click shows by the cursor and a sent line in the chat, also without the keyboard.
        if (onScreen && key.getType() == InputConstants.Type.MOUSE || onChat && key.getValue() == InputConstants.KEY_RETURN) {
            return true;
        }
        return keyboardShown && FilmKeyboard.has(key.getName()) && (onScreen || !gameKey);
    }

    private static Stream<KeyMapping> gameMappings(Options options) {
        return Stream.concat(Arrays.stream(options.keyHotbarSlots), Stream.of(
                options.keyUp, options.keyLeft, options.keyDown, options.keyRight, options.keyJump, options.keyShift,
                options.keySprint, options.keyAttack, options.keyUse, options.keyPickItem, options.keyInventory,
                options.keySwapOffhand, options.keyDrop, options.keyChat, options.keyCommand, options.keyPlayerList,
                options.keyAdvancements, options.keyTogglePerspective));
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

    /** Each character lights its keys. */
    public static void onTyped(int character) {
        RecordingEvents.typed(character);
        TextEntry.typed();
        ClosingTurn.input();
        HiddenChanges.visibleInput();
        STATE.typed(FilmKeyboard.keysFor(character), clickTime());
    }

    public static void onScroll(double amount) {
        if (amount != 0.0) {
            ClosingTurn.input();
            STATE.scrolled(amount > 0.0 ? FilmKeyboard.WHEEL_UP : FilmKeyboard.WHEEL_DOWN, clickTime());
            Minecraft client = Minecraft.getInstance();
            if (client != null && client.gui.screen() != null) {
                HiddenChanges.visibleInput();
            }
        }
    }

    public static void onMouseButton(int button, int action) {
        RuntimeChecks.mouseButton(button, action);
        if (action == InputConstants.PRESS
                && (button == InputConstants.MOUSE_BUTTON_LEFT || button == InputConstants.MOUSE_BUTTON_RIGHT)) {
            FilmMeasurements.press(button == InputConstants.MOUSE_BUTTON_LEFT);
            Minecraft client = Minecraft.getInstance();
            KeyboardPlace.checkSeen(client, client.mouseHandler.getScaledXPos(client.getWindow()),
                    client.mouseHandler.getScaledYPos(client.getWindow()));
        }
        onKey(InputConstants.Type.MOUSE.getOrCreate(button), action);
    }

    /** Draws the key caps while they are on, and the cursor in every recording. */
    public static void render(GuiGraphicsExtractor graphics, Minecraft client) {
        if (!ClientGameTestRecordingSession.isEnabled()) {
            return;
        }
        graphics.nextStratum();
        ClientGameTestRecordingHud.renderPanels(graphics);
        boolean scenic = ClientGameTestRecordingHud.scenic();
        if (enabled && !scenic) {
            renderKeys(graphics, client);
        }
        FilmTooltip.render(graphics);
        if (scenic) {
            return;
        }
        boolean pointing = cursorPointing(client);
        if (pointing && hasFreeCursor(client)) {
            graphics.nextStratum();
            RecordingCursor.render(graphics, client);
        }
    }

    private static void renderKeys(GuiGraphicsExtractor graphics, Minecraft client) {
        long now = shownTime();
        long nowNanos = GameCapture.nanos();
        renderKeyboard(graphics, client, now, nowNanos);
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
            GuiGraphicsExtractor graphics, Minecraft client, long now, long nowNanos) {
        long elapsed = lastNanos == 0L ? 0L : nowNanos - lastNanos;
        lastNanos = nowNanos;
        int guiScale = client.getWindow().getGuiScale();
        int[][] video = videoRects(KeyboardPlace.now(corner(client)));
        int[] keyboard = guiRect(video[0], guiScale);
        int[] mouse = guiRect(video[1], guiScale);
        graphics.pose().pushMatrix();
        graphics.pose().scale(1.0F / guiScale, 1.0F / guiScale);
        OverlayStillness.Frame shown = new OverlayStillness.Frame("keyboard", List.of(video[0][0], video[0][1]),
                keyboard[0], mouse[1], keyboard[2], keyboard[1] + keyboard[3] - mouse[1]);
        renderPanel(graphics, client, shown, FilmKeyboard.KEYS, KEY_PROGRESS, video[0], now, elapsed);
        renderPanel(graphics, client, shown, FilmKeyboard.MOUSE, MOUSE_PROGRESS, video[1], now, elapsed);
        graphics.pose().popMatrix();
        OverlayStillness.drawn(shown);
    }

    private static void renderPanel(GuiGraphicsExtractor graphics, Minecraft client, OverlayStillness.Frame shown,
            List<FilmKeyboard.Key> keys, float[] progress, int[] rect, long now, long elapsed) {
        int left = rect[0];
        int top = rect[1];
        graphics.fill(left, top, left + rect[2], top + rect[3], BODY_COLOUR);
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
                shown.label(label, left + key.x() + KeyArt.inset(label, key.width(), client.font::width), top + key.y());
                KeyMapping timed = timedMapping(client, key.name());
                boolean down = STATE.typedWithin(key.name(), now, TYPED_MILLIS)
                        || (timed == null ? STATE.shows(key.name(), now) : timed.isDown());
                STATE.frame(key.name(), progress[index] == 0.0F, FRAME);
                lit = progressAfter(progress[index], FRAME, down, elapsed);
                progress[index] = lit;
            }
            int x = left + key.x();
            int y = top + key.y();
            graphics.fill(x, y, x + key.width(), y + key.height(), keyColour(lit));
            KeyArt.draw(graphics, client.font, label, x, y, key.width(), key.height(), textColour(lit), textColour(lit) == TEXT_COLOUR);
        }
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

    static int keyColour(float progress) {
        return ARGB.srgbLerp(progress, KEY_COLOUR, HELD_KEY_COLOUR);
    }

    static int textColour(float progress) {
        return ARGB.red(keyColour(progress)) < BLACK_TEXT_FROM ? TEXT_COLOUR : HELD_TEXT_COLOUR;
    }

    public static void onScreenChanging(Minecraft client) {
        screenBefore = client.gui.screen();
        cursorBeforeX = client.mouseHandler.xpos();
        cursorBeforeY = client.mouseHandler.ypos();
        STATE.cursorScreenChanging(cursorBeforeX, cursorBeforeY);
    }

    public static void onScreenChanged(Minecraft client) {
        boolean filmed = ClientGameTestRecordingSession.isEnabled() && hasFreeCursor(client);
        Screen screen = client.gui.screen();
        boolean chat = screen instanceof ChatScreen;
        if (filmed && screenBefore == null) {
            Window window = client.getWindow();
            putCursor(client, window.getScreenWidth() / 2.0D, window.getScreenHeight() / 2.0D);
        } else if (filmed && !(chat && screen == screenBefore)) {
            putCursor(client, cursorBeforeX, cursorBeforeY);
        }
        screenBefore = null;
        STATE.cursorScreenChanged(screen, client.mouseHandler.xpos(), client.mouseHandler.ypos());
        // The chat is for typing, and gets its cursor when a glide starts.
        if (filmed && !chat) {
            STATE.showCursor();
        }
    }

    static boolean showCursor() {
        return ClientGameTestRecordingSession.isEnabled() && STATE.showCursor();
    }

    /**
     * A screen that opens takes the cursor from the system's pointer (MouseHandler.resyncMousePosition in 26.3), and the
     * game centres it before only if it had grabbed the mouse (MouseHandler.java:414-421). A film moves no such pointer.
     */
    private static void putCursor(Minecraft client, double x, double y) {
        client.mouseHandler.onMove(client.getWindow().handle(), x, y, 0.0D, 0.0D);
    }

    private static boolean cursorPointing(Minecraft client) {
        return STATE.cursorPointing(client.gui.screen(), client.mouseHandler.xpos(), client.mouseHandler.ypos());
    }

    private static boolean hasFreeCursor(Minecraft client) {
        return client.gui.screen() != null && !client.mouseHandler.isMouseGrabbed();
    }

    static KeyboardPlace.Place corner(Minecraft client) {
        return corner(client.getWindow().getGuiScaledWidth(), client.getWindow().getGuiScaledHeight(),
                client.getWindow().getGuiScale(), onLeft);
    }

    static KeyboardPlace.Place corner(int guiWidth, int guiHeight, int guiScale, boolean onLeft) {
        return new KeyboardPlace.Place(KeyboardPlace.Spot.CORNER,
                onLeft ? SCREEN_MARGIN * guiScale : (guiWidth - SCREEN_MARGIN) * guiScale - FilmKeyboard.WIDTH,
                (guiHeight - SCREEN_MARGIN) * guiScale - FilmKeyboard.HEIGHT);
    }

    /** Where the keyboard and the mouse above it are drawn, in video pixels. They have the same size at every GUI scale. */
    static int[][] videoRects(KeyboardPlace.Place place) {
        int left = place.left();
        int top = place.top();
        return new int[][] {
            {left, top, FilmKeyboard.WIDTH, FilmKeyboard.HEIGHT},
            {left + FilmKeyboard.WIDTH - FilmKeyboard.MOUSE_WIDTH, top - FilmKeyboard.PANEL_GAP - FilmKeyboard.MOUSE_HEIGHT,
                FilmKeyboard.MOUSE_WIDTH, FilmKeyboard.MOUSE_HEIGHT},
        };
    }

    /** The GUI pixels that a rectangle in video pixels touches. */
    static int[] guiRect(int[] video, int guiScale) {
        int left = Math.floorDiv(video[0], guiScale);
        int top = Math.floorDiv(video[1], guiScale);
        return new int[] {left, top, Math.ceilDiv(video[0] + video[2], guiScale) - left,
            Math.ceilDiv(video[1] + video[3], guiScale) - top};
    }

    static boolean isShownOnRight() {
        return isShown() && !onLeft;
    }

    static boolean isShown() {
        return isEnabled() && !ClientGameTestRecordingHud.scenic();
    }

    /** The rectangles in which the keyboard and the mouse above it stand, or nulls while they are not in the picture. */
    static int[][] rects(Minecraft client) {
        if (!isShown()) {
            return new int[2][];
        }
        int[][] video = videoRects(KeyboardPlace.standing(corner(client)));
        int guiScale = client.getWindow().getGuiScale();
        return new int[][] {guiRect(video[0], guiScale), guiRect(video[1], guiScale)};
    }

    /** The top edge of the keys in their corner, or the GUI's bottom edge while they are not in the picture. */
    static int top(Minecraft client) {
        return isShown() ? guiRect(videoRects(corner(client))[1], client.getWindow().getGuiScale())[1]
                : client.getWindow().getGuiScaledHeight();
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
