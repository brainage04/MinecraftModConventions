package io.github.brainage04.minecraftmodconventions;

import java.io.IOException;
import java.io.OutputStream;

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
