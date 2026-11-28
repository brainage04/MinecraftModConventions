package io.github.brainage04.minecraftmodconventions;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.io.Writer;
import java.util.Arrays;
import java.util.List;

/**
 * Writes {@code <film>.events.jsonl}, the text a reviewer reads instead of sampling the video: one
 * {@code tick} line per client tick with the keys and buttons down, the presses and releases since
 * the last tick, the camera angles and the caption on screen, plus {@code chat}, {@code stage_start}
 * and {@code stage_end} lines.
 *
 * <p>The shape is TwitchPlaysMinecraft's {@code events.jsonl} and the take checker's event file
 * ({@code tools/take-checks/take_checks.py}): every line has {@code tick}, {@code time_millis} (epoch
 * milliseconds, the clock of the {@code STAGE_START} lines) and {@code event}, the first line is the
 * {@code manifest}, and {@code stage_id} and {@code text} are the checker's field names. A line that is
 * not a tick falls between two ticks and carries the number of the next one, as the presses in a tick
 * line are the ones that arrived since the tick before.
 *
 * <p>The class holds no game state, so the format is unit-tested without a client. A tick allocates
 * nothing once the buffers have grown to the longest line and the most keys seen.
 */
final class RecordingEventLog implements AutoCloseable {
    static final String SCHEMA = "mmc-events-1";

    /** The manifest's streams: the checker's names for what this log writes ({@code ticks} is the per-tick lines). */
    static final List<String> STREAMS = List.of("ticks", "stage_start", "stage_end", "chat");

    static final String EVENT_MANIFEST = "manifest";
    static final String EVENT_TICK = "tick";
    static final String EVENT_STAGE_START = "stage_start";
    static final String EVENT_STAGE_END = "stage_end";
    static final String EVENT_CHAT = "chat";

    private static final int INITIAL_KEYS = 16;
    private static final int INITIAL_LINE_CHARS = 512;
    private static final int HEX_RADIX = 16;
    private static final char FIRST_PRINTABLE = ' ';

    private final Writer out;
    private final StringBuilder line = new StringBuilder(INITIAL_LINE_CHARS);
    private char[] chars = new char[INITIAL_LINE_CHARS];
    private final Names down = new Names();
    private final Names pressed = new Names();
    private final Names pressedWhileDown = new Names();
    private final Names released = new Names();
    private long ticks;
    private boolean closed;

    /** Opens the log and writes its manifest at {@code nowMillis}. */
    RecordingEventLog(Writer out, String takeId, long nowMillis) {
        this.out = out;
        begin(EVENT_MANIFEST, 0L, nowMillis);
        line.append(",\"streams\":[");
        for (int index = 0; index < STREAMS.size(); index++) {
            if (index > 0) {
                line.append(',');
            }
            line.append('"').append(STREAMS.get(index)).append('"');
        }
        line.append("],\"take_id\":");
        string(line, takeId);
        line.append(",\"schema\":\"").append(SCHEMA).append("\",\"clock\":\"epoch-millis\"");
        end();
    }

    /**
     * A key or button the game received going down ({@code press}) or up. A press of a key that is
     * already down is kept as a press and marked {@code press_while_down}; a release of a key that is
     * not down is dropped, as {@link InputOverlayState#keyUp} drops it.
     */
    synchronized void key(String id, boolean press) {
        if (closed) {
            return;
        }
        if (press) {
            pressed.add(id);
            if (down.contains(id)) {
                pressedWhileDown.add(id);
            } else {
                down.add(id);
            }
        } else if (down.remove(id)) {
            released.add(id);
        }
    }

