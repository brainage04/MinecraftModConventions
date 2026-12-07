package io.github.brainage04.minecraftmodconventions;

import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.CharBuffer;
import java.nio.charset.CharsetEncoder;
import java.nio.charset.CoderResult;
import java.nio.charset.CodingErrorAction;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.List;

/**
 * Writes {@code <film>.events.jsonl}, the text a reviewer reads instead of sampling the video: one
 * {@code tick} line per client tick with the keys and buttons down, the presses and releases since
 * the last tick, the camera angles and the caption on screen, plus {@code chat}, {@code
 * stage_start} and {@code stage_end} lines, and an {@code input_end} line for input that arrives
 * after the last tick.
 *
 * <p>The shape is TwitchPlaysMinecraft's {@code events.jsonl} and the take checker's event file
 * ({@code tools/take-checks/take_checks.py}): every line has {@code tick}, {@code time_millis}
 * (epoch milliseconds, the clock of the {@code STAGE_START} lines) and {@code event}, the first
 * line is the {@code manifest}, and {@code stage_id} and {@code text} are the checker's field
 * names.
 *
 * <p>{@code tick} is the number of world ticks so far, the number {@link
 * ClientGameTestRecordingSession} counts as {@code worldTickCount}. {@code client_tick} counts the
 * lines of the {@code tick} event, one per client tick, so a tick that does not tick the level (a
 * paused game, a screen with no world) is a line of its own with the same {@code tick}. A line that
 * is not a {@code tick} line carries the {@code client_tick} of the next one.
 *
 * <p>Lines are written to the stream in batches of whole lines, never a part of one. A batch is
 * written when the next line would not fit the buffer, at the manifest, a stage line and the
 * closing record, and by the first line made at least {@value #FLUSH_INTERVAL_MILLIS} ms after the
 * last write; a client that stalls between two lines writes nothing in the meantime, and a write
 * that is interrupted can end in a part of a line. The class holds no game state, so the format is
 * unit-tested without a client. A line allocates nothing once the buffers have grown to the longest
 * line and the most keys seen at once, except that a batch over {@value #BUFFER_BYTES} bytes, which
 * only a line over a third of that size makes, is copied to native memory by {@code
 * FileOutputStream} each time it is written.
 */
final class RecordingEventLog {
    static final String SCHEMA = "mmc-events-1";

    static final List<String> STREAMS =
            List.of(
                    "ticks",
                    "stage_start",
                    "stage_end",
                    "chat",
                    "rule_check",
                    "hold",
                    "span",
                    "caption",
                    "setting_opt_out",
                    "server_tick_timing");

    static final String EVENT_MANIFEST = "manifest";
    static final String EVENT_TICK = "tick";
    static final String EVENT_STAGE_START = "stage_start";
    static final String EVENT_STAGE_END = "stage_end";
    static final String EVENT_CHAT = "chat";
    static final String EVENT_INPUT_END = "input_end";
    static final String EVENT_RULE_CHECK = "rule_check";
    static final String EVENT_SPAN = "span";
    static final String EVENT_SPAN_START = "span_start";
    static final String EVENT_CAPTION = "caption";
    static final String EVENT_SETTING_OPT_OUT = "setting_opt_out";
    static final String EVENT_SERVER_TICK_TIMING = "server_tick_timing";
    static final String SCOPE_STAGE = "stage";
    static final String SCOPE_TAKE = "take";
    static final String EVENT_HOLD_START = "hold_start";
    static final String EVENT_HOLD_END = "hold_end";

    /**
     * The {@code server_tick} of a client tick that has no server to pair with: the field is left
     * out.
     */
    static final int NO_SERVER_TICK = -1;

    /** The {@code ticks} of a hold whose length its film does not know: the field is left out. */
    static final int NO_TICKS = -1;

    /**
     * The buffer's size. {@code FileOutputStream.writeBytes} copies up to 8192 bytes on the stack
     * and mallocs a buffer for a write of more ({@code io_util.c:58,166-167} in jdk-25.0.1-ga), so
     * a batch of this size or less allocates nothing.
     */
    static final int BUFFER_BYTES = 8192;

    static final long FLUSH_INTERVAL_MILLIS = 1000L;

    private static final int INITIAL_KEYS = 16;
    private static final int INITIAL_LINE_CHARS = 512;
    private static final int HEX_RADIX = 16;
    private static final char FIRST_PRINTABLE = ' ';

