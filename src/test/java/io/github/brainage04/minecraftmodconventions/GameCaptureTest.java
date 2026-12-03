package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.sounds.SoundEngineExecutor;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Properties;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameCaptureTest {
    /** A capture start on whole frames of 30 fps: frame 53834985352 since the epoch. */
    private static final long START_US = 1_794_499_511_733_333L;
    private static final int RELOAD_CHUNK_FRAMES = 4;
    private static final long RELOAD_WAIT_SECONDS = 10L;
    private static final long RELOAD_FINISH_MS = 2_000L;

    @Test
    void theClockIsTheRecordersStartRateAndFrameSize() {
        GameCapture.Clock clock = GameCapture.Clock.parse("1794499511733333 30 1920 1080\n");

        assertEquals(new GameCapture.Clock(START_US, 30, 1920, 1080), clock);
        assertThrows(IllegalArgumentException.class, () -> GameCapture.Clock.parse("1794499511733333 30"));
    }


    @Test
    void theClockIsLookedForEvenWhenFramesComeFasterThanThePollInterval() {
        // Frames every 33 ms against a 50 ms poll: the check comes due on the first frame, then every second one.
        GameCapture.Poll poll = new GameCapture.Poll(50_000_000L);
        int due = 0;
        for (int frame = 0; frame < 30; frame++) {
            if (poll.due(frame * 33_333_333L)) {
                due++;
            }
        }

        assertEquals(15, due);
    }

    @Test
    void aClockFileThatIsNotYetWholeIsNotAStart(@TempDir Path dir) throws IOException {
        Path clock = dir.resolve("take.clock");

        // The recorder replaces the clock in one move, but a poll that catches a missing, length-0 or part-written
        // file must wait for the next poll instead of throwing out of renderFrame.
        assertNull(GameCapture.readClock(clock));
        Files.writeString(clock, "");
        assertNull(GameCapture.readClock(clock));
        Files.writeString(clock, "1794499511733333 30 1920");
        assertNull(GameCapture.readClock(clock));
        Files.writeString(clock, "1794499511733333 3O 1920 1080");
        assertNull(GameCapture.readClock(clock));
        Files.writeString(clock, "1794499511733333 30 1920 1080\n");
        assertEquals(new GameCapture.Clock(START_US, 30, 1920, 1080), GameCapture.readClock(clock));
    }

    @Test
    void aPartialClockIsRejectedRatherThanReadAsAnotherClock() {
        assertThrows(IllegalArgumentException.class, () -> GameCapture.Clock.parse("1794499511733333 30 1920"));
        assertThrows(NumberFormatException.class, () -> GameCapture.Clock.parse("1794499511733333 3O 1920 1080"));
    }


    @Test
    void aFrameFormatOtherThanFourBytesAPixelFailsTheCapture() {
        assertNull(GameCapture.captureFormatProblem(4));

        String failure = GameCapture.captureFormatProblem(8);
        assertTrue(failure.contains("8 bytes a pixel"), failure);
        assertTrue(failure.contains("RGBA8"), failure);
    }

    @Test
    void aClientOnAnotherGraphicsBackendDoesNotStartAGameTake() {
        assertNull(GameCapture.backendProblem("OpenGL"));

        String vulkan = GameCapture.backendProblem("Vulkan");
        assertTrue(vulkan.contains("Vulkan"), vulkan);
        assertTrue(vulkan.contains("GTR_RECORDING_CAPTURE=x11grab"), vulkan);
        assertTrue(GameCapture.backendProblem(null).contains("no name"), GameCapture.backendProblem(null));
    }

    @Test
    void aMissingLoopbackDeviceFailsNamingItAndTheScreenGrab() {
        IllegalStateException failure = GameCaptureAudio.loopbackUnavailable();
        String message = failure.getMessage();

        // The recorder fails the take at once on this line, so it must name what is missing and the way out.
        assertTrue(message.contains("Failed to open OpenAL device"), message);
        assertTrue(message.contains("ALC_SOFT_loopback"), message);
        assertTrue(message.contains("GTR_RECORDING_CAPTURE=x11grab"), message);
    }

    @Test
    void soundSamplesFollowPresentedFramesWithoutRoundingDrift() {
        assertEquals(0, GameCaptureAudio.sampleIndex(0, 30));
        assertEquals(1600, GameCaptureAudio.sampleIndex(1, 30));
        assertEquals(48_000, GameCaptureAudio.sampleIndex(30, 30));
        assertEquals(48_000, GameCaptureAudio.sampleIndex(29, 29));
        assertEquals(48_000_000, GameCaptureAudio.sampleIndex(59_000, 59));
    }

    @Test
    void aLoopbackContextAsksForTheRecordingsFormatAndKeepsTheGamesAttributes() {
        // Library.createAttributes's output: output limiter on (6554 = ALC_OUTPUT_LIMITER_SOFT), zero-terminated.
        IntBuffer game = IntBuffer.wrap(new int[] {6554, 1, 0});
        IntBuffer memory = IntBuffer.allocate(GameCaptureAudio.loopbackAttributeCapacity(game));

        IntBuffer attributes = GameCaptureAudio.loopbackAttributes(game, memory);

        int[] values = new int[attributes.remaining()];
        attributes.get(values);
        // ALC_FORMAT_CHANNELS_SOFT stereo, ALC_FORMAT_TYPE_SOFT short, ALC_FREQUENCY 48 kHz.
        assertArrayEquals(new int[] {0x1990, 0x1501, 0x1991, 0x1402, 0x1007, 48_000, 6554, 1, 0}, values);
    }

    @Test
    void soundPipeSkipsFramesBeforeCaptureStartAndPadsGapsWithSilence() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        GameCaptureAudio.PipeState state = new GameCaptureAudio.PipeState();
        GameCaptureAudio.SoundPipe pipe = new GameCaptureAudio.SoundPipe(4, 4, () -> out, state, true);

        ByteBuffer first = ByteBuffer.allocateDirect(4 * GameCaptureAudio.BYTES_PER_FRAME);
        for (int i = 0; i < 4 * GameCaptureAudio.BYTES_PER_FRAME; i++) {
            first.put(i, (byte) (i + 1));
        }
        // Frames -2 and -1 lie before sample 0 and are skipped; frames 0 and 1 are written.
        pipe.enqueue(first, 4, -2);

        ByteBuffer second = ByteBuffer.allocateDirect(2 * GameCaptureAudio.BYTES_PER_FRAME);
        for (int i = 0; i < 2 * GameCaptureAudio.BYTES_PER_FRAME; i++) {
            second.put(i, (byte) (100 + i));
        }
        // Frames 2..4 are missing, so 3 silent frames are written before frames 5 and 6.
        pipe.enqueue(second, 2, 5);

        assertTrue(pipe.finish(1_000L));
        assertEquals(7L, state.writtenFrames);
        assertEquals(3L, state.silentFrames);
        assertEquals(0L, state.droppedFrames);
        byte[] written = out.toByteArray();
        assertEquals(7 * GameCaptureAudio.BYTES_PER_FRAME, written.length);
        // Frame 0 starts at byte 8 of the first buffer (value 9).
        assertEquals(9, written[0]);
        // Silent gap covers bytes 8..19.
        for (int i = 2 * GameCaptureAudio.BYTES_PER_FRAME; i < 5 * GameCaptureAudio.BYTES_PER_FRAME; i++) {
            assertEquals(0, written[i]);
        }
        // Frame 5 starts with value 100.
        assertEquals(100, written[5 * GameCaptureAudio.BYTES_PER_FRAME]);
    }

    @Test
    void soundPipeNeverBlocksTheRendererWhenTheWriterStallsAndRestoresClockAfterDrop() throws InterruptedException {
        CountDownLatch inWrite = new CountDownLatch(1);
        CountDownLatch releaseWrite = new CountDownLatch(1);
        CountDownLatch drainedInitial = new CountDownLatch(1);
        ByteArrayOutputStream written = new ByteArrayOutputStream();
        OutputStream blocking = new OutputStream() {
            private boolean blockedOnce;

            @Override
            public void write(int b) {
                written.write(b);
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                if (!blockedOnce) {
                    blockedOnce = true;
                    inWrite.countDown();
                    try {
                        if (!releaseWrite.await(5, TimeUnit.SECONDS)) {
                            throw new IOException("test timed out waiting to release write");
                        }
                    } catch (InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        throw new IOException(exception);
                    }
                }
                written.write(b, off, len);
                if (written.size() >= 12 * GameCaptureAudio.BYTES_PER_FRAME) {
                    drainedInitial.countDown();
                }
            }
        };
        GameCaptureAudio.PipeState state = new GameCaptureAudio.PipeState();
        GameCaptureAudio.SoundPipe pipe = new GameCaptureAudio.SoundPipe(2, 4, () -> blocking, state, true);
        ByteBuffer chunk = ByteBuffer.allocateDirect(4 * GameCaptureAudio.BYTES_PER_FRAME);
        for (int i = 0; i < 4 * GameCaptureAudio.BYTES_PER_FRAME; i++) {
            chunk.put(i, (byte) 11);
        }

        pipe.enqueue(chunk, 4, 0);
        assertTrue(inWrite.await(2, TimeUnit.SECONDS));
        // Queue capacity is 2: these two chunks fill the queue while the writer is blocked in chunk 0.
        pipe.enqueue(chunk, 4, 4);
        pipe.enqueue(chunk, 4, 8);
        // This chunk overflows and must be dropped without blocking.
        pipe.enqueue(chunk, 4, 12);
        assertEquals(4L, state.droppedFrames);

        releaseWrite.countDown();
        assertTrue(drainedInitial.await(2, TimeUnit.SECONDS));

        // Enqueue a later chunk after the drop: frames 12..15 must be padded with silence so frame 16 stays aligned.
        ByteBuffer afterDrop = ByteBuffer.allocateDirect(4 * GameCaptureAudio.BYTES_PER_FRAME);
        for (int i = 0; i < 4 * GameCaptureAudio.BYTES_PER_FRAME; i++) {
            afterDrop.put(i, (byte) 77);
        }
        pipe.enqueue(afterDrop, 4, 16);

        assertTrue(pipe.finish(1_000L));
        assertEquals(4L, state.droppedFrames);
        assertEquals(4L, state.silentFrames);
        assertEquals(20L, state.writtenFrames);
        byte[] bytes = written.toByteArray();
        assertEquals(20 * GameCaptureAudio.BYTES_PER_FRAME, bytes.length);
        for (int i = 12 * GameCaptureAudio.BYTES_PER_FRAME; i < 16 * GameCaptureAudio.BYTES_PER_FRAME; i++) {
            assertEquals(0, bytes[i]);
        }
        assertEquals(77, bytes[16 * GameCaptureAudio.BYTES_PER_FRAME]);
    }

    @Test
    void aSecondSoundPipeReusesPipeStateAcrossADeviceReload() {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        AtomicInteger opens = new AtomicInteger();
        GameCaptureAudio.IStreamOpener opener = () -> {
            opens.incrementAndGet();
            return out;
        };
        GameCaptureAudio.PipeState state = new GameCaptureAudio.PipeState();

        GameCaptureAudio.SoundPipe firstDevice = new GameCaptureAudio.SoundPipe(4, 4, opener, state, true);
        ByteBuffer first = ByteBuffer.allocateDirect(4 * GameCaptureAudio.BYTES_PER_FRAME);
        for (int i = 0; i < 4 * GameCaptureAudio.BYTES_PER_FRAME; i++) {
            first.put(i, (byte) 21);
        }
        firstDevice.enqueue(first, 4, 0);
        assertTrue(firstDevice.finish(1_000L));
        assertEquals(1, opens.get());
        assertEquals(4L, state.writtenFrames);

        GameCaptureAudio.SoundPipe reloadedDevice = new GameCaptureAudio.SoundPipe(4, 4, opener, state, true);
        ByteBuffer second = ByteBuffer.allocateDirect(4 * GameCaptureAudio.BYTES_PER_FRAME);
        for (int i = 0; i < 4 * GameCaptureAudio.BYTES_PER_FRAME; i++) {
            second.put(i, (byte) 42);
        }
        // Frames 4..5 are a 2-frame reload gap; the reused PipeState pads them with silence without reopening.
        reloadedDevice.enqueue(second, 4, 6);
        assertTrue(reloadedDevice.finish(1_000L));

        assertEquals(1, opens.get());
        assertEquals(10L, state.writtenFrames);
        assertEquals(2L, state.silentFrames);
        assertEquals(0L, state.droppedFrames);
        byte[] bytes = out.toByteArray();
        assertEquals(10 * GameCaptureAudio.BYTES_PER_FRAME, bytes.length);
        assertEquals(21, bytes[0]);
        for (int i = 4 * GameCaptureAudio.BYTES_PER_FRAME; i < 6 * GameCaptureAudio.BYTES_PER_FRAME; i++) {
            assertEquals(0, bytes[i]);
        }
        assertEquals(42, bytes[6 * GameCaptureAudio.BYTES_PER_FRAME]);
    }

    @Test
    void enqueueSplitsBatchesLargerThanAChunkAndCountsPartialMidBatchDrops() throws IOException {
        ByteBuffer batch = ByteBuffer.allocateDirect(10 * GameCaptureAudio.BYTES_PER_FRAME);
        for (int i = 0; i < 10 * GameCaptureAudio.BYTES_PER_FRAME; i++) {
            batch.put(i, (byte) (i + 1));
        }

        ByteArrayOutputStream fullOut = new ByteArrayOutputStream();
        GameCaptureAudio.PipeState fullState = new GameCaptureAudio.PipeState();
        GameCaptureAudio.SoundPipe fullPipe = new GameCaptureAudio.SoundPipe(4, 4, () -> fullOut, fullState, false);
        fullPipe.enqueue(batch, 10, 0);
        assertEquals(0L, fullState.droppedFrames);
        while (fullPipe.drainOne()) {
            // Drain all split chunks (4 + 4 + 2 frames).
        }
        assertEquals(10L, fullState.writtenFrames);
        byte[] fullBytes = fullOut.toByteArray();
        assertEquals(10 * GameCaptureAudio.BYTES_PER_FRAME, fullBytes.length);
        for (int i = 0; i < fullBytes.length; i++) {
            assertEquals((byte) (i + 1), fullBytes[i]);
        }

        ByteArrayOutputStream partialOut = new ByteArrayOutputStream();
        GameCaptureAudio.PipeState partialState = new GameCaptureAudio.PipeState();
        // Queue capacity 2 of 4-frame chunks holds 8 frames; the final 2 frames of a 10-frame batch drop mid-batch.
        GameCaptureAudio.SoundPipe partialPipe = new GameCaptureAudio.SoundPipe(2, 4, () -> partialOut, partialState, false);
        partialPipe.enqueue(batch, 10, 0);
        assertEquals(2L, partialState.droppedFrames);
        while (partialPipe.drainOne()) {
            // Drain the 2 chunks that fit before the mid-batch overflow.
        }
        assertEquals(8L, partialState.writtenFrames);
        byte[] partialBytes = partialOut.toByteArray();
        assertEquals(8 * GameCaptureAudio.BYTES_PER_FRAME, partialBytes.length);
        for (int i = 0; i < partialBytes.length; i++) {
            assertEquals((byte) (i + 1), partialBytes[i]);
        }
    }

    @Test
    void finishReturnsFalseWhileTheWriterIsBlocked() throws InterruptedException {
        CountDownLatch inWrite = new CountDownLatch(1);
        CountDownLatch releaseWrite = new CountDownLatch(1);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        OutputStream blocking = new OutputStream() {
            @Override
            public void write(int b) {
                out.write(b);
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                inWrite.countDown();
                try {
                    if (!releaseWrite.await(5, TimeUnit.SECONDS)) {
                        throw new IOException("test timed out waiting to release write");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IOException(exception);
                }
                out.write(b, off, len);
            }
        };
        GameCaptureAudio.PipeState state = new GameCaptureAudio.PipeState();
        GameCaptureAudio.SoundPipe pipe = new GameCaptureAudio.SoundPipe(2, 4, () -> blocking, state, true);
        ByteBuffer chunk = ByteBuffer.allocateDirect(4 * GameCaptureAudio.BYTES_PER_FRAME);

        pipe.enqueue(chunk, 4, 0);
        assertTrue(inWrite.await(2, TimeUnit.SECONDS));
        assertFalse(pipe.finish(50L));

        releaseWrite.countDown();
        assertTrue(pipe.finish(1_000L));
        assertEquals(4L, state.writtenFrames);
    }

    @Test
    void soundSessionRecoversAfterATransientWriterFinishTimeoutOnReload()
            throws ReflectiveOperationException, InterruptedException {
        final Field pipeField = audioField("pipe");
        final Field deviceField = audioField("device");
        final Field bufferField = audioField("buffer");
        final GameCaptureAudio.PipeState state =
                (GameCaptureAudio.PipeState) audioField("PIPE_STATE").get(null);
        assertNull(pipeField.get(null));
        assertNull(bufferField.get(null));
        assertEquals(0L, deviceField.getLong(null));
        final OutputStream previousOut = state.out;
        final long previousWritten = state.writtenFrames;
        final long previousSilent = state.silentFrames;
        final long previousDropped = state.droppedFrames;
        final boolean previousClosed = state.pipeClosed;
        final CountDownLatch inWrite = new CountDownLatch(1);
        final CountDownLatch releaseWrite = new CountDownLatch(1);
        final ByteArrayOutputStream out = new ByteArrayOutputStream();
        final OutputStream blocking = new OutputStream() {
            private boolean blockedOnce;

            @Override
            public void write(final int value) {
                out.write(value);
            }

            @Override
            public void write(final byte[] bytes, final int offset, final int length)
                    throws IOException {
                if (!this.blockedOnce) {
                    this.blockedOnce = true;
                    inWrite.countDown();
                    try {
                        if (!releaseWrite.await(RELOAD_WAIT_SECONDS, TimeUnit.SECONDS)) {
                            throw new IOException("test timed out waiting to release reload write");
                        }
                    } catch (final InterruptedException exception) {
                        Thread.currentThread().interrupt();
                        throw new IOException(exception);
                    }
                }
                out.write(bytes, offset, length);
            }
        };
        final ByteBuffer first =
                ByteBuffer.allocateDirect(RELOAD_CHUNK_FRAMES * GameCaptureAudio.BYTES_PER_FRAME);
        final ByteBuffer second =
                ByteBuffer.allocateDirect(RELOAD_CHUNK_FRAMES * GameCaptureAudio.BYTES_PER_FRAME);
        final byte firstValue = 11;
        final byte secondValue = 55;
        for (int index = 0; index < first.capacity(); index++) {
            first.put(index, firstValue);
            second.put(index, secondValue);
        }
        final long firstDevice = 1L;
        final long secondDevice = 2L;
        final String diagnostic = "The recording sound writer did not stop.";
        state.out = blocking;
        state.writtenFrames = 0L;
        state.silentFrames = 0L;
        state.droppedFrames = 0L;
        state.pipeClosed = false;
        final SoundEngineExecutor executor = new SoundEngineExecutor();
        try {
            GameCaptureAudio.setExecutor(executor);
            GameCaptureAudio.deviceClosing();
            // Only enqueue PCM directly: these dummy handles must never reach native rendering.
            GameCaptureAudio.deviceOpened(firstDevice);
            final GameCaptureAudio.SoundPipe firstPipe =
                    (GameCaptureAudio.SoundPipe) pipeField.get(null);
            final ByteBuffer firstBuffer = (ByteBuffer) bufferField.get(null);
            firstBuffer.put(0, firstValue);
            firstPipe.enqueue(first, RELOAD_CHUNK_FRAMES, 0L);
            assertTrue(inWrite.await(RELOAD_WAIT_SECONDS, TimeUnit.SECONDS));

            final IllegalStateException closeFailure =
                    assertThrows(IllegalStateException.class, GameCaptureAudio::deviceClosing);
            assertEquals(diagnostic, closeFailure.getMessage());
            assertSame(firstPipe, pipeField.get(null));
            assertSame(firstBuffer, bufferField.get(null));
            assertEquals(firstDevice, deviceField.getLong(null));
            assertEquals(firstValue, firstBuffer.get(0));
            assertFalse(firstPipe.isPipeClosed());
            assertEquals(0L, state.writtenFrames);

            final IllegalStateException reopenFailure = assertThrows(
                    IllegalStateException.class, () -> GameCaptureAudio.deviceOpened(secondDevice));
            assertEquals(diagnostic, reopenFailure.getMessage());
            assertSame(firstPipe, pipeField.get(null));
            assertSame(firstBuffer, bufferField.get(null));
            assertEquals(firstDevice, deviceField.getLong(null));
            assertEquals(firstValue, firstBuffer.get(0));
            assertSame(blocking, state.out);
            assertFalse(state.pipeClosed);

            releaseWrite.countDown();
            assertTrue(firstPipe.finish(RELOAD_FINISH_MS));
            GameCaptureAudio.deviceClosing();
            assertNull(pipeField.get(null));
            assertNull(bufferField.get(null));
            assertEquals(0L, deviceField.getLong(null));
            assertEquals(RELOAD_CHUNK_FRAMES, state.writtenFrames);
            final IllegalStateException unavailableDevice = assertThrows(
                    IllegalStateException.class, () -> GameCaptureAudio.renderFrame(0L, 1));
            assertEquals("The recording sound device is unavailable.", unavailableDevice.getMessage());

            GameCaptureAudio.deviceOpened(secondDevice);
            final GameCaptureAudio.SoundPipe secondPipe =
                    (GameCaptureAudio.SoundPipe) pipeField.get(null);
            assertNotSame(firstPipe, secondPipe);
            assertNotSame(firstBuffer, bufferField.get(null));
            assertEquals(secondDevice, deviceField.getLong(null));
            secondPipe.enqueue(second, RELOAD_CHUNK_FRAMES, RELOAD_CHUNK_FRAMES);
            GameCaptureAudio.deviceClosing();
            final byte[] expected = new byte[first.capacity() + second.capacity()];
            first.get(0, expected, 0, first.capacity());
            second.get(0, expected, first.capacity(), second.capacity());
            assertArrayEquals(expected, out.toByteArray());
            assertEquals(2L * RELOAD_CHUNK_FRAMES, state.writtenFrames);
            assertEquals(0L, state.silentFrames);
            assertEquals(0L, state.droppedFrames);
            assertFalse(state.pipeClosed);
            assertSame(blocking, state.out);
            assertNull(pipeField.get(null));
            assertNull(bufferField.get(null));
            assertEquals(0L, deviceField.getLong(null));
        } finally {
            releaseWrite.countDown();
            try {
                GameCaptureAudio.deviceClosing();
            } finally {
                state.out = previousOut;
                state.writtenFrames = previousWritten;
                state.silentFrames = previousSilent;
                state.droppedFrames = previousDropped;
                state.pipeClosed = previousClosed;
                executor.shutDown();
                GameCaptureAudio.setExecutor(null);
            }
        }
    }

    private static Field audioField(final String name) throws NoSuchFieldException {
        final Field field = GameCaptureAudio.class.getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }


    @Test
    void sourceStartsAccumulateAndDrainOncePerRenderBatch() {
        GameCaptureAudio.SourceStarts starts = new GameCaptureAudio.SourceStarts();
        assertEquals(0, starts.drain());
        starts.started();
        starts.started();
        assertEquals(2, starts.drain());
        assertEquals(0, starts.drain());
        starts.started();
        assertEquals(1, starts.drain());
        assertEquals(0, starts.drain());
    }

    @Test
    void longRenderBatchesIgnoresPreCaptureBatchesAndCapsTheLog() {
        GameCaptureAudio.LongRenderBatches log = new GameCaptureAudio.LongRenderBatches(
                GameCaptureAudio.LONG_RENDER_BATCH_FLOOR_FRAMES, 2);

        // Wholly before sample 0 (offset + first + count <= 0): ignored for both max and the log.
        log.record(-5_000L, 4_800, 9);
        // Normal short render and exact 40 ms boundary (1920 frames): raise max only, never consume log slots.
        log.record(0L, 240, 1);
        log.record(5_000L, GameCaptureAudio.LONG_RENDER_BATCH_FLOOR_FRAMES, 0);
        // Straddles sample 0 (firstIndex + count > 0) and exceeds 40 ms: logged.
        log.record(-100L, 2_400, 2);
        // Strictly over 40 ms (1921 frames = 40.021 ms): logged in slot 2.
        log.record(10_000L, GameCaptureAudio.LONG_RENDER_BATCH_FLOOR_FRAMES + 1, 0);
        // Third over-limit batch exceeds the 2-entry cap: counted in omitted and still updates overall max.
        log.record(20_000L, 3_000, 3);

        Properties evidence = new Properties();
        log.describe(evidence);
        assertEquals("62.500", evidence.getProperty("gameSoundMaxRenderBatchMs"));
        assertEquals("-100:2400:2 10000:1921:0", evidence.getProperty("gameSoundLongRenderBatches"));
        assertEquals("1", evidence.getProperty("gameSoundLongRenderBatchesOmitted"));
    }

    @Test
    void subLimitRenderBatchesDoNotFillTheLogAfterAPreWorldStall() {
        GameCaptureAudio.LongRenderBatches log = new GameCaptureAudio.LongRenderBatches(
                GameCaptureAudio.LONG_RENDER_BATCH_FLOOR_FRAMES,
                GameCaptureAudio.LONG_RENDER_BATCH_LOG_LIMIT);

        // One 50 ms pre-world stall followed by 80 harmless 25 ms and 39 ms wakeups: none of the sub-limit
        // batches enter the 64-entry log, so omitted stays 0 and the cleared pre-world stall cannot false-fail.
        log.record(10_000L, 2_400, 1);
        for (int i = 0; i < 40; i++) {
            log.record(400_000L + i * 4_800L, 1_200, 0);
            log.record(600_000L + i * 4_800L, 1_872, 0);
        }

        Properties evidence = new Properties();
        log.describe(evidence);
        assertEquals("50.000", evidence.getProperty("gameSoundMaxRenderBatchMs"));
        assertEquals("10000:2400:1", evidence.getProperty("gameSoundLongRenderBatches"));
        assertEquals("0", evidence.getProperty("gameSoundLongRenderBatchesOmitted"));
    }

    @Test
    void soundPipeStopsWritingWhenThePipeCloses() throws InterruptedException {
        CountDownLatch inWrite = new CountDownLatch(1);
        CountDownLatch releaseFail = new CountDownLatch(1);
        CountDownLatch inCloseLog = new CountDownLatch(1);
        CountDownLatch enqueuedDuringCloseLog = new CountDownLatch(1);
        OutputStream failing = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("Broken pipe");
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                inWrite.countDown();
                try {
                    if (!releaseFail.await(5, TimeUnit.SECONDS)) {
                        throw new IOException("test timed out waiting to fail write");
                    }
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                    throw new IOException(exception);
                }
                throw new IOException() {
                    @Override
                    public String getMessage() {
                        // SoundPipe.runWriter logs exception.getMessage() in its catch block; pause here so the test
                        // enqueues against a full queue while the writer is closing and logging the pipe error.
                        inCloseLog.countDown();
                        try {
                            enqueuedDuringCloseLog.await(5, TimeUnit.SECONDS);
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                        }
                        return "Broken pipe";
                    }
                };
            }
        };
        GameCaptureAudio.PipeState state = new GameCaptureAudio.PipeState();
        GameCaptureAudio.SoundPipe pipe = new GameCaptureAudio.SoundPipe(1, 4, () -> failing, state, true);
        ByteBuffer chunk = ByteBuffer.allocateDirect(4 * GameCaptureAudio.BYTES_PER_FRAME);

        pipe.enqueue(chunk, 4, 0);
        assertTrue(inWrite.await(2, TimeUnit.SECONDS));
        // Fill the 1-slot queue while the writer is blocked in chunk 0 so the next enqueue would overflow if open.
        pipe.enqueue(chunk, 4, 4);

        releaseFail.countDown();
        boolean closedDuringLog = false;
        try {
            assertTrue(inCloseLog.await(2, TimeUnit.SECONDS));
            closedDuringLog = pipe.isPipeClosed();
            pipe.enqueue(chunk, 4, 8);
        } finally {
            enqueuedDuringCloseLog.countDown();
        }
        assertTrue(pipe.finish(1_000L));
        assertTrue(closedDuringLog);
        assertTrue(pipe.isPipeClosed());
        assertEquals(0L, state.droppedFrames);
        // Once closed, later enqueues do nothing and are not counted as queue drops.
        pipe.enqueue(chunk, 4, 12);
        assertEquals(0L, state.droppedFrames);
    }

    @Test
    void queuingAndDrainingSoundChunksReusesBuffersWithoutAllocating() {
        GameCaptureAudio.PipeState state = new GameCaptureAudio.PipeState();
        GameCaptureAudio.SoundPipe pipe = new GameCaptureAudio.SoundPipe(
                4, GameCaptureAudio.CHUNK_FRAMES, OutputStream::nullOutputStream, state, false);
        ByteBuffer source = ByteBuffer.allocateDirect(GameCaptureAudio.CHUNK_FRAMES * GameCaptureAudio.BYTES_PER_FRAME);
        long[] index = {0L};

        AllocationProbe.assertAllocatesNothing("queuing and draining a rendered sound chunk", () -> {
            pipe.enqueue(source, 240, index[0]);
            index[0] += 240;
            try {
                pipe.drainOne();
            } catch (IOException exception) {
                throw new AssertionError(exception);
            }
        });
        assertFalse(pipe.isPipeClosed());
        assertEquals(0L, state.droppedFrames);
    }

    @Test
    void renderBatchMsConvertsFramesAtFortyEightKilohertz() {
        assertEquals(5.0, GameCaptureAudio.renderBatchMs(240), 1e-6);
        assertEquals(40.0, GameCaptureAudio.renderBatchMs(1920), 1e-6);
    }
}