    /**
     * One client tick. The presses and releases since the last tick are written into this line and
     * forgotten. {@code yaw} and {@code pitch} are NaN when the client has no camera, which writes
     * {@code null}; an empty {@code caption} writes none.
     */
    synchronized void tick(long timeMillis, float yaw, float pitch, String caption) {
        if (closed) {
            return;
        }
        ticks++;
        begin(EVENT_TICK, ticks, timeMillis);
        line.append(",\"yaw\":");
        angle(yaw);
        line.append(",\"pitch\":");
        angle(pitch);
        line.append(",\"down\":");
        down.appendTo(line);
        if (pressed.count > 0) {
            line.append(",\"press\":");
            pressed.appendTo(line);
        }
        if (pressedWhileDown.count > 0) {
            line.append(",\"press_while_down\":");
            pressedWhileDown.appendTo(line);
        }
        if (released.count > 0) {
            line.append(",\"release\":");
            released.appendTo(line);
        }
        pressed.clear();
        pressedWhileDown.clear();
        released.clear();
        if (!caption.isEmpty()) {
            line.append(",\"caption\":");
            string(line, caption);
        }
        end();
    }

    synchronized void chat(long timeMillis, String text) {
        if (closed) {
            return;
        }
        begin(EVENT_CHAT, ticks + 1, timeMillis);
        line.append(",\"text\":");
        string(line, text);
        end();
    }

    /** A stage boundary; the log is flushed here, so a stage's lines are on disk when the stage ends. */
    synchronized void stage(boolean start, long timeMillis, String stageId) {
        if (closed) {
            return;
        }
        begin(start ? EVENT_STAGE_START : EVENT_STAGE_END, ticks + 1, timeMillis);
        line.append(",\"stage_id\":");
        string(line, stageId);
        end();
        try {
            out.flush();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    @Override
    public synchronized void close() {
        if (closed) {
            return;
        }
        closed = true;
        try {
            out.close();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private void begin(String event, long tick, long timeMillis) {
        line.setLength(0);
        line.append("{\"tick\":").append(tick)
                .append(",\"time_millis\":").append(timeMillis)
                .append(",\"event\":\"").append(event).append('"');
    }

    private void end() {
        line.append('}');
        int length = line.length();
        if (chars.length < length) {
            chars = new char[Math.max(length, chars.length * 2)];
        }
        line.getChars(0, length, chars, 0);
        try {
            out.write(chars, 0, length);
            out.write('\n');
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private void angle(float degrees) {
        if (Float.isNaN(degrees) || Float.isInfinite(degrees)) {
            line.append("null");
        } else {
            line.append(degrees);
        }
    }

    /** Appends {@code value} as a JSON string, escaped in place, so nothing is copied. */
    private static void string(StringBuilder line, String value) {
        line.append('"');
        for (int index = 0; index < value.length(); index++) {
            char character = value.charAt(index);
            switch (character) {
                case '"' -> line.append("\\\"");
                case '\\' -> line.append("\\\\");
                case '\n' -> line.append("\\n");
                case '\r' -> line.append("\\r");
                case '\t' -> line.append("\\t");
                default -> {
                    if (character < FIRST_PRINTABLE) {
                        line.append("\\u00")
                                .append(Character.forDigit(character / HEX_RADIX, HEX_RADIX))
                                .append(Character.forDigit(character % HEX_RADIX, HEX_RADIX));
                    } else {
                        line.append(character);
                    }
                }
            }
        }
        line.append('"');
    }

    /** An ordered list of key names that grows to the most seen at once and is then reused. */
    private static final class Names {
        private String[] items = new String[INITIAL_KEYS];
        private int count;

        void add(String name) {
            if (count == items.length) {
                items = Arrays.copyOf(items, count * 2);
            }
            items[count++] = name;
        }

        boolean contains(String name) {
            return indexOf(name) >= 0;
        }

        boolean remove(String name) {
            int at = indexOf(name);
            if (at < 0) {
                return false;
            }
            System.arraycopy(items, at + 1, items, at, count - at - 1);
            items[--count] = null;
            return true;
        }

        void clear() {
            Arrays.fill(items, 0, count, null);
            count = 0;
        }

        private int indexOf(String name) {
            for (int index = 0; index < count; index++) {
                if (items[index].equals(name)) {
                    return index;
                }
            }
            return -1;
        }

        void appendTo(StringBuilder target) {
            target.append('[');
            for (int index = 0; index < count; index++) {
                if (index > 0) {
                    target.append(',');
                }
                string(target, items[index]);
            }
            target.append(']');
        }
    }
}