    private final OutputStream out;
    private final StringBuilder line = new StringBuilder(INITIAL_LINE_CHARS);
    private final CharsetEncoder encoder =
            StandardCharsets.UTF_8
                    .newEncoder()
                    .onMalformedInput(CodingErrorAction.REPLACE)
                    .onUnmappableCharacter(CodingErrorAction.REPLACE);
    private final float maxBytesPerChar = this.encoder.maxBytesPerChar();
    private char[] chars = new char[INITIAL_LINE_CHARS];
    private CharBuffer charBuffer = CharBuffer.wrap(this.chars);
    private byte[] store = new byte[BUFFER_BYTES];
    private ByteBuffer bytes = ByteBuffer.wrap(this.store);
    private final Names down = new Names();
    private final Names pressed = new Names();
    private final Names pressedWhileDown = new Names();
    private final Names released = new Names();
    private long worldTicks;
    private long clientTicks;
    private int serverTick = NO_SERVER_TICK;
    private long lastFlushMillis;
    private boolean closed;

    RecordingEventLog(final OutputStream out, final String takeId, final long nowMillis) {
        this.out = out;
        this.lastFlushMillis = nowMillis;
        this.line
                .append("{\"tick\":0,\"client_tick\":0,\"time_millis\":")
                .append(nowMillis)
                .append(",\"event\":\"")
                .append(EVENT_MANIFEST)
                .append("\",\"streams\":[");
        for (int index = 0; index < STREAMS.size(); index++) {
            if (index > 0) {
                this.line.append(',');
            }
            this.line.append('"').append(STREAMS.get(index)).append('"');
        }
        this.line.append("],\"take_id\":");
        string(this.line, takeId);
        this.line.append(",\"schema\":\"").append(SCHEMA).append("\",\"clock\":\"epoch-millis\"");
        this.end(nowMillis, true);
    }

    /**
     * A key or button the game received going down ({@code press}) or up. A press of a key that is
     * already down is kept as a press and marked {@code press_while_down}; a release of a key that
     * is not down is dropped, as {@link InputOverlayState#keyUp} drops it.
     */
    synchronized void key(final String id, final boolean press) {
        if (this.closed) {
            return;
        }
        if (press) {
            this.pressed.add(id);
            if (this.down.contains(id)) {
                this.pressedWhileDown.add(id);
            } else {
                this.down.add(id);
            }
        } else if (this.down.remove(id)) {
            this.released.add(id);
        }
    }

    /** The server tick the next {@link #tick} line was paired with, or {@link #NO_SERVER_TICK}. */
    synchronized void serverTick(final int serverTick) {
        this.serverTick = serverTick;
    }

    /**
     * One client tick. {@code worldTicks} is the number of world ticks so far. The presses and
     * releases since the last tick are written into this line and forgotten. {@code yaw} and {@code
     * pitch} are NaN when the client has no camera, which writes {@code null}; an empty {@code
     * caption} writes none.
     */
    synchronized void tick(
            final long worldTicks,
            final long timeMillis,
            final float yaw,
            final float pitch,
            final String caption) {
        if (this.closed) {
            return;
        }
        this.worldTicks = worldTicks;
        this.clientTicks++;
        this.begin(EVENT_TICK, this.clientTicks, timeMillis);
        if (this.serverTick != NO_SERVER_TICK) {
            this.line.append(",\"server_tick\":").append(this.serverTick);
        }
        this.line.append(",\"yaw\":");
        this.angle(yaw);
        this.line.append(",\"pitch\":");
        this.angle(pitch);
        this.input();
        if (!caption.isEmpty()) {
            this.line.append(",\"caption\":");
            string(this.line, caption);
        }
        this.end(timeMillis, false);
    }

    synchronized void serverTiming(
            final int tick,
            final float tickRate,
            final long startMillis,
            final long startNanos,
            final long durationNanos) {
        if (this.closed) {
            return;
        }
        this.begin(EVENT_SERVER_TICK_TIMING, this.clientTicks + 1, startMillis);
        this.line.append(",\"server_tick\":").append(tick);
        this.line.append(",\"tick_rate\":").append(tickRate);
        this.line.append(",\"start_nanos\":").append(startNanos);
        this.line.append(",\"duration_nanos\":").append(durationNanos);
        this.end(startMillis, false);
    }

    synchronized void chat(final long timeMillis, final String text) {
        if (this.closed) {
            return;
        }
        this.begin(EVENT_CHAT, this.clientTicks + 1, timeMillis);
        this.line.append(",\"text\":");
        string(this.line, text);
        this.end(timeMillis, false);
    }

    /**
     * A stage marker. {@code liveCaption} says that a start's stage declared a running caption,
     * which the trim reads to keep the stage's trailing counter values; it is written on a start
     * line only.
     */
    synchronized void stage(
            final boolean start,
            final long timeMillis,
            final String stageId,
            final boolean liveCaption) {
        if (this.closed) {
            return;
        }
        this.begin(start ? EVENT_STAGE_START : EVENT_STAGE_END, this.clientTicks + 1, timeMillis);
        this.line.append(",\"stage_id\":");
        string(this.line, stageId);
        if (start && liveCaption) {
            this.line.append(",\"live_caption\":true");
        }
        this.end(timeMillis, true);
    }

