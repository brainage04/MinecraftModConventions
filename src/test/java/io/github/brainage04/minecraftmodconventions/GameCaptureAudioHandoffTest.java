package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.sounds.SoundEngineExecutor;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.io.OutputStream;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.locks.LockSupport;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GameCaptureAudioHandoffTest {
    private static final int WARMUP_FRAMES = 20_000;
    private static final int MEASURED_FRAMES = 3_000;
    private static final int ROUNDS = 5;
    private static final int ALLOCATION_ROUNDS = 40;
    private static final int MAX_DIRTY_ROUNDS = 2;
    private static final int ORDERING_STRESS_ITERATIONS = 200;
    private static final int CAPTURE_FPS = 30;
    private static final int MEMORY_PROBE_WARMUP_READS = 16;
    private static final int SOURCE_UPDATES_PER_FRAME = 3;
    private static final long TEST_TIMEOUT_SECONDS = 5L;
    private static final long PIPE_FINISH_TIMEOUT_MS = 2_000L;
    private static final long PENDING_WAIT_POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(1L);
    private static final int CONTENTION_THREADS = 2;
    private static final long CONTENTION_YIELD_MASK = 0xFFL;
    private static final long GAP_TEST_INDEX_STEP = 2L;
    private static final long BLOCKED_WRITE_OBSERVATION_MS = 50L;
    private static volatile byte[] allocationEscape;

    @AfterEach
    void clearExecutor() {
        GameCaptureAudio.setExecutor(null);
        allocationEscape = null;
    }

    @Test
    void rejectsNonPositiveSoundQueueCapacity() {
        for (int capacity : new int[]{0, -1}) {
            assertThrows(IllegalArgumentException.class, () -> new GameCaptureAudio.SoundPipe(
                    capacity, GameCaptureAudio.CHUNK_FRAMES, OutputStream::nullOutputStream,
                    new GameCaptureAudio.PipeState(), false));
        }
    }

    private static boolean awaitWriterThrough(GameCaptureAudio.PipeState state, long through, long timeoutNanos) {
        long deadline = System.nanoTime() + timeoutNanos;
        while (state.writtenFrames < through && System.nanoTime() < deadline) {
            Thread.onSpinWait();
        }
        return state.writtenFrames >= through;
    }

    @Test
    void drainBarrierWaitsForTheFinalAcceptedWriteAfterAGap() throws Exception {
        CountDownLatch initialEntered = new CountDownLatch(1);
        CountDownLatch releaseInitial = new CountDownLatch(1);
        CountDownLatch finalEntered = new CountDownLatch(1);
        CountDownLatch releaseFinal = new CountDownLatch(1);
        byte firstValue = 11;
        byte finalValue = 77;
        long initialThrough = 2;
        long finalIndex = initialThrough + 1;
        AtomicBoolean initialBlocked = new AtomicBoolean();
        OutputStream sink = new OutputStream() {
            @Override
            public void write(int value) { throw new AssertionError("Expected bulk PCM"); }

            @Override
            public void write(byte[] bytes, int offset, int length) throws IOException {
                CountDownLatch release = null;
                if (bytes[offset] == firstValue && initialBlocked.compareAndSet(false, true)) {
                    initialEntered.countDown();
                    release = releaseInitial;
                } else if (bytes[offset] == finalValue) {
                    finalEntered.countDown();
                    release = releaseFinal;
                }
                if (release != null) {
                    try {
                        if (!release.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                            throw new IOException("Timed out waiting for the test writer release");
                        }
                    } catch (InterruptedException failure) {
                        Thread.currentThread().interrupt();
                        throw new IOException(failure);
                    }
                }
            }
        };
        GameCaptureAudio.PipeState state = new GameCaptureAudio.PipeState();
        GameCaptureAudio.SoundPipe pipe = new GameCaptureAudio.SoundPipe(1, 1, () -> sink, state, true);
        ExecutorService waiter = Executors.newSingleThreadExecutor();
        try {
            ByteBuffer pcm = ByteBuffer.allocateDirect(GameCaptureAudio.BYTES_PER_FRAME);
            pcm.put(0, firstValue);
            pipe.enqueue(pcm, 1, 0);
            assertTrue(initialEntered.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            pipe.enqueue(pcm, 1, 1);
            pipe.enqueue(pcm, 1, initialThrough);
            assertEquals(1, state.droppedFrames);
            releaseInitial.countDown();
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TEST_TIMEOUT_SECONDS);
            while (state.writtenFrames < initialThrough && System.nanoTime() < deadline) Thread.onSpinWait();
            assertEquals(initialThrough, state.writtenFrames);
            pcm.put(0, finalValue);
            pipe.enqueue(pcm, 1, finalIndex);
            assertTrue(finalEntered.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertEquals(finalIndex, state.writtenFrames);
            Future<Boolean> drained = waiter.submit(() -> awaitWriterThrough(state, finalIndex + 1,
                    TimeUnit.SECONDS.toNanos(TEST_TIMEOUT_SECONDS)));
            assertThrows(TimeoutException.class, () -> drained.get(BLOCKED_WRITE_OBSERVATION_MS, TimeUnit.MILLISECONDS));
            assertFalse(awaitWriterThrough(state, finalIndex + 1,
                    TimeUnit.MILLISECONDS.toNanos(1)), "a deadline must not count as completion");
            releaseFinal.countDown();
            assertTrue(drained.get(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertEquals(finalIndex + 1, state.writtenFrames);
        } finally {
            releaseInitial.countDown();
            releaseFinal.countDown();
            assertTrue(pipe.finish(PIPE_FINISH_TIMEOUT_MS));
            waiter.shutdownNow();
            assertTrue(waiter.awaitTermination(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
        }
    }

    @Test
    void gapPaddingAllocatesNothing() throws Exception {
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assertTrue(threads.isThreadAllocatedMemorySupported());
        threads.setThreadAllocatedMemoryEnabled(true);
        AtomicLong writtenBytes = new AtomicLong();
        OutputStream sink = new OutputStream() {
            @Override
            public void write(int value) {
                throw new AssertionError("Expected a bulk PCM write");
            }

            @Override
            public void write(byte[] bytes, int offset, int length) {
                allocationEscape = bytes;
                writtenBytes.addAndGet(length);
            }
        };
        GameCaptureAudio.PipeState state = new GameCaptureAudio.PipeState();
        GameCaptureAudio.SoundPipe pipe = new GameCaptureAudio.SoundPipe(1, 1, () -> sink, state, false);
        ByteBuffer pcm = ByteBuffer.allocateDirect(GameCaptureAudio.BYTES_PER_FRAME);
        long nextIndex = 0;
        for (int i = 0; i < WARMUP_FRAMES; i++) {
            pipe.enqueue(pcm, 1, nextIndex);
            pipe.drainOne();
            nextIndex += GAP_TEST_INDEX_STEP;
        }
        long callerId = Thread.currentThread().threadId();
        for (int i = 0; i < MEMORY_PROBE_WARMUP_READS; i++) {
            threads.getThreadAllocatedBytes(callerId);
        }
        long[] rounds = new long[ALLOCATION_ROUNDS];
        for (int round = 0; round < ALLOCATION_ROUNDS; round++) {
            long probeStart = threads.getThreadAllocatedBytes(callerId);
            long probeEnd = threads.getThreadAllocatedBytes(callerId);
            long before = threads.getThreadAllocatedBytes(callerId);
            for (int i = 0; i < MEASURED_FRAMES; i++) {
                pipe.enqueue(pcm, 1, nextIndex);
                pipe.drainOne();
                nextIndex += GAP_TEST_INDEX_STEP;
            }
            rounds[round] = threads.getThreadAllocatedBytes(callerId) - before - (probeEnd - probeStart);
        }
        System.out.printf("[GAP_PADDING] frames=%d rounds=%s%n", MEASURED_FRAMES, Arrays.toString(rounds));
        assertAllocationSteady("GAP_PADDING", rounds, List.of(Arrays.toString(rounds)));
        assertEquals(nextIndex - 1, state.writtenFrames);
        assertEquals(nextIndex / GAP_TEST_INDEX_STEP - 1, state.silentFrames);
        assertEquals(state.writtenFrames * GameCaptureAudio.BYTES_PER_FRAME, writtenBytes.get());
    }

    /**
     * Passes when at most MAX_DIRTY_ROUNDS rounds allocated and the last ROUNDS rounds did not. The
     * bound is on all rounds, not only the first ones, so an allocation that recurs every few
     * thousand frames fails however it is spread.
     */
    private static void assertAllocationSteady(String label, long[] roundBytes, List<String> history) {
        int dirty = 0;
        for (long bytes : roundBytes) {
            if (bytes != 0L) {
                dirty++;
            }
        }
        boolean cleanFinish = true;
        for (int r = roundBytes.length - ROUNDS; r < roundBytes.length; r++) {
            cleanFinish &= roundBytes[r] == 0L;
        }
        assertTrue(dirty <= MAX_DIRTY_ROUNDS && cleanFinish,
                label + " allocated in " + dirty + " of " + roundBytes.length + " rounds (at most "
                        + MAX_DIRTY_ROUNDS + " allowed, and none in the last " + ROUNDS + "): " + history);
    }

    @Test
    void audioHandoffAllocatesNothingOnCallerSoundAndWriterThreads() {
        measureAudioHandoffAllocations("AUDIO_NO_CONTENTION", 0);
    }

    @Test
    void audioHandoffAllocatesNothingUnderModestCpuContention() {
        measureAudioHandoffAllocations("AUDIO_CPU_CONTENTION", CONTENTION_THREADS);
    }

    private void measureAudioHandoffAllocations(String label, int contentionThreads) {
        com.sun.management.ThreadMXBean threads =
                (com.sun.management.ThreadMXBean) ManagementFactory.getThreadMXBean();
        assertTrue(threads.isThreadAllocatedMemorySupported());
        if (!threads.isThreadAllocatedMemoryEnabled()) {
            threads.setThreadAllocatedMemoryEnabled(true);
        }

        SoundEngineExecutor executor = new SoundEngineExecutor();
        GameCaptureAudio.setExecutor(executor);
        GameCaptureAudio.PipeState pipeState = new GameCaptureAudio.PipeState();
        AtomicReference<Thread> writerThread = new AtomicReference<>();
        GameCaptureAudio.SoundPipe pipe = new GameCaptureAudio.SoundPipe(
                GameCaptureAudio.QUEUED_CHUNKS, GameCaptureAudio.CHUNK_FRAMES,
                () -> {
                    writerThread.set(Thread.currentThread());
                    return OutputStream.nullOutputStream();
                }, pipeState, true);
        GameCaptureAudio.LongRenderBatches batches = new GameCaptureAudio.LongRenderBatches(
                GameCaptureAudio.LONG_RENDER_BATCH_FLOOR_FRAMES, GameCaptureAudio.LONG_RENDER_BATCH_LOG_LIMIT);
        GameCaptureAudio.SourceStarts starts = new GameCaptureAudio.SourceStarts();
        ByteBuffer pcm = ByteBuffer.allocateDirect(GameCaptureAudio.SAMPLE_RATE * GameCaptureAudio.BYTES_PER_FRAME);
        AtomicLong soundThreadId = new AtomicLong(-1L);
        long[] firstFrame = {0L};
        long[] acceptedThrough = {0L};
        int[] frameSamples = {GameCaptureAudio.SAMPLE_RATE / CAPTURE_FPS};

        Runnable renderTask = () -> {
            if (soundThreadId.get() < 0) {
                soundThreadId.set(Thread.currentThread().threadId());
            }
            batches.record(firstFrame[0], frameSamples[0], starts.drain());
            int accepted = pipe.enqueue(pcm, frameSamples[0], firstFrame[0]);
            if (accepted > 0) {
                acceptedThrough[0] = firstFrame[0] + accepted;
            }
        };

        AtomicBoolean stopContention = new AtomicBoolean(false);
        Thread[] contenders = new Thread[contentionThreads];
        for (int i = 0; i < contentionThreads; i++) {
            contenders[i] = new Thread(() -> {
                long acc = 0L;
                while (!stopContention.get()) {
                    acc++;
                    if ((acc & CONTENTION_YIELD_MASK) == 0L) {
                        Thread.yield();
                    }
                }
            }, "Audio alloc contention " + i);
            contenders[i].setDaemon(true);
            contenders[i].start();
        }

        try {
            for (int i = 0; i < WARMUP_FRAMES; i++) {
                firstFrame[0] = GameCaptureAudio.sampleIndex(i, CAPTURE_FPS);
                frameSamples[0] = (int) (GameCaptureAudio.sampleIndex(i + 1, CAPTURE_FPS) - firstFrame[0]);
                GameCaptureAudio.renderBatch(renderTask);
            }
            assertTrue(awaitWriterThrough(pipeState, acceptedThrough[0],
                    TimeUnit.SECONDS.toNanos(TEST_TIMEOUT_SECONDS)), "sound writer did not finish warmup");
            Thread backgroundWriter = writerThread.get();
            assertTrue(backgroundWriter != null, "sound writer did not open its output");
            long idleDeadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TEST_TIMEOUT_SECONDS);
            boolean writerIdleObserved = false;
            while (!writerIdleObserved && System.nanoTime() < idleDeadline) {
                writerIdleObserved = backgroundWriter.getState() == Thread.State.TIMED_WAITING;
                if (!writerIdleObserved) {
                    LockSupport.parkNanos(PENDING_WAIT_POLL_NANOS);
                }
            }
            assertTrue(writerIdleObserved, "sound writer did not reach its idle wait");

            long callerId = Thread.currentThread().threadId();
            long soundId = soundThreadId.get();
            long writerId = backgroundWriter.threadId();
            assertTrue(soundId > 0 && soundId != callerId, "expected distinct sound engine thread");
            assertTrue(writerId > 0 && writerId != callerId && writerId != soundId,
                    "expected distinct background sound writer thread");

            for (int i = 0; i < MEMORY_PROBE_WARMUP_READS; i++) {
                threads.getThreadAllocatedBytes(callerId);
                threads.getThreadAllocatedBytes(soundId);
                threads.getThreadAllocatedBytes(writerId);
            }

            // Every round runs. A transient one-off allocation on the sound thread (272 to 1,984 bytes,
            // once in a run, seen in 8 of 50 runs and not under interpreter-only or C1-only runs) is
            // tolerated, but at most MAX_DIRTY_ROUNDS dirty rounds in all and a clean finish are not:
            // an allocation every few thousand frames dirties more rounds than that.
            List<String> history = new ArrayList<>();
            long[] totals = new long[ALLOCATION_ROUNDS];
            long frameIdx = WARMUP_FRAMES;
            for (int r = 0; r < ALLOCATION_ROUNDS; r++) {
                long c1 = threads.getThreadAllocatedBytes(callerId);
                long c2 = threads.getThreadAllocatedBytes(callerId);
                long cBefore = threads.getThreadAllocatedBytes(callerId);
                long sBefore = threads.getThreadAllocatedBytes(soundId);
                long wBefore = threads.getThreadAllocatedBytes(writerId);
                for (int i = 0; i < MEASURED_FRAMES; i++) {
                    firstFrame[0] = GameCaptureAudio.sampleIndex(frameIdx, CAPTURE_FPS);
                    frameSamples[0] = (int) (GameCaptureAudio.sampleIndex(frameIdx + 1, CAPTURE_FPS) - firstFrame[0]);
                    frameIdx++;
                    GameCaptureAudio.renderBatch(renderTask);
                }
                boolean drained = awaitWriterThrough(pipeState, acceptedThrough[0],
                        TimeUnit.SECONDS.toNanos(TEST_TIMEOUT_SECONDS));
                long wAfter = threads.getThreadAllocatedBytes(writerId);
                long sAfter = threads.getThreadAllocatedBytes(soundId);
                long cAfter = threads.getThreadAllocatedBytes(callerId);
                long callerNet = cAfter - cBefore - (c2 - c1);
                long soundNet = sAfter - sBefore;
                long writerNet = wAfter - wBefore;
                assertTrue(drained, "sound writer did not finish the measured round");
                history.add("caller=" + callerNet + " sound=" + soundNet + " writer=" + writerNet);
                totals[r] = callerNet + soundNet + writerNet;
            }
            System.out.printf("[AFTER_%s] frames=%d dropped=%d rounds=%s%n",
                    label, MEASURED_FRAMES, pipeState.droppedFrames, history);
            assertAllocationSteady(label, totals, history);
        } finally {
            stopContention.set(true);
            for (Thread contender : contenders) {
                try {
                    contender.join(PIPE_FINISH_TIMEOUT_MS);
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            pipe.finish(PIPE_FINISH_TIMEOUT_MS);
            executor.shutDown();
        }
    }

    @Test
    void renderRunsOnSoundThreadAfterPreviouslyQueuedSourceWork() throws Exception {
        SoundEngineExecutor executor = new SoundEngineExecutor();
        GameCaptureAudio.setExecutor(executor);
        try {
            CountDownLatch gateEntered = new CountDownLatch(1);
            CountDownLatch releaseGate = new CountDownLatch(1);
            List<String> order = Collections.synchronizedList(new ArrayList<>());
            AtomicReference<String> renderThreadName = new AtomicReference<>();

            executor.execute(() -> {
                gateEntered.countDown();
                try {
                    assertTrue(releaseGate.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
                order.add("source-1");
            });
            assertTrue(gateEntered.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            executor.execute(() -> order.add("source-2"));
            executor.execute(() -> order.add("source-3"));

            ExecutorService caller = Executors.newSingleThreadExecutor();
            try {
                Future<?> renderCall = caller.submit(() -> GameCaptureAudio.runOnExecutor(() -> {
                    renderThreadName.set(Thread.currentThread().getName());
                    order.add("render");
                }));
                releaseGate.countDown();
                renderCall.get(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } finally {
                caller.shutdownNow();
            }

            assertEquals(List.of("source-1", "source-2", "source-3", "render"), order);
            assertEquals("Sound engine", renderThreadName.get());

            CountDownLatch afterRender = new CountDownLatch(1);
            executor.execute(() -> {
                order.add("source-after");
                afterRender.countDown();
            });
            assertTrue(afterRender.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertEquals(List.of("source-1", "source-2", "source-3", "render", "source-after"), order);

            AtomicInteger queuedBeforeRender = new AtomicInteger();
            for (int iter = 0; iter < ORDERING_STRESS_ITERATIONS; iter++) {
                int expected = (iter + 1) * SOURCE_UPDATES_PER_FRAME;
                executor.execute(queuedBeforeRender::incrementAndGet);
                executor.execute(queuedBeforeRender::incrementAndGet);
                executor.execute(queuedBeforeRender::incrementAndGet);
                int[] observed = new int[1];
                GameCaptureAudio.runOnExecutor(() -> observed[0] = queuedBeforeRender.get());
                assertEquals(expected, observed[0], "render ran before queued source work on iteration " + iter);
            }
        } finally {
            executor.shutDown();
        }
    }

    @Test
    void shutdownAndRestartCancelPendingWorkAndResumeCleanly() throws Exception {
        SoundEngineExecutor executor = new SoundEngineExecutor();
        GameCaptureAudio.setExecutor(executor);
        try {
            AtomicLong firstThreadId = new AtomicLong();
            GameCaptureAudio.runOnExecutor(() -> firstThreadId.set(Thread.currentThread().threadId()));
            assertTrue(firstThreadId.get() > 0);

            CountDownLatch blockingStarted = new CountDownLatch(1);
            CountDownLatch releaseBlocking = new CountDownLatch(1);
            executor.execute(() -> {
                blockingStarted.countDown();
                try {
                    releaseBlocking.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
                } catch (InterruptedException e) {
                    // SoundEngineExecutor.shutDown interrupts the sound thread (SoundEngineExecutor.java:62).
                }
            });
            assertTrue(blockingStarted.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));

            ExecutorService waiterPool = Executors.newSingleThreadExecutor();
            try {
                AtomicReference<Thread> waitingThread = new AtomicReference<>();
                Future<?> pendingRender = waiterPool.submit(() -> {
                    waitingThread.set(Thread.currentThread());
                    assertThrows(IllegalStateException.class, () -> GameCaptureAudio.runOnExecutor(() -> {}));
                });
                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(TEST_TIMEOUT_SECONDS);
                while ((waitingThread.get() == null || waitingThread.get().getState() != Thread.State.WAITING)
                        && !pendingRender.isDone() && System.nanoTime() < deadline) {
                    LockSupport.parkNanos(PENDING_WAIT_POLL_NANOS);
                }
                assertFalse(pendingRender.isDone(), "render request finished before shutdown");
                assertTrue(waitingThread.get() != null && waitingThread.get().getState() == Thread.State.WAITING,
                        "render caller did not wait for the sound thread");
                executor.shutDown();
                pendingRender.get(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS);
            } finally {
                releaseBlocking.countDown();
                waiterPool.shutdownNow();
            }

            assertThrows(IllegalStateException.class, () -> GameCaptureAudio.runOnExecutor(() -> {}));

            executor.startUp();
            AtomicLong restartedThreadId = new AtomicLong();
            List<String> order = Collections.synchronizedList(new ArrayList<>());
            executor.execute(() -> order.add("source-after-restart"));
            GameCaptureAudio.runOnExecutor(() -> {
                restartedThreadId.set(Thread.currentThread().threadId());
                order.add("render-after-restart");
            });
            assertNotEquals(firstThreadId.get(), restartedThreadId.get());
            assertEquals(List.of("source-after-restart", "render-after-restart"), order);
        } finally {
            executor.shutDown();
        }
    }

    @Test
    void renderPropagatesFailureWithoutBreakingExecutor() {
        SoundEngineExecutor executor = new SoundEngineExecutor();
        GameCaptureAudio.setExecutor(executor);
        try {
            RuntimeException thrown = assertThrows(RuntimeException.class, () -> GameCaptureAudio.runOnExecutor(() -> {
                throw new RuntimeException("boom");
            }));
            assertEquals("boom", thrown.getMessage());

            AtomicInteger afterFailure = new AtomicInteger();
            executor.execute(afterFailure::incrementAndGet);
            GameCaptureAudio.runOnExecutor(afterFailure::incrementAndGet);
            assertEquals(2, afterFailure.get());
        } finally {
            executor.shutDown();
        }
    }

    @Test
    void renderBatchReportsTheFailureItsTaskThrewAsTheCause() {
        SoundEngineExecutor executor = new SoundEngineExecutor();
        GameCaptureAudio.setExecutor(executor);
        try {
            IllegalStateException thrown = assertThrows(IllegalStateException.class, () -> GameCaptureAudio.renderBatch(() -> {
                throw new IllegalArgumentException("boom");
            }));
            assertEquals("Could not render recording audio.", thrown.getMessage());
            assertEquals("boom", thrown.getCause().getMessage());
        } finally {
            executor.shutDown();
        }
    }

    @Test
    void sameThreadCallDrainsQueuedTasksFirst() throws Exception {
        SoundEngineExecutor executor = new SoundEngineExecutor();
        GameCaptureAudio.setExecutor(executor);
        try {
            List<String> order = Collections.synchronizedList(new ArrayList<>());
            CountDownLatch done = new CountDownLatch(1);
            CountDownLatch running = new CountDownLatch(1);
            CountDownLatch queued = new CountDownLatch(1);
            executor.execute(() -> {
                running.countDown();
                try {
                    if (!queued.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS)) {
                        throw new IllegalStateException("Timed out waiting for preceding queued work");
                    }
                } catch (InterruptedException failure) {
                    Thread.currentThread().interrupt();
                    throw new IllegalStateException(failure);
                }
                GameCaptureAudio.runOnExecutor(() -> order.add("same-thread-render"));
                done.countDown();
            });
            assertTrue(running.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            executor.execute(() -> order.add("queued-behind"));
            queued.countDown();
            assertTrue(done.await(TEST_TIMEOUT_SECONDS, TimeUnit.SECONDS));
            assertEquals(List.of("queued-behind", "same-thread-render"), order);
        } finally {
            executor.shutDown();
        }
    }
}
