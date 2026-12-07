package io.github.brainage04.minecraftmodconventions;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.io.UncheckedIOException;
import java.lang.management.ManagementFactory;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordingEventLogTest {
    private static final long START_MILLIS = 1_794_398_400_000L;
    private static final long TICK_MILLIS = 50L;
    private static final String LMB = "key.mouse.left";
    private static final String W = "key.keyboard.w";
    private static final int WARM_UP_TICKS = 20_000;
    private static final int MEASURED_TICKS = 4_000;
    private static final int BUFFERS_CROSSED = 8;
    /** {@code FileOutputStream.writeBytes} copies up to this many bytes on the stack and mallocs for more ({@code io_util.c:58,166-167}, jdk-25.0.1-ga). */
    private static final int FILE_STREAM_STACK_BUFFER_BYTES = 8192;
    private static final int TICKS_PER_SECOND = 20;
    private static final String UNICODE_CAPTION = "Sword \u00e9\u00e8 | \u2014 \ud83d\ude00 \"quoted\" and a longer second part";

    private final ByteArrayOutputStream out = new ByteArrayOutputStream();
    private long now = START_MILLIS;
    private long worldTicks;

    private RecordingEventLog open() {
        return new RecordingEventLog(out, "example", now);
    }

    private void tick(RecordingEventLog log) {
        now += TICK_MILLIS;
        worldTicks++;
        log.tick(worldTicks, now, 12.5F, -3.0F, "");
    }

    private void pausedTick(RecordingEventLog log) {
        now += TICK_MILLIS;
        log.tick(worldTicks, now, 12.5F, -3.0F, "");
    }

    private List<JsonObject> lines() {
        List<JsonObject> lines = new ArrayList<>();
        for (String line : out.toString(StandardCharsets.UTF_8).split("\n")) {
            if (!line.isBlank()) {
                lines.add(JsonParser.parseString(line).getAsJsonObject());
            }
        }
        return lines;
    }

    private List<JsonObject> ticks() {
        return lines().stream().filter(line -> "tick".equals(line.get("event").getAsString())).toList();
    }

    private static List<String> names(JsonObject line, String field) {
        List<String> names = new ArrayList<>();
        JsonElement array = line.get(field);
        if (array != null) {
            for (JsonElement element : (JsonArray) array) {
                names.add(element.getAsString());
            }
        }
        return names;
    }

    @Test
    void theFirstLineIsTheManifestTheCheckerReads() {
        RecordingEventLog log = open();
        log.close(now);

        JsonObject manifest = lines().getFirst();
        assertEquals("manifest", manifest.get("event").getAsString());
        assertEquals(0, manifest.get("tick").getAsInt());
        assertEquals(START_MILLIS, manifest.get("time_millis").getAsLong());
        assertEquals("example", manifest.get("take_id").getAsString());
        assertEquals(List.of("ticks", "stage_start", "stage_end", "chat", "rule_check", "hold", "span", "caption",
                "setting_opt_out", "server_tick_timing"), names(manifest, "streams"));
    }

    @Test
    void aTickLineCarriesTheServerTickItWasPairedWithAndNoneWhenThereIsNoServer() {
        RecordingEventLog log = open();
        log.serverTick(120);
        tick(log);
        log.serverTick(RecordingEventLog.NO_SERVER_TICK);
        tick(log);
        log.close(now);

        List<JsonObject> ticks = ticks();
        assertEquals(120, ticks.get(0).get("server_tick").getAsInt());
        assertFalse(ticks.get(1).has("server_tick"));
    }

    @Test
    void serverTimingKeepsMonotonicStartAndDurationSeparateFromClientTicks() {
        RecordingEventLog log = open();
        log.serverTiming(1, 10.0F, now, 1000L, 2000L);
        log.close(now);
        JsonObject timing = lines().stream()
                .filter(line -> "server_tick_timing".equals(line.get("event").getAsString()))
                .findFirst().orElseThrow();
        assertEquals(1, timing.get("server_tick").getAsInt());
        assertEquals(10.0F, timing.get("tick_rate").getAsFloat());
        assertEquals(1000L, timing.get("start_nanos").getAsLong());
        assertEquals(2000L, timing.get("duration_nanos").getAsLong());
        assertEquals(now, timing.get("time_millis").getAsLong());
    }

    @Test
    void aSpanLineNamesItsIdAndBothEndsAndIsFlushedAtOnce() {
        RecordingEventLog log = open();
        log.span(now - 1000, now, "spawn.first");

        List<JsonObject> spans = lines().stream().filter(line -> "span".equals(line.get("event").getAsString())).toList();
        assertEquals(1, spans.size(), "the line is on disk before the log closes");
        assertEquals("spawn.first", spans.get(0).get("stage_id").getAsString());
        assertEquals(now, spans.get(0).get("time_millis").getAsLong());
        assertEquals(now - 1000, spans.get(0).get("start_millis").getAsLong());
        log.close(now);
    }

    @Test
    void aSpanStartLineNamesItsIdAndStartAndIsFlushedAtOnce() {
        RecordingEventLog log = open();
        log.spanStart(now - 1000, "spawn.first");

        List<JsonObject> starts = lines().stream().filter(line -> "span_start".equals(line.get("event").getAsString())).toList();
        assertEquals(1, starts.size(), "the line is on disk before the log closes");
        assertEquals("spawn.first", starts.get(0).get("stage_id").getAsString());
        assertEquals(now - 1000, starts.get(0).get("time_millis").getAsLong());
        assertEquals(now - 1000, starts.get(0).get("start_millis").getAsLong());
        log.close(now);
    }

    @Test
    void theManifestListsTheSpanStream() {
        assertTrue(RecordingEventLog.STREAMS.contains("span"));
    }

    @Test
    void aCaptionLineNamesItsIdItsTextAndTheStageItOpens() {
        RecordingEventLog log = open();
        tick(log);
        log.caption(now + 10L, 3, "Sword | Rule on", "demo.first");
        log.caption(now + 20L, 4, "Sword | \"Rule\" on, later", null);
        log.close(now);

        List<JsonObject> captions = lines().stream()
                .filter(line -> "caption".equals(line.get("event").getAsString())).toList();
        assertEquals(2, captions.size());
        assertEquals(3, captions.get(0).get("caption_id").getAsInt());
        assertEquals("Sword | Rule on", captions.get(0).get("text").getAsString());
        assertEquals("demo.first", captions.get(0).get("stage_id").getAsString());
        assertEquals(1, captions.get(0).get("tick").getAsInt());
        assertEquals(2, captions.get(0).get("client_tick").getAsInt(), "it falls before client tick 2");
        assertEquals(START_MILLIS + TICK_MILLIS + 10L, captions.get(0).get("time_millis").getAsLong());
        assertEquals(4, captions.get(1).get("caption_id").getAsInt());
        assertEquals("Sword | \"Rule\" on, later", captions.get(1).get("text").getAsString());
        assertFalse(captions.get(1).has("stage_id"), "a caption that opens no stage names none");
    }

    @Test
    void aCaptionLineIsOnDiskBeforeTheLogCloses() {
        RecordingEventLog log = open();
        log.caption(now, 1, "First", null);

        assertEquals(1, lines().stream().filter(line -> "caption".equals(line.get("event").getAsString())).count());
        log.close(now);
    }

    @Test
    void aLiveStageStartSaysSoAndAPlainOneLeavesTheFieldOut() {
        RecordingEventLog log = open();
        log.stage(true, now, "demo.counter", true);
        log.stage(false, now + 10L, "demo.counter", true);
        log.stage(true, now + 20L, "demo.plain", false);
        log.close(now + 30L);

        List<JsonObject> lines = lines();
        assertTrue(lines.get(1).get("live_caption").getAsBoolean());
        assertFalse(lines.get(2).has("live_caption"), "only a start line carries it");
        assertFalse(lines.get(3).has("live_caption"));
    }

    @Test
    void aRuleCheckLineNamesTheRuleTheStageAndTheVerdict() {
        RecordingEventLog log = open();
        log.ruleCheck(now, "R1", "showcase.sword", null);
        log.ruleCheck(now, "R4", "showcase.sword", "R4 FAIL stage showcase.sword: the caption changed");
        log.close(now);

        List<JsonObject> checks = lines().stream().filter(line -> "rule_check".equals(line.get("event").getAsString())).toList();
        assertEquals(2, checks.size());
        assertEquals("R1", checks.get(0).get("rule").getAsString());
        assertEquals("showcase.sword", checks.get(0).get("stage_id").getAsString());
        assertTrue(checks.get(0).get("ok").getAsBoolean());
        assertFalse(checks.get(0).has("text"));
        assertFalse(checks.get(1).get("ok").getAsBoolean());
        assertEquals("R4 FAIL stage showcase.sword: the caption changed", checks.get(1).get("text").getAsString());
    }

    @Test
    void theManifestListsTheSettingOptOutStream() {
        assertTrue(RecordingEventLog.STREAMS.contains("setting_opt_out"));
    }

    @Test
    void aSettingOptOutLineNamesTheSettingTheReasonAndTheStageOrTheTake() {
        RecordingEventLog log = open();
        log.settingOptOut(now, "showcase.long-drop", "fov", "the stage is about a zoom");
        log.settingOptOut(now, null, "cameraType", "the film is shot in third person");
        log.close(now);

        List<JsonObject> opts = lines().stream().filter(line -> "setting_opt_out".equals(line.get("event").getAsString())).toList();
        assertEquals(2, opts.size());
        assertEquals("stage", opts.get(0).get("scope").getAsString());
        assertEquals("showcase.long-drop", opts.get(0).get("stage_id").getAsString());
        assertEquals("fov", opts.get(0).get("setting").getAsString());
        assertEquals("the stage is about a zoom", opts.get(0).get("reason").getAsString());
        assertEquals("take", opts.get(1).get("scope").getAsString());
        assertFalse(opts.get(1).has("stage_id"));
        assertEquals("cameraType", opts.get(1).get("setting").getAsString());
    }

    @Test
    void aHoldIsAStartAndAnEndLineWithItsLengthInTicks() {
        RecordingEventLog log = open();
        tick(log);
        log.hold(now, true, 30);
        tick(log);
        log.hold(now, false, 30);
        log.close(now);

        List<JsonObject> holds = lines().stream().filter(line -> line.get("event").getAsString().startsWith("hold_")).toList();
        assertEquals(List.of("hold_start", "hold_end"), holds.stream().map(line -> line.get("event").getAsString()).toList());
        assertEquals(30, holds.get(0).get("ticks").getAsInt());
        assertEquals(2, holds.get(0).get("client_tick").getAsInt(), "the client tick of the next tick line");
    }

    @Test
    void aHoldWhoseLengthIsNotKnownAtItsStartLeavesTheTicksOut() {
        RecordingEventLog log = open();
        log.hold(now, true, RecordingEventLog.NO_TICKS);
        tick(log);
        log.hold(now, false, 18);
        log.close(now);

        List<JsonObject> holds = lines().stream().filter(line -> line.get("event").getAsString().startsWith("hold_")).toList();
        assertFalse(holds.get(0).has("ticks"));
        assertEquals(18, holds.get(1).get("ticks").getAsInt());
    }

    @Test
    void everyClientTickIsOneLineInOrder() {
        RecordingEventLog log = open();
        for (int index = 0; index < 5; index++) {
            tick(log);
        }
        log.close(now);

        List<JsonObject> ticks = ticks();
        assertEquals(5, ticks.size());
        for (int index = 0; index < ticks.size(); index++) {
            JsonObject line = ticks.get(index);
            assertEquals(index + 1, line.get("tick").getAsInt());
            assertEquals(index + 1, line.get("client_tick").getAsInt());
            assertEquals(START_MILLIS + (index + 1) * TICK_MILLIS, line.get("time_millis").getAsLong());
            assertEquals(12.5, line.get("yaw").getAsDouble(), 0.0);
            assertEquals(-3.0, line.get("pitch").getAsDouble(), 0.0);
            assertEquals(List.of(), names(line, "down"));
        }
        assertEquals(6, lines().size(), "the manifest and one line per tick, nothing else");
    }

    @Test
    void aClientTickWithoutAWorldTickIsItsOwnLineAndKeepsTheWorldCount() {
        RecordingEventLog log = open();
        tick(log);
        log.key(LMB, true);
        pausedTick(log);
        pausedTick(log);
        log.key(LMB, false);
        pausedTick(log);
        tick(log);
        log.close(now);

        List<JsonObject> ticks = ticks();
        assertEquals(5, ticks.size());
        assertEquals(List.of(1, 1, 1, 1, 2), ticks.stream().map(line -> line.get("tick").getAsInt()).toList());
        assertEquals(List.of(1, 2, 3, 4, 5), ticks.stream().map(line -> line.get("client_tick").getAsInt()).toList());
        assertEquals(List.of(LMB), names(ticks.get(1), "press"), "the press keeps its own client tick");
        assertEquals(List.of(LMB), names(ticks.get(2), "down"));
        assertEquals(List.of(LMB), names(ticks.get(3), "release"), "and so does the release, two ticks later");
    }

    @Test
    void aPressShowsInTheTickItArrivedInAndStaysDownUntilItsRelease() {
        RecordingEventLog log = open();
        tick(log);
        log.key(LMB, true);
        tick(log);
        tick(log);
        log.key(LMB, false);
        tick(log);
        tick(log);
        log.close(now);

        List<JsonObject> ticks = ticks();
        assertEquals(List.of(), names(ticks.get(0), "press"));
        assertEquals(List.of(LMB), names(ticks.get(1), "press"));
        assertEquals(List.of(LMB), names(ticks.get(1), "down"));
        assertEquals(List.of(), names(ticks.get(2), "press"));
        assertEquals(List.of(LMB), names(ticks.get(2), "down"));
        assertEquals(List.of(LMB), names(ticks.get(3), "release"));
        assertEquals(List.of(), names(ticks.get(3), "down"));
        assertEquals(List.of(), names(ticks.get(4), "release"));
    }

    @Test
    void aPressWhileTheKeyIsHeldIsAPressEventWithTheKeyAlreadyDown() {
        RecordingEventLog log = open();
        log.key(LMB, true);
        tick(log);
        tick(log);
        log.key(LMB, true);
        tick(log);
        log.close(now);

        List<JsonObject> ticks = ticks();
        assertEquals(List.of(LMB), names(ticks.get(0), "press"));
        assertEquals(List.of(), names(ticks.get(0), "press_while_down"), "the first press found the key up");
        assertEquals(List.of(LMB), names(ticks.get(1), "down"), "held, with no event of its own");
        assertEquals(List.of(), names(ticks.get(1), "press"));
        assertEquals(List.of(LMB), names(ticks.get(2), "press"));
        assertEquals(List.of(LMB), names(ticks.get(2), "press_while_down"));
        assertEquals(List.of(LMB), names(ticks.get(2), "down"));
        assertEquals(List.of(), names(ticks.get(2), "release"));
    }

    @Test
    void aPressAndReleaseInOneTickAreBothReportedAndTheKeyEndsUp() {
        RecordingEventLog log = open();
        log.key(W, true);
        log.key(W, false);
        log.key(W, true);
        log.key(W, false);
        tick(log);
        log.close(now);

        JsonObject line = ticks().getFirst();
        assertEquals(List.of(W, W), names(line, "press"));
        assertEquals(List.of(W, W), names(line, "release"));
        assertEquals(List.of(), names(line, "press_while_down"));
        assertEquals(List.of(), names(line, "down"));
    }

    @Test
    void aReleaseOfAKeyThatWasNotDownIsNotAnEvent() {
        RecordingEventLog log = open();
        log.key(W, false);
        tick(log);
        log.close(now);

        assertEquals(List.of(), names(ticks().getFirst(), "release"));
    }

    @Test
    void severalKeysDownAreListedInThePressOrder() {
        RecordingEventLog log = open();
        log.key(W, true);
        log.key(LMB, true);
        tick(log);
        log.key(W, false);
        tick(log);
        log.close(now);

        List<JsonObject> ticks = ticks();
        assertEquals(List.of(W, LMB), names(ticks.get(0), "down"));
        assertEquals(List.of(LMB), names(ticks.get(1), "down"));
    }

    @Test
    void stageMarkersAreStageStartAndStageEndLinesBetweenTheTicksTheyFellBetween() {
        RecordingEventLog log = open();
        tick(log);
        log.stage(true, now + 10L, "demo.first", false);
        tick(log);
        log.stage(false, now + 10L, "demo.first", false);
        log.close(now);

        List<JsonObject> lines = lines();
        JsonObject start = lines.get(2);
        assertEquals("stage_start", start.get("event").getAsString());
        assertEquals("demo.first", start.get("stage_id").getAsString());
        assertEquals(1, start.get("tick").getAsInt(), "one world tick had happened");
        assertEquals(2, start.get("client_tick").getAsInt(), "it falls before client tick 2");
        assertEquals(START_MILLIS + TICK_MILLIS + 10L, start.get("time_millis").getAsLong());
        JsonObject end = lines.get(4);
        assertEquals("stage_end", end.get("event").getAsString());
        assertEquals("demo.first", end.get("stage_id").getAsString());
        assertEquals(2, end.get("tick").getAsInt());
        assertEquals(3, end.get("client_tick").getAsInt());
    }

    @Test
    void aChatLineIsAChatEventWithItsText() {
        RecordingEventLog log = open();
        tick(log);
        log.chat(now + 5L, "<Alex> say \"hi\"\nsecond line");
        log.close(now);

        JsonObject chat = lines().get(2);
        assertEquals("chat", chat.get("event").getAsString());
        assertEquals(1, chat.get("tick").getAsInt());
        assertEquals(2, chat.get("client_tick").getAsInt());
        assertEquals("<Alex> say \"hi\"\nsecond line", chat.get("text").getAsString());
    }

    @Test
    void theCaptionOnScreenIsOnEveryTickItShowsAndAbsentWhenThereIsNone() {
        RecordingEventLog log = open();
        log.tick(1, now + TICK_MILLIS, 0.0F, 0.0F, "");
        log.tick(2, now + 2 * TICK_MILLIS, 0.0F, 0.0F, UNICODE_CAPTION);
        log.tick(3, now + 3 * TICK_MILLIS, 0.0F, 0.0F, UNICODE_CAPTION);
        log.close(now);

        List<JsonObject> ticks = ticks();
        assertFalse(ticks.get(0).has("caption"));
        assertEquals(UNICODE_CAPTION, ticks.get(1).get("caption").getAsString());
        assertEquals(UNICODE_CAPTION, ticks.get(2).get("caption").getAsString());
    }

    @Test
    void aTickWithNoCameraWritesNullAngles() {
        RecordingEventLog log = open();
        log.tick(1, now + TICK_MILLIS, Float.NaN, Float.NaN, "");
        log.close(now);

        JsonObject line = ticks().getFirst();
        assertTrue(line.get("yaw").isJsonNull());
        assertTrue(line.get("pitch").isJsonNull());
    }

    @Test
    void inputAfterTheLastTickIsWrittenWhenTheLogCloses() {
        RecordingEventLog log = open();
        tick(log);
        log.key(LMB, true);
        log.key(LMB, false);
        log.stage(false, now + 5L, "demo.last", false);
        log.close(now + 10L);

        List<JsonObject> lines = lines();
        assertEquals(1, ticks().size(), "closing invents no client tick");
        JsonObject last = lines.getLast();
        assertEquals("input_end", last.get("event").getAsString());
        assertEquals(List.of(LMB), names(last, "press"));
        assertEquals(List.of(LMB), names(last, "release"));
        assertEquals(List.of(), names(last, "down"));
        assertEquals(1, last.get("tick").getAsInt(), "the last world tick, not a new one");
        assertEquals(2, last.get("client_tick").getAsInt());
        assertEquals(START_MILLIS + TICK_MILLIS + 10L, last.get("time_millis").getAsLong());
    }

    @Test
    void aKeyStillHeldAtTheEndIsListedInTheClosingRecord() {
        RecordingEventLog log = open();
        tick(log);
        log.key(W, true);
        log.close(now + 10L);

        JsonObject last = lines().getLast();
        assertEquals("input_end", last.get("event").getAsString());
        assertEquals(List.of(W), names(last, "press"));
        assertEquals(List.of(W), names(last, "down"));
    }

    @Test
    void closingWithNothingPendingWritesNoClosingRecord() {
        RecordingEventLog log = open();
        tick(log);
        log.close(now + 10L);

        assertEquals("tick", lines().getLast().get("event").getAsString());
    }

    @Test
    void theStreamOnlyEverHoldsWholeLinesAndTheFirstTickAfterASecondWritesThemOut() {
        RecordingEventLog log = open();
        for (int index = 0; index < TICKS_PER_SECOND + 5; index++) {
            tick(log);
            byte[] written = out.toByteArray();
            assertTrue(written.length == 0 || written[written.length - 1] == '\n', "a partial line reached the file");
        }

        int afterAboutASecond = out.size();
        assertTrue(afterAboutASecond > 0, "25 ticks of 50 ms must have reached the stream before the log closes");
        assertTrue(lines().size() >= TICKS_PER_SECOND, "at most the last second is still buffered");
    }

    @Test
    void everyWriteToTheStreamIsWholeLinesAndSmallEnoughForTheJdksStackBuffer() throws IOException {
        WriteLog stream = new WriteLog();
        RecordingEventLog log = new RecordingEventLog(stream, "example", START_MILLIS);
        long millis = START_MILLIS;
        for (int index = 0; index < MEASURED_TICKS; index++) {
            log.key(LMB, index % 2 == 0);
            log.tick(index + 1, millis += TICK_MILLIS, 10.0F + index, 5.0F, UNICODE_CAPTION);
        }
        log.close(millis);

        assertTrue(stream.writes.size() > BUFFERS_CROSSED, "the run must flush many times");
        for (byte[] write : stream.writes) {
            assertTrue(write.length <= FILE_STREAM_STACK_BUFFER_BYTES, "a write of " + write.length + " bytes");
            assertEquals('\n', write[write.length - 1], "a write that ends inside a line");
        }
    }

    @Test
    void aFailedFinalWriteStillClosesTheStreamAndKeepsTheWriteFailure() {
        WriteLog stream = new WriteLog();
        RecordingEventLog log = new RecordingEventLog(stream, "example", START_MILLIS);
        tick(log);
        log.key(LMB, true);
        stream.failWrites = true;
        stream.failClose = true;

        UncheckedIOException thrown = assertThrows(UncheckedIOException.class, () -> log.close(now + 10L));

        assertTrue(stream.closed, "the stream was left open");
        assertEquals("write failed", thrown.getCause().getMessage());
        assertEquals(1, thrown.getSuppressed().length, "the close failure is kept beside the write failure");
    }

    @Test
    void aFailedFinalWriteWithoutPendingInputStillClosesTheStream() {
        WriteLog stream = new WriteLog();
        RecordingEventLog log = new RecordingEventLog(stream, "example", START_MILLIS);
        tick(log);
        stream.failWrites = true;

        assertThrows(UncheckedIOException.class, () -> log.close(now + 10L));

        assertTrue(stream.closed, "the stream was left open");
    }

    private static final class WriteLog extends OutputStream {
        final List<byte[]> writes = new ArrayList<>();
        boolean failWrites;
        boolean failClose;
        boolean closed;

        @Override
        public void write(int value) throws IOException {
            write(new byte[] {(byte) value}, 0, 1);
        }

        @Override
        public void write(byte[] bytes, int offset, int length) throws IOException {
            if (failWrites) {
                throw new IOException("write failed");
            }
            writes.add(Arrays.copyOfRange(bytes, offset, offset + length));
        }

        @Override
        public void close() throws IOException {
            closed = true;
            if (failClose) {
                throw new IOException("close failed");
            }
        }
    }

    @Test
    void aSteadyStateTickAllocatesNothingInTheSerializer() throws IOException {
        assertEquals(0L, allocatedBy(OutputStream.nullOutputStream()), "bytes allocated by the serializer");
    }

    @Test
    void aSteadyStateTickAllocatesNothingThroughTheFileStreamAcrossManyFlushes(@TempDir Path directory)
            throws IOException {
        Path file = directory.resolve("events.jsonl");
        long allocated;
        try (FileOutputStream stream = new FileOutputStream(file.toFile())) {
            allocated = allocatedBy(stream);
        }

        assertTrue(Files.size(file) > RecordingEventLog.BUFFER_BYTES * BUFFERS_CROSSED, "the run must cross the buffer many times");
        assertEquals(0L, allocated, "bytes allocated by the log and the file write");
    }

    private static long allocatedBy(OutputStream stream) throws IOException {
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long thread = Thread.currentThread().threadId();
        RecordingEventLog log = new RecordingEventLog(stream, "example", START_MILLIS);
        long millis = START_MILLIS;
        long world = 0;
        for (int index = 0; index < WARM_UP_TICKS; index++) {
            log.key(LMB, index % 2 == 0);
            log.tick(++world, millis += TICK_MILLIS, 10.0F + index, 5.0F, UNICODE_CAPTION);
        }
        long baseline = threads.getThreadAllocatedBytes(thread);
        baseline = threads.getThreadAllocatedBytes(thread) - baseline;
        long before = threads.getThreadAllocatedBytes(thread);
        for (int index = 0; index < MEASURED_TICKS; index++) {
            log.key(LMB, index % 2 == 0);
            log.tick(++world, millis += TICK_MILLIS, 10.0F + index, 5.0F, UNICODE_CAPTION);
        }
        long allocated = threads.getThreadAllocatedBytes(thread) - before - baseline;
        log.close(millis);
        return allocated;
    }
}
