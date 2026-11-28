package io.github.brainage04.minecraftmodconventions;

import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import org.junit.jupiter.api.Test;

import java.io.Writer;
import java.io.StringWriter;
import java.lang.management.ManagementFactory;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RecordingEventLogTest {
    private static final long START_MILLIS = 1_794_398_400_000L;
    private static final long TICK_MILLIS = 50L;
    private static final String LMB = "key.mouse.left";
    private static final String W = "key.keyboard.w";
    private static final int WARM_UP_TICKS = 20_000;
    private static final int MEASURED_TICKS = 2_000;

    private final StringWriter out = new StringWriter();
    private long now = START_MILLIS;

    private RecordingEventLog open() {
        return new RecordingEventLog(out, "example", now);
    }

    private void tick(RecordingEventLog log) {
        now += TICK_MILLIS;
        log.tick(now, 12.5F, -3.0F, "");
    }

    private List<JsonObject> lines() {
        List<JsonObject> lines = new ArrayList<>();
        for (String line : out.toString().split("\n")) {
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
        log.close();

        JsonObject manifest = lines().getFirst();
        assertEquals("manifest", manifest.get("event").getAsString());
        assertEquals(0, manifest.get("tick").getAsInt());
        assertEquals(START_MILLIS, manifest.get("time_millis").getAsLong());
        assertEquals("example", manifest.get("take_id").getAsString());
        assertEquals(List.of("ticks", "stage_start", "stage_end", "chat"), names(manifest, "streams"));
    }

    @Test
    void everyClientTickIsOneLineInOrder() {
        RecordingEventLog log = open();
        for (int index = 0; index < 5; index++) {
            tick(log);
        }
        log.close();

        List<JsonObject> ticks = ticks();
        assertEquals(5, ticks.size());
        for (int index = 0; index < ticks.size(); index++) {
            JsonObject line = ticks.get(index);
            assertEquals(index + 1, line.get("tick").getAsInt());
            assertEquals(START_MILLIS + (index + 1) * TICK_MILLIS, line.get("time_millis").getAsLong());
            assertEquals(12.5, line.get("yaw").getAsDouble(), 0.0);
            assertEquals(-3.0, line.get("pitch").getAsDouble(), 0.0);
            assertEquals(List.of(), names(line, "down"));
        }
        assertEquals(6, lines().size(), "the manifest and one line per tick, nothing else");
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
        log.close();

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
        log.close();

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
        log.close();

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
        log.close();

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
        log.close();

        List<JsonObject> ticks = ticks();
        assertEquals(List.of(W, LMB), names(ticks.get(0), "down"));
        assertEquals(List.of(LMB), names(ticks.get(1), "down"));
    }

    @Test
    void stageMarkersAreStageStartAndStageEndLinesWithTheNextTickNumber() {
        RecordingEventLog log = open();
        tick(log);
        log.stage(true, now + 10L, "demo.first");
        tick(log);
        log.stage(false, now + 10L, "demo.first");
        log.close();

        List<JsonObject> lines = lines();
        JsonObject start = lines.get(2);
        assertEquals("stage_start", start.get("event").getAsString());
        assertEquals("demo.first", start.get("stage_id").getAsString());
        assertEquals(2, start.get("tick").getAsInt(), "it falls between tick 1 and tick 2");
        assertEquals(START_MILLIS + TICK_MILLIS + 10L, start.get("time_millis").getAsLong());
        JsonObject end = lines.get(4);
        assertEquals("stage_end", end.get("event").getAsString());
        assertEquals("demo.first", end.get("stage_id").getAsString());
        assertEquals(3, end.get("tick").getAsInt());
    }

    @Test
    void aChatLineIsAChatEventWithItsText() {
        RecordingEventLog log = open();
        tick(log);
        log.chat(now + 5L, "<Alex> say \"hi\"\nsecond line");
        log.close();

        JsonObject chat = lines().get(2);
        assertEquals("chat", chat.get("event").getAsString());
        assertEquals(2, chat.get("tick").getAsInt());
        assertEquals("<Alex> say \"hi\"\nsecond line", chat.get("text").getAsString());
    }

    @Test
    void theCaptionOnScreenIsOnEveryTickItShowsAndAbsentWhenThereIsNone() {
        RecordingEventLog log = open();
        log.tick(now + TICK_MILLIS, 0.0F, 0.0F, "");
        log.tick(now + 2 * TICK_MILLIS, 0.0F, 0.0F, "Door | opens \"slowly\"");
        log.tick(now + 3 * TICK_MILLIS, 0.0F, 0.0F, "Door | opens \"slowly\"");
        log.close();

        List<JsonObject> ticks = ticks();
        assertFalse(ticks.get(0).has("caption"));
        assertEquals("Door | opens \"slowly\"", ticks.get(1).get("caption").getAsString());
        assertEquals("Door | opens \"slowly\"", ticks.get(2).get("caption").getAsString());
    }

    @Test
    void aTickWithNoCameraWritesNullAngles() {
        RecordingEventLog log = open();
        log.tick(now + TICK_MILLIS, Float.NaN, Float.NaN, "");
        log.close();

        JsonObject line = ticks().getFirst();
        assertTrue(line.get("yaw").isJsonNull());
        assertTrue(line.get("pitch").isJsonNull());
    }

    @Test
    void aSteadyStateTickAllocatesNothing() {
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        long thread = Thread.currentThread().threadId();
        RecordingEventLog log = new RecordingEventLog(Writer.nullWriter(), "example", START_MILLIS);
        String caption = "A caption | with a subtitle";
        long millis = START_MILLIS;
        for (int index = 0; index < WARM_UP_TICKS; index++) {
            log.key(LMB, index % 2 == 0);
            log.tick(millis += TICK_MILLIS, 10.0F + index, 5.0F, caption);
        }
        long baseline = threads.getThreadAllocatedBytes(thread);
        baseline = threads.getThreadAllocatedBytes(thread) - baseline;
        long before = threads.getThreadAllocatedBytes(thread);
        for (int index = 0; index < MEASURED_TICKS; index++) {
            log.key(LMB, index % 2 == 0);
            log.tick(millis += TICK_MILLIS, 10.0F + index, 5.0F, caption);
        }
        long allocated = threads.getThreadAllocatedBytes(thread) - before - baseline;
        log.close();

        assertEquals(0L, allocated, "bytes allocated by " + MEASURED_TICKS + " ticks with a press or release each");
    }
}
