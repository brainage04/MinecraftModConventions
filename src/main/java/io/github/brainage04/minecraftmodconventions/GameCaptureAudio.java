package io.github.brainage04.minecraftmodconventions;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.file.Path;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import net.minecraft.client.sounds.SoundEngineExecutor;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.SOFTLoopback;
import org.lwjgl.system.MemoryUtil;

public final class GameCaptureAudio {
    public static final int SAMPLE_RATE = 48_000;
    private static final int CHANNELS = 2;
    static final int BYTES_PER_FRAME = CHANNELS * Short.BYTES;
    private static final long STOP_JOIN_MS = 1_000L;
    private static final long WRITER_POLL_MS = 5L;
    private static final long NANOS_PER_SECOND = TimeUnit.SECONDS.toNanos(1);

    static final int CHUNK_FRAMES = 480;

    static final int QUEUED_CHUNKS = 600;

    private static final int POOL_EXTRA_CHUNKS = 2;

    private static final int LONG_RENDER_BATCH_FLOOR_MS = 40;

    static final int LONG_RENDER_BATCH_FLOOR_FRAMES =
            SAMPLE_RATE * LONG_RENDER_BATCH_FLOOR_MS / 1000;

    static final int LONG_RENDER_BATCH_LOG_LIMIT = 64;

    private static final Path AUDIO = path("CAPTURE_AUDIO");
    private static final Object LOCK = new Object();
    private static final SourceStarts SOURCE_STARTS = new SourceStarts();

    private static volatile long startUs = Long.MIN_VALUE;
    private static final LongRenderBatches RENDER_BATCHES =
            new LongRenderBatches(LONG_RENDER_BATCH_FLOOR_FRAMES, LONG_RENDER_BATCH_LOG_LIMIT);
    private static final PipeState PIPE_STATE = new PipeState();
    private static final Runnable RENDER_FRAME =
            () -> {
                renderFailure = null;
                render(true);
                throwRenderFailure();
            };
    private static final Runnable ADVANCE_UNCAPTURED =
            () -> {
                renderFailure = null;
                advanceUncapturedOnSoundThread();
                throwRenderFailure();
            };
    private static final Runnable RELEASE_DEVICE = GameCaptureAudio::releaseDevice;
    private static final Runnable START_WRITING =
            () -> {
                renderFailure = null;
                startWritingOnSoundThread();
                throwRenderFailure();
            };
    private static long pendingCaptureStartUs;
    private static IRecordingSoundExecutor executor;
    private static volatile long device;
    private static SoundPipe pipe;
    private static ByteBuffer buffer;
    private static long firstFrame;
    private static int frameSamples;
    private static Throwable renderFailure;
    private static int framesPerSecond;
    private static long uncapturedNanos;
    private static long uncapturedRemainder;

    private GameCaptureAudio() {}

    public static boolean isEnabled() {
        return GameCapture.isEnabled() && AUDIO != null;
    }

    public static IntBuffer loopbackAttributes(final IntBuffer attributes, final IntBuffer memory) {
        memory.put(SOFTLoopback.ALC_FORMAT_CHANNELS_SOFT).put(SOFTLoopback.ALC_STEREO_SOFT);
        memory.put(SOFTLoopback.ALC_FORMAT_TYPE_SOFT).put(SOFTLoopback.ALC_SHORT_SOFT);
        memory.put(ALC10.ALC_FREQUENCY).put(SAMPLE_RATE);
        for (int i = attributes.position();
                i < attributes.limit() && attributes.get(i) != 0;
                i += 2) {
            memory.put(attributes.get(i)).put(attributes.get(i + 1));
        }
        return memory.put(0).flip();
    }

    public static int loopbackAttributeCapacity(final IntBuffer attributes) {
        return attributes.remaining() + 7;
    }

    public static long openDevice() {
        final long device = SOFTLoopback.alcLoopbackOpenDeviceSOFT((CharSequence) null);
        if (device != 0
                && !SOFTLoopback.alcIsRenderFormatSupportedSOFT(
                        device,
                        SAMPLE_RATE,
                        SOFTLoopback.ALC_STEREO_SOFT,
                        SOFTLoopback.ALC_SHORT_SOFT)) {
            ALC10.alcCloseDevice(device);
            return 0;
        }
        return device;
    }

