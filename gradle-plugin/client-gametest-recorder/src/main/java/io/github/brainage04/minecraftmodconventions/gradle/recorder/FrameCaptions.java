package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;

/**
 * The caption record of a recording: for each frame of the output video, the id of the caption the client drew into
 * that frame's picture ({@code 0} for none). The client writes one id per slot of its capture clock
 * ({@code GameCapture}, {@code CaptionRecord}); the recorder aligns those to the frames the trimmed video keeps and
 * writes the result beside the video, where {@code scripts/trim_stages.py} reads it.
 *
 * <p>The file is the {@link #MAGIC}, a little-endian 32-bit count, and that many little-endian 32-bit ids.
 */
final class FrameCaptions {
    static final String MAGIC = "MMCFCAP1";
    private static final int WORD_BYTES = Integer.BYTES;
    private static final double MICROS_PER_SECOND = 1_000_000.0;

    private FrameCaptions() {
    }

    /** The ids of the client's raw record, one per slot, from its little-endian words. */
    static int[] parseRaw(final byte[] bytes) {
        if (bytes.length % WORD_BYTES != 0) {
            throw new IllegalArgumentException("The client's caption record is " + bytes.length
                    + " bytes, not a whole number of " + WORD_BYTES + "-byte ids");
        }
        final ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        final int[] ids = new int[bytes.length / WORD_BYTES];
        for (int slot = 0; slot < ids.length; slot++) {
            ids[slot] = buffer.getInt();
        }
        return ids;
    }

    /**
     * The ids of the output video's frames. Output frame {@code i} was cut from raw frame {@code first + i}, which
     * sits in the capture's slot {@code round(pts * fps) - startFrames}: the capture clock gives slot {@code k} the
     * presentation time {@code (startFrames + k) / fps}. A frame in {@code repaired} (an output frame number) was
     * replaced by the frame before its run of repaired frames, or after it for a run that opens the video, as
     * {@link TornFrames#repairFilter} does, so it carries that frame's id.
     *
     * @throws IllegalArgumentException when a raw frame's slot is not in the record
     */
    static int[] align(
            final int[] slotIds, final double[] rawFrameSeconds, final int first, final int end,
            final long startFrames, final int fps, final List<Integer> repaired) {
        final int[] ids = new int[end - first];
        for (int frame = 0; frame < ids.length; frame++) {
            final long slot = Math.round(rawFrameSeconds[first + frame] * fps) - startFrames;
            if (slot < 0 || slot >= slotIds.length) {
                throw new IllegalArgumentException("Raw frame " + (first + frame) + " is in capture slot " + slot
                        + ", but the client's caption record holds " + slotIds.length + " slots");
            }
            ids[frame] = slotIds[(int) slot];
        }
        int runStart = 0;
        while (runStart < repaired.size()) {
            int runEnd = runStart;
            while (runEnd + 1 < repaired.size() && repaired.get(runEnd + 1) == repaired.get(runEnd) + 1) {
                runEnd++;
            }
            final int firstRepaired = repaired.get(runStart);
            final int lastRepaired = repaired.get(runEnd);
            final int replacement = firstRepaired > 0 ? firstRepaired - 1 : lastRepaired + 1;
            for (int frame = firstRepaired; frame <= lastRepaired; frame++) {
                ids[frame] = ids[replacement];
            }
            runStart = runEnd + 1;
        }
        return ids;
    }

    static byte[] encode(final int[] ids) {
        final byte[] magic = MAGIC.getBytes(StandardCharsets.US_ASCII);
        final ByteBuffer buffer = ByteBuffer.allocate(magic.length + WORD_BYTES * (1 + ids.length))
                .order(ByteOrder.LITTLE_ENDIAN);
        buffer.put(magic).putInt(ids.length);
        for (int id : ids) {
            buffer.putInt(id);
        }
        return buffer.array();
    }

    /** The slot count of a capture that started at {@code startUs}: its first frame, as the recorder records it. */
    static long startFrames(final long startUs, final int fps) {
        return Math.round(startUs * fps / MICROS_PER_SECOND);
    }
}
