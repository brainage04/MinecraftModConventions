package io.github.brainage04.minecraftmodconventions;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

public final class InputOverlayState {
    public static final long CLICK_WINDOW_MILLIS = 1000L;
    static final int MAX_UNDRAWN_EVENTS = 64;

    private final Set<String> down = new HashSet<>();
    private final Map<String, Long> lastPresses = new HashMap<>();
    private final Map<String, Deque<Long>> clicks = new HashMap<>();
    private final Map<String, Deque<Boolean>> undrawn = new HashMap<>();

    public void keyDown(String id, long nowMillis) {
        if (down.add(id)) {
            Deque<Long> times = clicks.computeIfAbsent(id, key -> new ArrayDeque<>());
            times.addLast(nowMillis);
            lastPresses.put(id, nowMillis);
            expireClicks(times, nowMillis);
            drawLater(id, true);
        }
    }

    public void keyUp(String id) {
        if (down.remove(id)) {
            drawLater(id, false);
        }
    }

    public boolean isDown(String id) {
        return down.contains(id);
    }

    private final Set<String> typed = new HashSet<>();
    private long typedAt = Long.MIN_VALUE;

    void typed(List<String> keys, long nowMillis) {
        boolean entered = typedAt == nowMillis;
        typed.clear();
        typedAt = nowMillis;
        if (!entered) {
            typed.addAll(keys);
        }
    }

    boolean typedWithin(String id, long nowMillis, long millis) {
        return typed.contains(id) && nowMillis - typedAt < millis;
    }

    void scrolled(String id, long nowMillis) {
        lastPresses.put(id, nowMillis);
    }

    /** A key other than a move or a hit shows while it is down, and long enough to read after a short press. */
    boolean shows(String id, long now) {
        return isDown(id) || pressedWithin(id, now, InputOverlay.READABLE_MILLIS);
    }

    boolean pressedWithin(String id, long nowMillis, long millis) {
        Long pressed = lastPresses.get(id);
        return pressed != null && nowMillis - pressed < millis;
    }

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

    public void cursorScreenChanged(Object screen, double x, double y) {
        boolean mouseStayed = beforeSetKnown && x == beforeSetX && y == beforeSetY;
        beforeSetKnown = false;
        if (screen == null) {
            cursorScreen = null;
        } else if (screen != cursorScreen || !mouseStayed) {
            openCursorScreen(screen, x, y);
        }
    }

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

    /** Shows the cursor on the open screen before it moves, so that a film also has it at rest. False when it already shows. */
    public boolean showCursor() {
        boolean hidden = !cursorMoved;
        cursorMoved = true;
        return hidden;
    }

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

    public void clear() {
        lastPresses.clear();
        typed.clear();
        typedAt = Long.MIN_VALUE;
        down.clear();
        clicks.clear();
        undrawn.clear();
        cursorScreen = null;
    }
}
