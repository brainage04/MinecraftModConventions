package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameCaptureVideoHandoffTest {
    private static final int POOL_EXTRA_FRAMES = 2;
    private static final int WARMUP_FRAMES = 100_000;
    private static final int MEASURED_FRAMES = 3_000;
    private static final int FORCED_WAIT_FRAMES = 500;
    private static final int ROUNDS = 5;
    private static final int TEST_FRAME_BYTES = 64;
    private static final int BACKPRESSURE_CAPACITY = 3;
    private static final int CAPTURE_FPS = 30;
    private static final int WAIT_WARMUP_CYCLES = 100;
    private static final int MEMORY_PROBE_WARMUP_READS = 16;
    private static final int FIFO_FRAMES = 25;
    private static final int FIFO_FRAME_BYTES = 16;
    private static final int FIRST_CAPTION_ID = 1_000;
    private static final int CAPTION_ID_STEP = 7;
    private static final long TEST_TIMEOUT_SECONDS = 5L;
    private static final long THREAD_JOIN_TIMEOUT_MS = 2_000L;
    private static final long SHORT_TIMEOUT_MS = 30L;
    private static final long PERIOD_NANOS = TimeUnit.SECONDS.toNanos(1L) / CAPTURE_FPS;

    @Test
    void videoHandoffAllocatesNothingInBurstPacedAndForcedWaitModes() throws Exception {
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assertTrue(threads.isThreadAllocatedMemorySupported());
        if (!threads.isThreadAllocatedMemoryEnabled()) {
            threads.setThreadAllocatedMemoryEnabled(true);
        }

        int poolCapacity = GameCapture.QUEUED_FRAMES + POOL_EXTRA_FRAMES;
        GameCapture.FrameRing spare = new GameCapture.FrameRing(poolCapacity);
        GameCapture.FrameRing frames = new GameCapture.FrameRing(GameCapture.QUEUED_FRAMES);
        for (int i = 0; i < poolCapacity; i++) {
            spare.add(frameOf(ByteBuffer.allocateDirect(TEST_FRAME_BYTES)));
        }

        AtomicLong writerThreadId = new AtomicLong(-1L);
        AtomicLong written = new AtomicLong();
        AtomicReference<Throwable> writerFailure = new AtomicReference<>();
        CountDownLatch writerStarted = new CountDownLatch(1);
        Runnable onSlotWritten = written::incrementAndGet;
        CountingChannel video = new CountingChannel(FileChannel.open(Path.of("/dev/null"), StandardOpenOption.WRITE));

        Thread writer = new Thread(() -> {
            writerThreadId.set(Thread.currentThread().threadId());
            writerStarted.countDown();
            try {
                GameCapture.writeFrames(frames, spare, video,
                        OutputStream.nullOutputStream(), PERIOD_NANOS, onSlotWritten);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Throwable failure) {
                writerFailure.set(failure);
            }
        }, "Test video writer");
        writer.setDaemon(true);
        writer.start();
        assertTrue(writerStarted.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));

        try {
            long sent = 0;
            for (int i = 0; i < WARMUP_FRAMES; i++) {
                GameCapture.Frame frame = spare.poll(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                assertNotNull(frame);
                frame.captionId = i;
                frame.pixels.rewind();
                assertTrue(frames.offer(frame, TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
                sent++;
                awaitWritten(written, sent);
            }
            awaitWritten(written, sent);
            awaitSpare(spare, poolCapacity);

            for (int i = 0; i < WAIT_WARMUP_CYCLES; i++) {
                awaitTimedWaiting(writer);
                GameCapture.Frame frame = spare.poll(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                assertNotNull(frame);
                frame.captionId = i;
                frame.pixels.rewind();
                assertTrue(frames.offer(frame, TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
                sent++;
                awaitWritten(written, sent);
            }

            long producerId = Thread.currentThread().threadId();
            long writerId = writerThreadId.get();
            assertTrue(writerId > 0 && writerId != producerId);
            for (int i = 0; i < MEMORY_PROBE_WARMUP_READS; i++) {
                threads.getThreadAllocatedBytes(producerId);
                threads.getThreadAllocatedBytes(writerId);
            }

            long[] burstProd = new long[ROUNDS];
            long[] burstWriter = new long[ROUNDS];
            for (int r = 0; r < ROUNDS; r++) {
                long p1 = threads.getThreadAllocatedBytes(producerId);
                long p2 = threads.getThreadAllocatedBytes(producerId);
                long pBefore = threads.getThreadAllocatedBytes(producerId);
                long wBefore = threads.getThreadAllocatedBytes(writerId);
                for (int i = 0; i < MEASURED_FRAMES; i++) {
                    GameCapture.Frame frame = spare.poll(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                    frame.captionId = i;
                    frame.pixels.rewind();
                    frames.offer(frame, TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                    sent++;
                }
                awaitWritten(written, sent);
                awaitSpare(spare, poolCapacity);
                long wAfter = threads.getThreadAllocatedBytes(writerId);
                long pAfter = threads.getThreadAllocatedBytes(producerId);
                burstProd[r] = pAfter - pBefore - (p2 - p1);
                burstWriter[r] = wAfter - wBefore;
            }
            long minBurstProd = Arrays.stream(burstProd).min().orElseThrow();
            long minBurstWriter = Arrays.stream(burstWriter).min().orElseThrow();
            System.out.printf(
                    "[AFTER_VIDEO_BURST] frames=%d producerRounds=%s writerRounds=%s minProducerBytes=%.2f/frame minWriterBytes=%.2f/frame totalMinBytes=%.2f/frame%n",
                    MEASURED_FRAMES, Arrays.toString(burstProd), Arrays.toString(burstWriter),
                    minBurstProd / (double) MEASURED_FRAMES, minBurstWriter / (double) MEASURED_FRAMES,
                    (minBurstProd + minBurstWriter) / (double) MEASURED_FRAMES);

            long[] pacedProd = new long[ROUNDS];
            long[] pacedWriter = new long[ROUNDS];
            for (int r = 0; r < ROUNDS; r++) {
                long p1 = threads.getThreadAllocatedBytes(producerId);
                long p2 = threads.getThreadAllocatedBytes(producerId);
                long pBefore = threads.getThreadAllocatedBytes(producerId);
                long wBefore = threads.getThreadAllocatedBytes(writerId);
                for (int i = 0; i < MEASURED_FRAMES; i++) {
                    GameCapture.Frame frame = spare.poll(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                    frame.captionId = i;
                    frame.pixels.rewind();
                    frames.offer(frame, TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                    sent++;
                    awaitWritten(written, sent);
                }
                long wAfter = threads.getThreadAllocatedBytes(writerId);
                long pAfter = threads.getThreadAllocatedBytes(producerId);
                pacedProd[r] = pAfter - pBefore - (p2 - p1);
                pacedWriter[r] = wAfter - wBefore;
            }
            long minPacedProd = Arrays.stream(pacedProd).min().orElseThrow();
            long minPacedWriter = Arrays.stream(pacedWriter).min().orElseThrow();
            System.out.printf(
                    "[AFTER_VIDEO_PACED] frames=%d producerRounds=%s writerRounds=%s minProducerBytes=%.2f/frame minWriterBytes=%.2f/frame totalMinBytes=%.2f/frame%n",
                    MEASURED_FRAMES, Arrays.toString(pacedProd), Arrays.toString(pacedWriter),
                    minPacedProd / (double) MEASURED_FRAMES, minPacedWriter / (double) MEASURED_FRAMES,
                    (minPacedProd + minPacedWriter) / (double) MEASURED_FRAMES);

            long[] waitProd = new long[ROUNDS];
            long[] waitWriter = new long[ROUNDS];
            for (int r = 0; r < ROUNDS; r++) {
                awaitTimedWaiting(writer);
                long p1 = threads.getThreadAllocatedBytes(producerId);
                long p2 = threads.getThreadAllocatedBytes(producerId);
                long pBefore = threads.getThreadAllocatedBytes(producerId);
                long wBefore = threads.getThreadAllocatedBytes(writerId);
                for (int i = 0; i < FORCED_WAIT_FRAMES; i++) {
                    awaitTimedWaiting(writer);
                    GameCapture.Frame frame = spare.poll(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                    frame.captionId = i;
                    frame.pixels.rewind();
                    frames.offer(frame, TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                    sent++;
                    awaitWritten(written, sent);
                }
                awaitTimedWaiting(writer);
                long wAfter = threads.getThreadAllocatedBytes(writerId);
                long pAfter = threads.getThreadAllocatedBytes(producerId);
                waitProd[r] = pAfter - pBefore - (p2 - p1);
                waitWriter[r] = wAfter - wBefore;
            }
            long minWaitProd = Arrays.stream(waitProd).min().orElseThrow();
            long minWaitWriter = Arrays.stream(waitWriter).min().orElseThrow();
            System.out.printf(
                    "[AFTER_VIDEO_FORCED_WAIT] frames=%d producerRounds=%s writerRounds=%s minProducerBytes=%.2f/frame minWriterBytes=%.2f/frame totalMinBytes=%.2f/frame%n",
                    FORCED_WAIT_FRAMES, Arrays.toString(waitProd), Arrays.toString(waitWriter),
                    minWaitProd / (double) FORCED_WAIT_FRAMES, minWaitWriter / (double) FORCED_WAIT_FRAMES,
                    (minWaitProd + minWaitWriter) / (double) FORCED_WAIT_FRAMES);

            assertNull(writerFailure.get(), () -> "writer failed: " + writerFailure.get());
            assertEquals(sent * TEST_FRAME_BYTES, video.bytes, "every measured picture was written whole");
            assertArrayEquals(new long[ROUNDS], burstProd, "burst producer bytes");
            assertArrayEquals(new long[ROUNDS], burstWriter, "burst writer bytes");
            assertArrayEquals(new long[ROUNDS], pacedProd, "paced producer bytes");
            assertArrayEquals(new long[ROUNDS], pacedWriter, "paced writer bytes");
            assertArrayEquals(new long[ROUNDS], waitProd, "forced-wait producer bytes");
            assertArrayEquals(new long[ROUNDS], waitWriter, "forced-wait writer bytes");
        } finally {
            writer.interrupt();
            writer.join(THREAD_JOIN_TIMEOUT_MS);
            video.close();
        }
    }

    @Test
    void videoHandoffPreservesFifoOrderCaptionsAndReusesPooledFrames() throws Exception {
        int poolCapacity = GameCapture.QUEUED_FRAMES + POOL_EXTRA_FRAMES;
        GameCapture.FrameRing spare = new GameCapture.FrameRing(poolCapacity);
        GameCapture.FrameRing frames = new GameCapture.FrameRing(GameCapture.QUEUED_FRAMES);
        Set<GameCapture.Frame> pooled = Collections.newSetFromMap(new IdentityHashMap<>());
        int frameBytes = FIFO_FRAME_BYTES;
        for (int i = 0; i < poolCapacity; i++) {
            GameCapture.Frame entry = frameOf(frameBytes);
            pooled.add(entry);
            spare.add(entry);
        }

        ByteArrayOutputStream videoOut = new ByteArrayOutputStream();
        ByteArrayOutputStream captionOut = new ByteArrayOutputStream();
        AtomicInteger writtenSlots = new AtomicInteger();
        AtomicReference<Throwable> writerFailure = new AtomicReference<>();
        int totalFrames = FIFO_FRAMES;
        CountDownLatch allWritten = new CountDownLatch(totalFrames);

        Thread writer = new Thread(() -> {
            try {
                GameCapture.writeFrames(frames, spare, Channels.newChannel(videoOut), captionOut, PERIOD_NANOS, () -> {
                    writtenSlots.incrementAndGet();
                    allWritten.countDown();
                });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Throwable failure) {
                writerFailure.set(failure);
            }
        }, "Test FIFO writer");
        writer.setDaemon(true);
        writer.start();

        try {
            for (int index = 0; index < totalFrames; index++) {
                GameCapture.Frame frame = spare.poll(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                assertNotNull(frame);
                assertTrue(pooled.contains(frame), "expected pooled Frame instance");
                Arrays.fill(frame.pixels.array(), (byte) (index + 1));
                frame.pixels.put(0, (byte) index).rewind();
                frame.captionId = FIRST_CAPTION_ID + index * CAPTION_ID_STEP;
                assertTrue(frames.offer(frame, TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            }
            assertTrue(allWritten.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            awaitSpare(spare, poolCapacity);
        } finally {
            writer.interrupt();
            writer.join(THREAD_JOIN_TIMEOUT_MS);
        }

        assertNull(writerFailure.get(), () -> "writer failed: " + writerFailure.get());
        assertEquals(totalFrames, writtenSlots.get());
        assertEquals(0, frames.size());
        assertEquals(poolCapacity, spare.size());

        byte[] video = videoOut.toByteArray();
        assertEquals(totalFrames * frameBytes, video.length);
        ByteBuffer captions = ByteBuffer.wrap(captionOut.toByteArray()).order(ByteOrder.LITTLE_ENDIAN);
        assertEquals(totalFrames * Integer.BYTES, captions.remaining());
        for (int index = 0; index < totalFrames; index++) {
            byte[] expected = new byte[frameBytes];
            Arrays.fill(expected, (byte) (index + 1));
            expected[0] = (byte) index;
            byte[] actual = Arrays.copyOfRange(video, index * frameBytes, (index + 1) * frameBytes);
            assertArrayEquals(expected, actual, "payload mismatch at slot " + index);
            assertEquals(FIRST_CAPTION_ID + index * CAPTION_ID_STEP, captions.getInt(), "caption mismatch at slot " + index);
        }
    }

    @Test
    void frameRingEnforcesBoundedCapacityTimeoutsBackpressureAndInterrupts() throws Exception {
        GameCapture.FrameRing ring = new GameCapture.FrameRing(BACKPRESSURE_CAPACITY);

        assertNull(ring.poll(0L, TimeUnit.NANOSECONDS));
        assertNull(ring.poll());
        long emptyStart = System.nanoTime();
        assertNull(ring.poll(SHORT_TIMEOUT_MS, TimeUnit.MILLISECONDS));
        long emptyElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - emptyStart);
        assertTrue(emptyElapsedMs >= SHORT_TIMEOUT_MS / 2, "poll returned too early without waiting: " + emptyElapsedMs + " ms");

        GameCapture.Frame f0 = frameOf(TEST_FRAME_BYTES);
        GameCapture.Frame f1 = frameOf(TEST_FRAME_BYTES);
        GameCapture.Frame f2 = frameOf(TEST_FRAME_BYTES);
        GameCapture.Frame f3 = frameOf(TEST_FRAME_BYTES);
        ring.add(f0);
        ring.add(f1);
        ring.add(f2);
        assertThrows(IllegalStateException.class, () -> ring.add(f3));
        assertFalse(ring.offer(f3, 0L, TimeUnit.NANOSECONDS));

        long fullStart = System.nanoTime();
        assertFalse(ring.offer(f3, SHORT_TIMEOUT_MS, TimeUnit.MILLISECONDS));
        long fullElapsedMs = TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - fullStart);
        assertTrue(fullElapsedMs >= SHORT_TIMEOUT_MS / 2, "offer returned too early without waiting: " + fullElapsedMs + " ms");

        AtomicBoolean offered = new AtomicBoolean();
        CountDownLatch offerStarted = new CountDownLatch(1);
        Thread producer = new Thread(() -> {
            offerStarted.countDown();
            try {
                offered.set(ring.offer(f3, TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "Test backpressure producer");
        producer.start();
        assertTrue(offerStarted.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        awaitTimedWaiting(producer);

        assertSame(f0, ring.poll(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        producer.join(THREAD_JOIN_TIMEOUT_MS);
        assertFalse(producer.isAlive());
        assertTrue(offered.get());
        assertSame(f1, ring.poll(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertSame(f2, ring.poll(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertSame(f3, ring.poll(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        assertEquals(0, ring.size());

        AtomicBoolean pollInterrupted = new AtomicBoolean();
        CountDownLatch pollStarted = new CountDownLatch(1);
        Thread waiter = new Thread(() -> {
            pollStarted.countDown();
            try {
                ring.poll(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                pollInterrupted.set(true);
            }
        }, "Test interrupted waiter");
        waiter.start();
        assertTrue(pollStarted.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        awaitTimedWaiting(waiter);
        waiter.interrupt();
        waiter.join(THREAD_JOIN_TIMEOUT_MS);
        assertFalse(waiter.isAlive());
        assertTrue(pollInterrupted.get());

        try {
            Thread.currentThread().interrupt();
            assertThrows(InterruptedException.class, () -> ring.offer(f0, 0L, TimeUnit.NANOSECONDS));
            assertFalse(Thread.currentThread().isInterrupted());
            Thread.currentThread().interrupt();
            assertThrows(InterruptedException.class, () -> ring.poll(0L, TimeUnit.NANOSECONDS));
            assertFalse(Thread.currentThread().isInterrupted());
        } finally {
            Thread.interrupted();
        }
    }

    @Test
    void writeFramesReturnsEntryToSpareWhenOutputFails() throws Exception {
        GameCapture.FrameRing spare = new GameCapture.FrameRing(1);
        GameCapture.FrameRing frames = new GameCapture.FrameRing(1);
        GameCapture.Frame entry = frameOf(TEST_FRAME_BYTES);
        frames.add(entry);

        OutputStream failing = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("Broken pipe");
            }

            @Override
            public void write(byte[] b, int off, int len) throws IOException {
                throw new IOException("Broken pipe");
            }
        };
        AtomicInteger written = new AtomicInteger();

        IOException thrown = assertThrows(IOException.class, () ->
                GameCapture.writeFrames(frames, spare, Channels.newChannel(failing), OutputStream.nullOutputStream(),
                        PERIOD_NANOS, written::incrementAndGet));
        assertEquals("Broken pipe", thrown.getMessage());
        assertEquals(0, written.get());
        assertEquals(0, frames.size());
        assertEquals(1, spare.size());
        assertSame(entry, spare.poll(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
    }

    @Test
    void everyBufferIsReleasedOnceAfterTheWriterStopsAndNoneWhileItMayStillReadIt() {
        GameCapture.FrameRing written = new GameCapture.FrameRing(GameCapture.QUEUED_FRAMES + 1);
        GameCapture.FrameRing frames = new GameCapture.FrameRing(GameCapture.QUEUED_FRAMES);
        for (int slot = 0; slot < GameCapture.QUEUED_FRAMES; slot++) {
            GameCapture.Frame frame = new GameCapture.Frame(slot);
            frame.pixels = ByteBuffer.allocate(TEST_FRAME_BYTES);
            frames.add(frame);
        }
        OutputStream closedPipe = new OutputStream() {
            @Override
            public void write(int b) throws IOException {
                throw new IOException("Broken pipe");
            }
        };
        assertThrows(IOException.class, () -> GameCapture.writeFrames(frames, written, Channels.newChannel(closedPipe),
                OutputStream.nullOutputStream(), PERIOD_NANOS, () -> {}));

        List<Integer> released = new ArrayList<>();
        GameCapture.releaseWritten(written, frames, false, released::add);
        assertEquals(List.of(0), released, "a running writer may still read the queued pictures");
        GameCapture.releaseWritten(written, frames, true, released::add);
        GameCapture.releaseWritten(written, frames, true, released::add);
        assertEquals(List.of(0, 1, 2), released);
    }

    /** A recording failed on 24 December 2026: the game waited 10 seconds to hand a picture to a writer that had stopped. */
    @Test
    void aStoppingWriterFreesTheGameThatWaitsWithAPicture() throws Exception {
        GameCapture.FrameRing written = new GameCapture.FrameRing(GameCapture.QUEUED_FRAMES + 1);
        GameCapture.FrameRing frames = new GameCapture.FrameRing(GameCapture.QUEUED_FRAMES);
        for (int slot = 0; slot < GameCapture.QUEUED_FRAMES; slot++) {
            frames.add(new GameCapture.Frame(slot));
        }
        AtomicBoolean handedOver = new AtomicBoolean();
        Thread game = new Thread(() -> {
            try {
                handedOver.set(frames.offer(new GameCapture.Frame(GameCapture.QUEUED_FRAMES), TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }, "Test waiting game");
        game.start();
        awaitTimedWaiting(game);

        GameCapture.abandonQueue(frames, written);
        game.join(THREAD_JOIN_TIMEOUT_MS);
        assertTrue(handedOver.get());

        List<Integer> released = new ArrayList<>();
        GameCapture.releaseWritten(written, frames, true, released::add);
        assertEquals(List.of(0, 1, 2, 3), released);
    }

    private static GameCapture.Frame frameOf(int bytes) {
        return frameOf(ByteBuffer.allocate(bytes));
    }

    private static GameCapture.Frame frameOf(ByteBuffer pixels) {
        GameCapture.Frame frame = new GameCapture.Frame(0);
        frame.pixels = pixels;
        return frame;
    }

    /** The game's own kind of channel, so that what the JDK allocates for a write counts too. */
    private static final class CountingChannel implements WritableByteChannel {
        private final FileChannel target;
        private long bytes;

        private CountingChannel(FileChannel target) {
            this.target = target;
        }

        @Override
        public int write(ByteBuffer source) throws IOException {
            int written = this.target.write(source);
            this.bytes += written;
            return written;
        }

        @Override
        public boolean isOpen() {
            return this.target.isOpen();
        }

        @Override
        public void close() throws IOException {
            this.target.close();
        }
    }

    private static void awaitWritten(AtomicLong written, long expected) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TEST_TIMEOUT_SECONDS);
        while (written.get() < expected) {
            if (deadline - System.nanoTime() <= 0L) {
                throw new AssertionError("video writer did not finish the submitted frames");
            }
            Thread.onSpinWait();
        }
    }

    private static void awaitSpare(GameCapture.FrameRing spare, int capacity) {
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TEST_TIMEOUT_SECONDS);
        while (spare.size() < capacity) {
            if (deadline - System.nanoTime() <= 0L) {
                throw new AssertionError("video writer did not return the pooled frames");
            }
            Thread.onSpinWait();
        }
    }

    private static void awaitTimedWaiting(Thread thread) {
        long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(THREAD_JOIN_TIMEOUT_MS);
        while (thread.getState() != Thread.State.TIMED_WAITING) {
            if (deadline - System.nanoTime() <= 0L) {
                throw new AssertionError("thread did not reach TIMED_WAITING, state=" + thread.getState());
            }
            Thread.onSpinWait();
        }
    }
}
