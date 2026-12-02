package io.github.brainage04.minecraftmodconventions;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * What the recording's keystrokes overlay knows: which keys the game received going down and not yet
 * up, and the presses of the last second for the clicks-per-second row.
 *
 * <p>A key is down from its press to its release. The cap lights while it is down and fades over
 * {@link InputOverlay#TRANSITION_NANOS} after the release, so two clicks a few ticks apart read as
 * two clicks. A press or release that happens between two frames is kept until a frame has drawn it
 * ({@link #frame}), so a test's instant {@code pressKey} is seen.
 *
 * <p>The class holds no game state and reads no clock: the caller passes the time, so the timing rules
 * are unit-tested without a client.
 */
public final class InputOverlayState {
    /** How long a click counts towards the clicks per second: BrainageHUD's {@code ClickRateTracker.WINDOW_MILLIS}. */
    public static final long CLICK_WINDOW_MILLIS = 1000L;
    /**
     * The most undrawn presses and releases kept for one key, so a recording that is not drawing the
     * overlay does not grow a queue it never empties. A test never has this many in flight.
     */
    static final int MAX_UNDRAWN_EVENTS = 64;

    private final Set<String> down = new HashSet<>();
    private final Map<String, Deque<Long>> clicks = new HashMap<>();
    /** Presses and releases of each key that no frame has drawn yet, oldest first; true is a press. */
    private final Map<String, Deque<Boolean>> undrawn = new HashMap<>();

    /**
     * Records a key going down, and counts it as a click. A repeat of a key that is already down
     * changes nothing.
     */
    public void keyDown(String id, long nowMillis) {
        if (down.add(id)) {
            Deque<Long> times = clicks.computeIfAbsent(id, key -> new ArrayDeque<>());
            times.addLast(nowMillis);
            expireClicks(times, nowMillis);
            drawLater(id, true);
        }
    }

    /** Records a key coming up. */
    public void keyUp(String id) {
        if (down.remove(id)) {
            drawLater(id, false);
        }
    }

    /** Whether the game received this key going down and has not received its release. */
    public boolean isDown(String id) {
        return down.contains(id);
    }

    /**
     * What one frame draws for a key. {@code lit} is whether the cap is lit; {@code instant} is that
     * the press lighting it was already over, so the cap flashes to full; {@code queued} is that more
     * undrawn presses or releases of the key are waiting for later frames, so the cap's own mapping
     * must not decide this frame. One object is reused for every frame of a cap.
     */
    public static final class Frame {
        private boolean lit;
        private boolean instant;
        private boolean queued;

        public boolean lit() {
            return lit;
        }

        public boolean instant() {
            return instant;
        }

        public boolean queued() {
            return queued;
        }

        void set(boolean newLit, boolean newInstant, boolean newQueued) {
            lit = newLit;
            instant = newInstant;
            queued = newQueued;
        }

        void copyFrom(Frame other) {
            set(other.lit, other.instant, other.queued);
        }
    }

    /**
     * Takes one undrawn press or release off the key's queue into {@code into}: the state the next
     * frame draws for the key. A test presses and releases a key in one phase, before any frame
     * renders, so sampling {@link #isDown} alone would never draw it. Each press is drawn lit and each
     * release dark, in the order they arrived, and with none waiting the frame follows the key's real
     * state.
     *
     * <p>{@code dark} is whether the cap has faded to fully dark. A press waits for it, so a release
     * is always drawn down to dark before the next press lights the cap, however many presses were
     * queued in one phase. The waiting frame is unlit with {@code queued} set. This changes only what
     * is drawn, not the input the game received.
     */
    public void frame(String id, boolean dark, Frame into) {
        Deque<Boolean> events = undrawn.get(id);
        if (events == null || events.isEmpty()) {
            into.set(down.contains(id), false, false);
            return;
        }
        if (events.peekFirst() && !dark) {
            into.set(false, false, true);
            return;
        }
        boolean pressed = events.pollFirst();
        into.set(pressed, pressed && !down.contains(id), !events.isEmpty());
    }

    private void drawLater(String id, boolean pressed) {
        Deque<Boolean> events = undrawn.computeIfAbsent(id, key -> new ArrayDeque<>());
        if (events.size() >= MAX_UNDRAWN_EVENTS) {
            events.pollFirst();
        }
        events.addLast(pressed);
    }

    /**
     * How many times a key went down in the last {@link #CLICK_WINDOW_MILLIS}, counted as BrainageHUD's
     * {@code ClickRateTracker} does: a click stays for the whole window and is dropped once
     * {@code now - click >= window}, and the count is the number of clicks left (a whole number, 0
     * with none).
     */
    public int clicksPerSecond(String id, long nowMillis) {
        Deque<Long> times = clicks.get(id);
        if (times == null) {
            return 0;
        }
        expireClicks(times, nowMillis);
        return times.size();
    }

    private static void expireClicks(Deque<Long> times, long nowMillis) {
        while (!times.isEmpty() && nowMillis - times.peekFirst() >= CLICK_WINDOW_MILLIS) {
            times.pollFirst();
        }
    }

    private Object cursorScreen;
    private double cursorStartX;
    private double cursorStartY;
    private boolean cursorMoved;
    private double beforeSetX;
    private double beforeSetY;
    private boolean beforeSetKnown;

    /**
     * The game set a screen, or none (null), with the mouse at {@code (x, y)}, called from {@code Gui.setScreen}
     * after it resyncs the mouse position ({@code Gui.java:262-275}) so a cursor moved before the screen's first
     * frame still counts as moved, and a screen that closes and opens again while the overlay draws nothing
     * still starts unmoved. Setting the screen that is already open counts too: a click on a chat command
     * does it ({@code ClientPacketListener.java:2690}), and the resync puts the mouse where the operating
     * system's pointer is, which is not where a test put the cursor, so the cursor is unmoved again until the
     * mouse moves after it. A resync that leaves the mouse where {@link #cursorScreenChanging} saw it, as a
     * player's pointer does, changes nothing.
     */
    public void cursorScreenChanged(Object screen, double x, double y) {
        boolean mouseStayed = beforeSetKnown && x == beforeSetX && y == beforeSetY;
        beforeSetKnown = false;
        if (screen == null) {
            cursorScreen = null;
        } else if (screen != cursorScreen || !mouseStayed) {
            openCursorScreen(screen, x, y);
        }
    }

    /**
     * The game is about to set a screen, with the mouse at {@code (x, y)}, called from the head of
     * {@code Gui.setScreen}, so {@link #cursorScreenChanged} can tell a resync that moved the mouse from one that
     * left it where it was.
     */
    public void cursorScreenChanging(double x, double y) {
        beforeSetX = x;
        beforeSetY = y;
        beforeSetKnown = true;
    }

    private void openCursorScreen(Object screen, double x, double y) {
        cursorScreen = screen;
        cursorStartX = x;
        cursorStartY = y;
        cursorMoved = false;
    }

    /**
     * Whether the overlay draws its cursor, given the open {@code screen} (null for none) and the game's
     * mouse position. A screen that opens from the world finds the cursor where the game and the window put
     * it, which is the crosshair when the game frees the mouse ({@code MouseHandler.java:414-419}), so a
     * screen where nothing points, such as the chat while a command is typed, shows none. The cursor shows
     * from the first frame it is somewhere other than where the screen found it, and stays until the screen
     * closes, another opens or the game sets the screen again ({@link #cursorScreenChanged}). Call it every
     * frame the overlay draws. A screen the game's change did not report counts as opened at this frame.
     */
    public boolean cursorPointing(Object screen, double x, double y) {
        if (screen == null) {
            cursorScreen = null;
            return false;
        }
        if (screen != cursorScreen) {
            openCursorScreen(screen, x, y);
        }
        if (x != cursorStartX || y != cursorStartY) {
            cursorMoved = true;
        }
        return cursorMoved;
    }

    /** Forgets every key, click and undrawn press, for the start of a recording. */
    public void clear() {
        down.clear();
        clicks.clear();
        undrawn.clear();
        cursorScreen = null;
    }
}
