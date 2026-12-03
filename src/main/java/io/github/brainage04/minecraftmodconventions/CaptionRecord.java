package io.github.brainage04.minecraftmodconventions;

import java.io.IOException;
import java.io.OutputStream;

/**
 * The caption record of a game capture: one little-endian 32-bit caption id for every video slot
 * the capture writes, in slot order, where 0 means no caption was drawn in that slot's picture. The
 * recorder reads it after the run and aligns it to the output video's frames. Each id is written to
 * the stream as its slot is, so a client that is killed loses none of the slots already in the
 * video, and the 4-byte buffer is made once.
 */
final class CaptionRecord {
    private static final int BYTES_PER_ID = Integer.BYTES;
    private static final int BITS_PER_BYTE = Byte.SIZE;

    private final OutputStream out;
    private final byte[] bytes = new byte[BYTES_PER_ID];

    CaptionRecord(final OutputStream out) {
        this.out = out;
    }

    void append(final int captionId) throws IOException {
        for (int index = 0; index < BYTES_PER_ID; index++) {
            this.bytes[index] = (byte) (captionId >>> (BITS_PER_BYTE * index));
        }
        this.out.write(this.bytes);
        this.out.flush();
    }
}