    public static IllegalStateException loopbackUnavailable() {
        final String message =
                "Failed to open OpenAL device: the recording renders the game's own mix through an OpenAL"
                        + " Soft loopback device (ALC_SOFT_loopback), and this libopenal does not offer one. Record with"
                        + " GTR_RECORDING_CAPTURE=x11grab, whose sound comes from a PulseAudio sink's monitor, or use a"
                        + " libopenal built with the extension.";
        GameCapture.recordFailure(message);
        return new IllegalStateException(message);
    }

    public static void playSource(final int source) {
        if (!isEnabled()) {
            AL10.alSourcePlay(source);
            return;
        }
        beforeSourceMutation();
        AL10.alSourcePlay(source);
        SOURCE_STARTS.started();
    }

    public static void beforeSourceMutation() {
        if (!isEnabled() || startUs != Long.MIN_VALUE || device == 0) {
            return;
        }
        if (((SoundEngineExecutor) executor).isSameThread()) {
            renderFailure = null;
            advanceUncapturedOnSoundThread();
            if (renderFailure != null) {
                throw fatalRenderFailure(renderFailure);
            }
        } else {
            renderBatch(ADVANCE_UNCAPTURED);
        }
    }

    public static void setExecutor(final SoundEngineExecutor soundExecutor) {
        if (soundExecutor == null) {
            executor = null;
        } else if (soundExecutor instanceof final IRecordingSoundExecutor recordingExecutor) {
            executor = recordingExecutor;
        } else if (isEnabled()) {
            throw new IllegalStateException(
                    "The sound engine executor does not implement IRecordingSoundExecutor: add"
                            + " RecordingSoundEngineExecutorMixin and RecordingSoundChannelMixin to"
                            + " the mod's mixin config (neoforge-recording-runtime.txt lists them)");
        }
    }

    public static void deviceOpened(final long openedDevice) {
        synchronized (LOCK) {
            deviceClosing();
            buffer = MemoryUtil.memAlloc(SAMPLE_RATE * BYTES_PER_FRAME);
            pipe =
                    new SoundPipe(
                            QUEUED_CHUNKS,
                            CHUNK_FRAMES,
                            () -> new FileOutputStream(AUDIO.toFile()),
                            PIPE_STATE,
                            true);
            uncapturedNanos = System.nanoTime();
            uncapturedRemainder = 0;
            device = openedDevice;
        }
        System.out.println(
                "[CLIENT_GAMETEST_RECORDING] Game sound renders into the recording through an OpenAL loopback device");
    }

    public static void deviceClosing() {
        synchronized (LOCK) {
            if (pipe != null && !pipe.finish(STOP_JOIN_MS)) {
                final IllegalStateException failure =
                        new IllegalStateException("The recording sound writer did not stop.");
                GameCapture.recordFailure(failure.getMessage());
                throw failure;
            }
            pipe = null;
            if (buffer != null) {
                try {
                    runOnExecutor(RELEASE_DEVICE);
                } catch (RuntimeException failure) {
                    GameCapture.recordFailure("Could not close recording audio: " + failure);
                    throw failure;
                }
            }
        }
    }

    private static void releaseDevice() {
        device = 0;
        MemoryUtil.memFree(buffer);
        buffer = null;
    }

    static void startWriting(final long captureStartUs) {
        synchronized (LOCK) {
            pendingCaptureStartUs = captureStartUs;
            renderBatch(START_WRITING);
        }
    }

    private static void startWritingOnSoundThread() {
        if (device != 0) {
            advanceUncapturedOnSoundThread();
        }
        startUs = pendingCaptureStartUs;
    }

    static void advanceUncaptured() {
        synchronized (LOCK) {
            if (device == 0) {
                return;
            }
            renderBatch(ADVANCE_UNCAPTURED);
        }
    }