    /**
     * A caption pushed to the screen. {@code captionId} is the number the recorder's per-frame
     * record uses for it; {@code stageId} is the marked stage this caption opens (it came within
     * the stage's first client ticks), or null. Flushed at once, so a take that fails keeps the
     * caption it showed.
     */
    synchronized void caption(
            final long timeMillis, final int captionId, final String text, final String stageId) {
        if (this.closed) {
            return;
        }
        this.begin(EVENT_CAPTION, this.clientTicks + 1, timeMillis);
        this.line.append(",\"caption_id\":").append(captionId).append(",\"text\":");
        string(this.line, text);
        if (stageId != null) {
            this.line.append(",\"stage_id\":");
            string(this.line, stageId);
        }
        this.end(timeMillis, true);
    }

    /**
     * A caption span of a film with no stage markers, written when it starts: {@code timeMillis}
     * and {@code start_millis} are when its caption came. The matching {@link #span} line follows
     * when it ends, so a log with a {@code span_start} that no {@code span} line closes ended in
     * the middle of a caption. Flushed at once.
     */
    synchronized void spanStart(final long timeMillis, final String stageId) {
        if (this.closed) {
            return;
        }
        this.begin(EVENT_SPAN_START, this.clientTicks + 1, timeMillis);
        this.line.append(",\"stage_id\":");
        string(this.line, stageId);
        this.line.append(",\"start_millis\":").append(timeMillis);
        this.end(timeMillis, true);
    }

    /**
     * A caption span of a film with no stage markers, written once when it ends: {@code
     * startMillis} is when its caption came, {@code timeMillis} when the next one replaced it or
     * the recording stopped. Flushed at once.
     */
    synchronized void span(final long startMillis, final long timeMillis, final String stageId) {
        if (this.closed) {
            return;
        }
        this.begin(EVENT_SPAN, this.clientTicks + 1, timeMillis);
        this.line.append(",\"stage_id\":");
        string(this.line, stageId);
        this.line.append(",\"start_millis\":").append(startMillis);
        this.end(timeMillis, true);
    }

    /**
     * A stage's verdict on one rule: {@code failure} is the rule's message, or null when the rule
     * held. Flushed at once, so a take that fails on it keeps the verdict.
     */
    synchronized void ruleCheck(
            final long timeMillis, final String rule, final String stageId, final String failure) {
        if (this.closed) {
            return;
        }
        this.begin(EVENT_RULE_CHECK, this.clientTicks + 1, timeMillis);
        this.line.append(",\"rule\":");
        string(this.line, rule);
        this.line.append(",\"stage_id\":");
        string(this.line, stageId);
        this.line.append(",\"ok\":").append(failure == null);
        if (failure != null) {
            this.line.append(",\"text\":");
            string(this.line, failure);
        }
        this.end(timeMillis, true);
    }

    /**
     * A film lets {@code setting} differ from the film profile, for the stage {@code stageId}, or
     * for the whole take when {@code stageId} is null, which leaves {@code stage_id} out and writes
     * {@code "scope":"take"}. Flushed at once.
     */
    synchronized void settingOptOut(
            final long timeMillis,
            final String stageId,
            final String setting,
            final String reason) {
        if (this.closed) {
            return;
        }
        this.begin(EVENT_SETTING_OPT_OUT, this.clientTicks + 1, timeMillis);
        this.line
                .append(",\"scope\":\"")
                .append(stageId == null ? SCOPE_TAKE : SCOPE_STAGE)
                .append('"');
        if (stageId != null) {
            this.line.append(",\"stage_id\":");
            string(this.line, stageId);
        }
        this.line.append(",\"setting\":");
        string(this.line, setting);
        this.line.append(",\"reason\":");
        string(this.line, reason);
        this.end(timeMillis, true);
    }

    /**
     * The start or end of a hold the film declared: the picture may stand still. {@code ticks} is
     * the length in client ticks, or {@link #NO_TICKS} for a start whose length the film does not
     * know, which leaves the field out.
     */
    synchronized void hold(final long timeMillis, final boolean start, final int ticks) {
        if (this.closed) {
            return;
        }
        this.begin(start ? EVENT_HOLD_START : EVENT_HOLD_END, this.clientTicks + 1, timeMillis);
        if (ticks != NO_TICKS) {
            this.line.append(",\"ticks\":").append(ticks);
        }
        this.end(timeMillis, true);
    }

