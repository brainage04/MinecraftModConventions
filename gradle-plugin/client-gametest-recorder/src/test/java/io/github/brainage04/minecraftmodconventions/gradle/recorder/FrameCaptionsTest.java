package io.github.brainage04.minecraftmodconventions.gradle.recorder;

import org.junit.jupiter.api.Test;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FrameCaptionsTest {
    private static final int FPS = 30;
    private static final long START_FRAMES = 53_834_985_352L;

    /** The presentation time of capture slot {@code slot}, as the raw capture's frames carry it. */
    private static double pts(long slot) {
        return (START_FRAMES + slot) / (double) FPS;
    }

    private static double[] consecutive(int frames) {
        double[] times = new double[frames];
        for (int frame = 0; frame < frames; frame++) {
            times[frame] = pts(frame);
        }
        return times;
    }

    @Test
    void theRecordIsAMagicACountAndOneLittleEndianIdPerFrame() {
        byte[] bytes = FrameCaptions.encode(new int[] {0, 7, 300});

        ByteBuffer buffer = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN);
        byte[] magic = new byte[FrameCaptions.MAGIC.length()];
        buffer.get(magic);
        assertEquals("MMCFCAP1", new String(magic, StandardCharsets.US_ASCII));
        assertEquals(3, buffer.getInt());
        assertEquals(0, buffer.getInt());
        assertEquals(7, buffer.getInt());
        assertEquals(300, buffer.getInt());
        assertEquals(0, buffer.remaining());
    }

    @Test
    void theClientsRawRecordIsOneIdPerSlot() {
        byte[] raw = ByteBuffer.allocate(12).order(ByteOrder.LITTLE_ENDIAN).putInt(0).putInt(7).putInt(9).array();

        assertArrayEquals(new int[] {0, 7, 9}, FrameCaptions.parseRaw(raw));
    }

    @Test
    void aRawRecordThatEndsInTheMiddleOfAnIdFailsClosed() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> FrameCaptions.parseRaw(new byte[] {1, 0, 0, 0, 2, 0}));

        assertTrue(failure.getMessage().contains("6 bytes"), failure.getMessage());
    }

    @Test
    void theOutputFramesTakeTheIdsOfTheRawFramesTheyWereCutFrom() {
        int[] slots = {0, 0, 1, 1, 2};

        int[] ids = FrameCaptions.align(slots, consecutive(5), 1, 4, START_FRAMES, FPS, List.of());

        assertArrayEquals(new int[] {0, 1, 1}, ids);
    }

    @Test
    void aRawFrameIsFoundByItsPresentationTimeNotByItsPosition() {
        // The capture's muxer dropped slot 1: raw frame 1 is slot 2.
        double[] times = {pts(0), pts(2), pts(3)};

        int[] ids = FrameCaptions.align(new int[] {4, 5, 6, 7}, times, 0, 3, START_FRAMES, FPS, List.of());

        assertArrayEquals(new int[] {4, 6, 7}, ids);
    }

    @Test
    void aFrameWhoseSlotTheRecordNeverWroteFailsClosed() {
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> FrameCaptions.align(new int[] {1, 2}, consecutive(4), 0, 4, START_FRAMES, FPS, List.of()));

        assertTrue(failure.getMessage().contains("slot 2"), failure.getMessage());
    }

    @Test
    void aRepairedFrameShowsTheFrameBeforeItsRunSoItHasThatFramesId() {
        int[] ids = FrameCaptions.align(new int[] {5, 6, 7, 8}, consecutive(4), 0, 4, START_FRAMES, FPS, List.of(1, 2));

        assertArrayEquals(new int[] {5, 5, 5, 8}, ids);
    }

    @Test
    void aRepairedRunThatOpensTheVideoShowsTheFrameAfterIt() {
        int[] ids = FrameCaptions.align(new int[] {5, 6, 7}, consecutive(3), 0, 3, START_FRAMES, FPS, List.of(0));

        assertArrayEquals(new int[] {6, 6, 7}, ids);
    }

    @Test
    void theStartFrameIsRecoveredFromTheMicrosecondTheRecorderWrote() {
        // The recorder writes captureStartFrames * 1_000_000 / fps with integer division, which truncates.
        long startUs = START_FRAMES * 1_000_000L / FPS;

        assertEquals(START_FRAMES, FrameCaptions.startFrames(startUs, FPS));
    }
}