    private static void advanceUncapturedOnSoundThread() {
        try {
            final long now = System.nanoTime();
            final long elapsed = now - uncapturedNanos;
            uncapturedNanos = now;
            final long fraction = elapsed % NANOS_PER_SECOND * SAMPLE_RATE + uncapturedRemainder;
            long remaining = elapsed / NANOS_PER_SECOND * SAMPLE_RATE + fraction / NANOS_PER_SECOND;
            uncapturedRemainder = fraction % NANOS_PER_SECOND;
            while (remaining > 0) {
                frameSamples = (int) Math.min(remaining, SAMPLE_RATE);
                render(false);
                if (renderFailure != null) {
                    return;
                }
                remaining -= frameSamples;
            }
        } catch (Throwable failure) {
            renderFailure = failure;
        }
    }

    static void renderFrame(final long index, final int rate) {
        synchronized (LOCK) {
            if (device == 0) {
                final IllegalStateException failure =
                        new IllegalStateException("The recording sound device is unavailable.");
                GameCapture.recordFailure(failure.getMessage());
                throw failure;
            }
            framesPerSecond = rate;
            firstFrame = sampleIndex(index, rate);
            frameSamples = (int) (sampleIndex(index + 1, rate) - firstFrame);
            renderBatch(RENDER_FRAME);
        }
    }

    static void renderBatch(final Runnable batch) {
        try {
            runOnExecutor(batch);
        } catch (RenderFailed failed) {
            throw fatalRenderFailure(failed.getCause());
        } catch (Throwable thrown) {
            throw fatalRenderFailure(thrown);
        }
    }

    private static void throwRenderFailure() {
        final Throwable failure = renderFailure;
        if (failure != null) {
            throw new RenderFailed(failure);
        }
    }

    private static final class RenderFailed extends RuntimeException {
        private static final long serialVersionUID = 1L;

        RenderFailed(final Throwable cause) {
            super(cause);
        }
    }

    private static IllegalStateException fatalRenderFailure(final Throwable cause) {
        GameCapture.recordFailure("Could not render recording audio: " + cause);
        return new IllegalStateException("Could not render recording audio.", cause);
    }

    static void runOnExecutor(final Runnable step) {
        final IRecordingSoundExecutor soundExecutor = executor;
        if (soundExecutor == null) {
            throw new IllegalStateException("The recording sound executor is unavailable.");
        }
        if (!soundExecutor.runAfterQueuedTasks(step)) {
            throw new IllegalStateException("The recording sound executor is shut down.");
        }
    }

    static long sampleIndex(final long index, final int rate) {
        return index * SAMPLE_RATE / rate;
    }

    static void describe(final Properties evidence) {
        if (startUs == Long.MIN_VALUE) {
            return;
        }
        evidence.setProperty("gameSoundFramesWritten", Long.toString(PIPE_STATE.writtenFrames));
        evidence.setProperty("gameSoundSilentFrames", Long.toString(PIPE_STATE.silentFrames));
        RENDER_BATCHES.describe(evidence);
        evidence.setProperty("gameSoundDroppedFrames", Long.toString(PIPE_STATE.droppedFrames));
        evidence.setProperty("gameSoundFramesPerSecond", Integer.toString(framesPerSecond));
    }

    static double renderBatchMs(final int frames) {
        return frames * 1000.0 / SAMPLE_RATE;
    }

    private static void render(final boolean writing) {
        try {
            buffer.clear();
            SOFTLoopback.alcRenderSamplesSOFT(device, buffer, frameSamples);
            final long starts = SOURCE_STARTS.drain();
            if (writing) {
                RENDER_BATCHES.record(firstFrame, frameSamples, starts);
                pipe.enqueue(buffer, frameSamples, firstFrame);
            }
        } catch (Throwable failure) {
            renderFailure = failure;
        }
    }

    static final class SourceStarts {
        private long count;

        void started() {
            this.count++;
        }

        long drain() {
            final long starts = this.count;
            this.count = 0;
            return starts;
        }
    }

    static final class LongRenderBatches {
        private final int logFloorFrames;
        private final long[] firstIndices;
        private final int[] frameCounts;
        private final long[] startCounts;
        private volatile int maxFrames;
        private int stored;
        private int omitted;

        LongRenderBatches(final int logFloorFrames, final int logLimit) {
            this.logFloorFrames = logFloorFrames;
            this.firstIndices = new long[logLimit];
            this.frameCounts = new int[logLimit];
            this.startCounts = new long[logLimit];
        }

