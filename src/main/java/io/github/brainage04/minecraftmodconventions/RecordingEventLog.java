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
                    "craft",
                    "view",
                    "cursor",
                    "server",
                    "typed",
                    "keyboard",
                    "stopwatch");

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
    static final String EVENT_CRAFT = "craft";
    static final String EVENT_VIEW = "view";
    static final String EVENT_CURSOR = "cursor";
    static final String EVENT_SERVER = "server";
    static final String EVENT_OUTCOME = "outcome";
    static final String SCOPE_STAGE = "stage";
    static final String SCOPE_TAKE = "take";
    static final String EVENT_HOLD_START = "hold_start";
    static final String EVENT_HOLD_END = "hold_end";

    static final int NO_SERVER_TICK = -1;

    static final int NO_TICKS = -1;

    // <=8192 bytes stays on stack in FileOutputStream.writeBytes without malloc (io_util.c:58,166-167, jdk-25.0.1-ga).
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
    private float x = Float.NaN;
    private float y = Float.NaN;
    private float z = Float.NaN;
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

    synchronized void serverTick(final int serverTick) {
        this.serverTick = serverTick;
    }

    /** Where the camera entity is on the next tick line. */
    synchronized void position(final float x, final float y, final float z) {
        this.x = x;
        this.y = y;
        this.z = z;
    }

    synchronized void tick(
            final long worldTicks,
            final long timeMillis,
            final float yaw,
            final float pitch,
            final float moved,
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
        this.number(yaw);
        this.line.append(",\"pitch\":");
        this.number(pitch);
        this.line.append(",\"moved\":");
        this.number(moved);
        this.line.append(",\"x\":");
        this.number(this.x);
        this.line.append(",\"y\":");
        this.number(this.y);
        this.line.append(",\"z\":");
        this.number(this.z);
        this.input();
        if (!caption.isEmpty()) {
            this.line.append(",\"caption\":");
            string(this.line, caption);
        }
        this.end(timeMillis, false);
    }

    synchronized void chat(final long timeMillis, final String text) {
        this.textEvent(EVENT_CHAT, timeMillis, text);
    }

    synchronized void textEvent(final String event, final long timeMillis, final String text) {
        if (this.closed) {
            return;
        }
        this.begin(event, this.clientTicks + 1, timeMillis);
        this.line.append(",\"text\":");
        string(this.line, text);
        this.end(timeMillis, false);
    }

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

    synchronized void view(final long timeMillis, final float yaw, final float pitch, final boolean travel) {
        if (this.closed) {
            return;
        }
        this.begin(EVENT_VIEW, this.clientTicks + 1, timeMillis);
        this.line.append(",\"travel\":").append(travel);
        this.line.append(",\"yaw\":");
        this.number(yaw);
        this.line.append(",\"pitch\":");
        this.number(pitch);
        this.end(timeMillis, false);
    }

    synchronized void cursor(final long timeMillis, final float x, final float y) {
        if (this.closed) {
            return;
        }
        this.begin(EVENT_CURSOR, this.clientTicks + 1, timeMillis);
        this.line.append(",\"x\":");
        this.number(x);
        this.line.append(",\"y\":");
        this.number(y);
        this.end(timeMillis, false);
    }

    synchronized void stopwatch(final long timeMillis, final int left, final int top) {
        if (this.closed) {
            return;
        }
        this.begin("stopwatch", this.clientTicks + 1, timeMillis);
        this.line.append(",\"left\":").append(left).append(",\"top\":").append(top);
        this.end(timeMillis, false);
    }

    synchronized void server(final long timeMillis, final float tps, final float tickRate) {
        if (this.closed) {
            return;
        }
        this.begin(EVENT_SERVER, this.clientTicks + 1, timeMillis);
        this.line.append(",\"tps\":");
        this.number(tps);
        this.line.append(",\"tick_rate\":");
        this.number(tickRate);
        this.end(timeMillis, false);
    }

    synchronized void craft(final long timeMillis, final List<Integer> cells, final boolean drag) {
        if (this.closed) {
            return;
        }
        this.begin(EVENT_CRAFT, this.clientTicks + 1, timeMillis);
        this.line.append(",\"cells\":").append(cells).append(",\"drag\":").append(drag);
        this.end(timeMillis, true);
    }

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

    private void number(final float value) {
        if (Float.isNaN(value) || Float.isInfinite(value)) {
            this.line.append("null");
        } else {
            this.line.append(value);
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