    /**
     * Writes the input that arrived after the last tick, if any, as an {@code input_end} line with
     * the world-tick count so far and the {@code client_tick} of the next tick line, then closes
     * the stream. It adds no tick. The stream is closed when a write fails; the close failure is
     * then kept beside the write failure.
     */
    synchronized void close(final long timeMillis) {
        if (this.closed) {
            return;
        }
        this.closed = true;
        try (OutputStream stream = this.out) {
            if (this.pressed.count > 0 || this.released.count > 0) {
                this.begin(EVENT_INPUT_END, this.clientTicks + 1, timeMillis);
                this.input();
                this.end(timeMillis, true);
            }
            this.flushBuffer(timeMillis);
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
    }

    private void begin(final String event, final long clientTick, final long timeMillis) {
        this.line.setLength(0);
        this.line
                .append("{\"tick\":")
                .append(this.worldTicks)
                .append(",\"client_tick\":")
                .append(clientTick)
                .append(",\"time_millis\":")
                .append(timeMillis)
                .append(",\"event\":\"")
                .append(event)
                .append('"');
    }

    private void input() {
        this.line.append(",\"down\":");
        this.down.appendTo(this.line);
        if (this.pressed.count > 0) {
            this.line.append(",\"press\":");
            this.pressed.appendTo(this.line);
        }
        if (this.pressedWhileDown.count > 0) {
            this.line.append(",\"press_while_down\":");
            this.pressedWhileDown.appendTo(this.line);
        }
        if (this.released.count > 0) {
            this.line.append(",\"release\":");
            this.released.appendTo(this.line);
        }
        this.pressed.clear();
        this.pressedWhileDown.clear();
        this.released.clear();
    }

    private void end(final long timeMillis, final boolean flushNow) {
        this.line.append('}').append('\n');
        final int length = this.line.length();
        if (this.chars.length < length) {
            this.chars = new char[Math.max(length, this.chars.length * 2)];
            this.charBuffer = CharBuffer.wrap(this.chars);
        }
        this.line.getChars(0, length, this.chars, 0);
        final int worstCase = (int) Math.ceil(length * this.maxBytesPerChar);
        if (this.bytes.remaining() < worstCase) {
            this.flushBuffer(timeMillis);
        }
        if (this.bytes.remaining() < worstCase) {
            this.store = new byte[worstCase];
            this.bytes = ByteBuffer.wrap(this.store);
        }
        this.charBuffer.clear().limit(length);
        this.encoder.reset();
        final CoderResult result = this.encoder.encode(this.charBuffer, this.bytes, true);
        if (!result.isUnderflow()) {
            throw new IllegalStateException(
                    "A line did not fit the space reserved for it: " + result);
        }
        if (flushNow || timeMillis - this.lastFlushMillis >= FLUSH_INTERVAL_MILLIS) {
            this.flushBuffer(timeMillis);
        }
    }

    private void flushBuffer(final long timeMillis) {
        try {
            if (this.bytes.position() > 0) {
                this.out.write(this.store, 0, this.bytes.position());
            }
            this.out.flush();
        } catch (IOException exception) {
            throw new UncheckedIOException(exception);
        }
        this.bytes.clear();
        this.lastFlushMillis = timeMillis;
    }

    private void angle(final float degrees) {
        if (Float.isNaN(degrees) || Float.isInfinite(degrees)) {
            this.line.append("null");
        } else {
            this.line.append(degrees);
        }
    }

    private static void string(final StringBuilder line, final String value) {
        line.append('"');
        for (int index = 0; index < value.length(); index++) {
            final char character = value.charAt(index);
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

    private static final class Names {
        private String[] items = new String[INITIAL_KEYS];
        private int count;

        void add(final String name) {
            if (this.count == this.items.length) {
                this.items = Arrays.copyOf(this.items, this.count * 2);
            }
            this.items[this.count++] = name;
        }

        boolean contains(final String name) {
            return this.indexOf(name) >= 0;
        }

        boolean remove(final String name) {
            final int at = this.indexOf(name);
            if (at < 0) {
                return false;
            }
            System.arraycopy(this.items, at + 1, this.items, at, this.count - at - 1);
            this.items[--this.count] = null;
            return true;
        }

        void clear() {
            Arrays.fill(this.items, 0, this.count, null);
            this.count = 0;
        }

        private int indexOf(final String name) {
            for (int index = 0; index < this.count; index++) {
                if (this.items[index].equals(name)) {
                    return index;
                }
            }
            return -1;
        }

        void appendTo(final StringBuilder target) {
            target.append('[');
            for (int index = 0; index < this.count; index++) {
                if (index > 0) {
                    target.append(',');
                }
                string(target, this.items[index]);
            }
            target.append(']');
        }
    }
}