        void record(final long firstIndex, final int count, final long starts) {
            if (count <= 0 || firstIndex + count <= 0) {
                return;
            }
            if (count <= this.maxFrames && count <= this.logFloorFrames) {
                return;
            }
            synchronized (this) {
                if (count > this.maxFrames) {
                    this.maxFrames = count;
                }
                if (count > this.logFloorFrames) {
                    if (this.stored < this.firstIndices.length) {
                        this.firstIndices[this.stored] = firstIndex;
                        this.frameCounts[this.stored] = count;
                        this.startCounts[this.stored] = starts;
                        this.stored++;
                    } else {
                        this.omitted++;
                    }
                }
            }
        }

        void describe(final Properties evidence) {
            final int max;
            final int count;
            final int extra;
            final StringBuilder list = new StringBuilder();
            synchronized (this) {
                max = this.maxFrames;
                count = this.stored;
                extra = this.omitted;
                for (int i = 0; i < count; i++) {
                    if (i > 0) {
                        list.append(' ');
                    }
                    list.append(this.firstIndices[i])
                            .append(':')
                            .append(this.frameCounts[i])
                            .append(':')
                            .append(this.startCounts[i]);
                }
            }
            evidence.setProperty(
                    "gameSoundMaxRenderBatchMs",
                    String.format(Locale.ROOT, "%.3f", renderBatchMs(max)));
            evidence.setProperty("gameSoundLongRenderBatches", list.toString());
            evidence.setProperty("gameSoundLongRenderBatchesOmitted", Integer.toString(extra));
        }
    }

    @FunctionalInterface
    interface IStreamOpener {
        OutputStream open() throws IOException;
    }

    static final class PipeState {
        OutputStream out;

        volatile long writtenFrames;
        volatile long silentFrames;
        volatile long droppedFrames;
        volatile boolean pipeClosed;
    }

    private static final class Chunk {
        final byte[] bytes;
        int count;
        long firstIndex;

        Chunk(final int capacityFrames) {
            this.bytes = new byte[capacityFrames * BYTES_PER_FRAME];
        }
    }

    // synchronized + wait/notifyAll avoids AQS node allocations on audio-chunk handoff.
    private static final class ChunkRing {
        private final Chunk[] items;
        private int head;
        private int tail;
        private int count;

        ChunkRing(final int capacity) {
            if (capacity <= 0) {
                throw new IllegalArgumentException(
                        "Audio queue capacity must be positive: " + capacity);
            }
            this.items = new Chunk[capacity];
        }

        synchronized void add(final Chunk chunk) {
            if (!this.offer(chunk)) {
                throw new IllegalStateException("Chunk ring is full.");
            }
        }

        synchronized boolean offer(final Chunk chunk) {
            if (this.count == this.items.length) {
                return false;
            }
            this.items[this.tail] = chunk;
            if (++this.tail == this.items.length) {
                this.tail = 0;
            }
            this.count++;
            this.notifyAll();
            return true;
        }

        synchronized Chunk poll() {
            if (this.count == 0) {
                return null;
            }
            final Chunk chunk = this.items[this.head];
            this.items[this.head] = null;
            if (++this.head == this.items.length) {
                this.head = 0;
            }
            this.count--;
            return chunk;
        }

        synchronized Chunk poll(final long timeout, final TimeUnit unit)
                throws InterruptedException {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            if (this.count == 0) {
                long remaining = unit.toNanos(timeout);
                if (remaining <= 0L) {
                    return null;
                }
                final long deadline = System.nanoTime() + remaining;
                while (this.count == 0) {
                    TimeUnit.NANOSECONDS.timedWait(this, remaining);
                    if (this.count > 0) {
                        break;
                    }
                    remaining = deadline - System.nanoTime();
                    if (remaining <= 0L) {
                        return null;
                    }
                }
            }
            return this.poll();
        }

        synchronized boolean isEmpty() {
            return this.count == 0;
        }
    }

    static final class SoundPipe {
        private final ChunkRing spare;
        private final ChunkRing queued;
        private final int chunkFrames;
        private final byte[] silence;
        private final IStreamOpener opener;
        private final PipeState state;
        private final Thread writer;
        private volatile boolean closing;

