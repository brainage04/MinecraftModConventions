package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;

class CaptionRecordTest {
    private static final int BYTES_PER_ID = 4;

    @Test
    void everySlotIsOneLittleEndianId() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CaptionRecord record = new CaptionRecord(out);

        record.append(0);
        record.append(7);
        record.append(7);
        record.append(0x01020304);

        assertArrayEquals(new byte[] {
                0, 0, 0, 0,
                7, 0, 0, 0,
                7, 0, 0, 0,
                4, 3, 2, 1}, out.toByteArray());
    }

    @Test
    void anIdIsOnTheStreamWhenItsSlotIsWritten() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        CaptionRecord record = new CaptionRecord(out);

        record.append(5);

        assertEquals(BYTES_PER_ID, out.size(), "a slot's id reaches the stream at once, so a killed client loses none");
    }
}