        SoundPipe(
                final int queueCapacity,
                final int chunkFrames,
                final IStreamOpener opener,
                final PipeState state,
                final boolean startThread) {
            this.chunkFrames = chunkFrames;
            this.opener = opener;
            this.state = state;
            this.spare = new ChunkRing(queueCapacity + POOL_EXTRA_CHUNKS);
            this.queued = new ChunkRing(queueCapacity);
            this.silence = new byte[SAMPLE_RATE * BYTES_PER_FRAME];
            for (int i = 0; i < queueCapacity + POOL_EXTRA_CHUNKS; i++) {
                this.spare.add(new Chunk(chunkFrames));
            }
            if (startThread) {
                this.writer = new Thread(this::runWriter, "Recording sound writer");
                this.writer.setDaemon(true);
                this.writer.start();
            } else {
                this.writer = null;
            }
        }

        int enqueue(final ByteBuffer buffer, final int count, final long firstIndex) {
            int offsetFrames = 0;
            while (offsetFrames < count) {
                if (this.state.pipeClosed) {
                    return offsetFrames;
                }
                final int piece = Math.min(this.chunkFrames, count - offsetFrames);
                final Chunk chunk = this.spare.poll();
                if (chunk == null) {
                    if (!this.state.pipeClosed) {
                        this.state.droppedFrames += count - offsetFrames;
                    }
                    return offsetFrames;
                }
                buffer.get(offsetFrames * BYTES_PER_FRAME, chunk.bytes, 0, piece * BYTES_PER_FRAME);
                chunk.count = piece;
                chunk.firstIndex = firstIndex + offsetFrames;
                if (!this.queued.offer(chunk)) {
                    this.spare.offer(chunk);
                    if (!this.state.pipeClosed) {
                        this.state.droppedFrames += count - offsetFrames;
                    }
                    return offsetFrames;
                }
                offsetFrames += piece;
            }
            return offsetFrames;
        }

        boolean isPipeClosed() {
            return this.state.pipeClosed;
        }

        boolean finish(final long timeoutMs) {
            this.closing = true;
            if (this.writer == null) {
                return true;
            }
            try {
                this.writer.join(timeoutMs);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            return !this.writer.isAlive();
        }

        boolean drainOne() throws IOException {
            final Chunk chunk = this.queued.poll();
            if (chunk == null) {
                return false;
            }
            try {
                this.writeChunk(chunk);
            } finally {
                this.spare.offer(chunk);
            }
            return true;
        }

        private void runWriter() {
            if (this.state.pipeClosed) {
                return;
            }
            try {
                while (!this.closing || !this.queued.isEmpty()) {
                    final Chunk chunk = this.queued.poll(WRITER_POLL_MS, TimeUnit.MILLISECONDS);
                    if (chunk == null) {
                        continue;
                    }
                    try {
                        this.writeChunk(chunk);
                    } finally {
                        this.spare.offer(chunk);
                    }
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } catch (IOException exception) {
                this.state.pipeClosed = true;
                System.out.println(
                        "[CLIENT_GAMETEST_RECORDING] The sound pipe closed: "
                                + exception.getMessage());
            }
        }

        private void writeChunk(final Chunk chunk) throws IOException {
            if (this.state.out == null) {
                this.state.out = this.opener.open();
            }
            final long firstIndex = chunk.firstIndex;
            final int count = chunk.count;
            final long gap = firstIndex - this.state.writtenFrames;
            if (gap > 0) {
                for (long left = gap; left > 0; left -= SAMPLE_RATE) {
                    this.state.out.write(
                            this.silence, 0, (int) Math.min(left, SAMPLE_RATE) * BYTES_PER_FRAME);
                }
                this.state.writtenFrames += gap;
                this.state.silentFrames += gap;
            }
            final long skip = this.state.writtenFrames - firstIndex;
            if (skip >= count) {
                return;
            }
            final int length = (count - (int) skip) * BYTES_PER_FRAME;
            this.state.out.write(chunk.bytes, (int) skip * BYTES_PER_FRAME, length);
            this.state.writtenFrames += count - skip;
        }
    }

    private static Path path(final String suffix) {
        final String value = System.getenv("CLIENT_GAMETEST_RECORDING_" + suffix);
        return value == null || value.isBlank() ? null : Path.of(value);
    }
}
