package io.github.brainage04.minecraftmodconventions;

import org.lwjgl.openal.AL10;
import org.lwjgl.openal.ALC10;
import org.lwjgl.openal.SOFTLoopback;
import org.lwjgl.system.MemoryUtil;

import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.IntBuffer;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Locale;
import java.util.Properties;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;
import java.util.function.Consumer;
import java.util.function.Supplier;

/**
 * Records the game's own sound mix. While the recorder captures the game, the sound engine opens an OpenAL Soft
 * loopback device ({@code ALC_SOFT_loopback}, {@code SOFTLoopback} in LWJGL 3.4.3, which 26.3 ships) instead of an
 * output device, so the game plays to nothing and this class renders its mix on the wall clock: sample {@code n}
 * of the recording is the mix at {@code t0 + n / 48000}, the same clock the picture's slots follow. Rendering never
 * stops while the device is open: OpenAL Soft advances sources only as samples are rendered, so a paused render
 * would leave sounds playing forever. Samples before the capture starts are rendered and discarded.
 */
public final class GameCaptureAudio {
    public static final int SAMPLE_RATE = 48_000;
    private static final int CHANNELS = 2;
    static final int BYTES_PER_FRAME = CHANNELS * Short.BYTES;
    private static final long INTERVAL_NANOS = 5_000_000L;
    private static final long STOP_JOIN_MS = 1_000L;
    private static final long WRITER_POLL_MS = 5L;
    /**
     * Frames per pooled chunk (10 ms at 48 kHz): fits a normal 5 ms render wakeup with scheduling headroom without
     * splitting, and breaks any larger catch-up render into fixed-size pieces.
     */
    static final int CHUNK_FRAMES = 480;
    /**
     * Rendered chunks buffered between OpenAL rendering and FIFO writes. At the 5 ms render cadence, 600 chunks absorb
     * at least 3 s of ffmpeg backpressure in about 1.1 MiB, covering libx264 lookahead stalls (about 1.4 s at startup
     * and 0.3 s in steady state in round 11) so pipe writes never block {@code alcRenderSamplesSOFT}.
     */
    static final int QUEUED_CHUNKS = 600;
    /** Extra pooled chunks beyond the queue: one being filled by the renderer, one being written by the writer. */
    private static final int POOL_EXTRA_CHUNKS = 2;
    /** Matches RecordClientGameTestTask.MAX_GAME_SOUND_RENDER_BATCH_MS so sub-limit batches never fill the log. */
    private static final int LONG_RENDER_BATCH_FLOOR_MS = 40;
    /**
     * Render batches strictly longer than this limit (40 ms at 48 kHz) are logged in boundary evidence with their
     * first recording sample index so the recorder can check only batches overlapping the kept interval.
     */
    static final int LONG_RENDER_BATCH_FLOOR_FRAMES = SAMPLE_RATE * LONG_RENDER_BATCH_FLOOR_MS / 1000;
    /** Maximum number of long render batches listed in boundary evidence; any further ones are counted. */
    static final int LONG_RENDER_BATCH_LOG_LIMIT = 64;
    private static final Path AUDIO = path("CAPTURE_AUDIO");
    private static final Object LOCK = new Object();
    private static final Object SOURCE_LOCK = new Object();
    private static final SourceStarts SOURCE_STARTS = new SourceStarts();

    private static final SoundSession SESSION = new SoundSession(STOP_JOIN_MS);
    private static volatile long startUs = Long.MIN_VALUE;
    private static final LongRenderBatches RENDER_BATCHES = new LongRenderBatches(
            LONG_RENDER_BATCH_FLOOR_FRAMES, LONG_RENDER_BATCH_LOG_LIMIT);
    private static final PipeState PIPE_STATE = new PipeState();

    private GameCaptureAudio() {}

    /** True when the sound engine should open a loopback device for the recording. */
    public static boolean isEnabled() {
        return GameCapture.isEnabled() && AUDIO != null;
    }

    /**
     * The context attributes a loopback device needs: its sample format and rate, then {@code attributes} (a
     * zero-terminated list), in a buffer that lives as long as {@code memory}'s frame.
     */
    public static IntBuffer loopbackAttributes(IntBuffer attributes, IntBuffer memory) {
        memory.put(SOFTLoopback.ALC_FORMAT_CHANNELS_SOFT).put(SOFTLoopback.ALC_STEREO_SOFT);
        memory.put(SOFTLoopback.ALC_FORMAT_TYPE_SOFT).put(SOFTLoopback.ALC_SHORT_SOFT);
        memory.put(ALC10.ALC_FREQUENCY).put(SAMPLE_RATE);
        for (int i = attributes.position(); i < attributes.limit() && attributes.get(i) != 0; i += 2) {
            memory.put(attributes.get(i)).put(attributes.get(i + 1));
        }
        return memory.put(0).flip();
    }

    /** The number of ints {@link #loopbackAttributes} may write for {@code attributes}. */
    public static int loopbackAttributeCapacity(IntBuffer attributes) {
        return attributes.remaining() + 7;
    }

    /** Opens a loopback device that renders 48 kHz 16-bit stereo; 0 when OpenAL Soft cannot. */
    public static long openDevice() {
        long device = SOFTLoopback.alcLoopbackOpenDeviceSOFT((CharSequence) null);
        if (device != 0 && !SOFTLoopback.alcIsRenderFormatSupportedSOFT(device, SAMPLE_RATE,
                SOFTLoopback.ALC_STEREO_SOFT, SOFTLoopback.ALC_SHORT_SOFT)) {
            ALC10.alcCloseDevice(device);
            return 0;
        }
        return device;
    }

    /**
     * The failure a game take ends with when this libopenal has no {@code ALC_SOFT_loopback}: a recording that
     * cannot render the mix has no sound to fall back on, so the message names the missing extension and the
     * recording route that does not need it. Printed on the recorder's failure line, which fails the take at once.
     */
    public static IllegalStateException loopbackUnavailable() {
        String message = "Failed to open OpenAL device: the recording renders the game's own mix through an OpenAL"
                + " Soft loopback device (ALC_SOFT_loopback), and this libopenal does not offer one. Record with"
                + " GTR_RECORDING_CAPTURE=x11grab, whose sound comes from a PulseAudio sink's monitor, or use a"
                + " libopenal built with the extension.";
        System.err.println("[CLIENT_GAMETEST_RECORDING] CAPTURE_FAILURE: " + message);
        return new IllegalStateException(message);
    }

    public static void playSource(int source) {
        if (!isEnabled()) {
            AL10.alSourcePlay(source);
            return;
        }
        synchronized (SOURCE_LOCK) {
            AL10.alSourcePlay(source);
            SOURCE_STARTS.started();
        }
    }

    /** Starts rendering the device's mix; call once its context is current. */
    public static void deviceOpened(long device) {
        boolean started;
        synchronized (LOCK) {
            synchronized (SOURCE_LOCK) {
                SOURCE_STARTS.drain();
            }
            started = SESSION.start(
                    () -> AUDIO == null ? null : new SoundPipe(QUEUED_CHUNKS, CHUNK_FRAMES,
                            () -> new FileOutputStream(AUDIO.toFile()), PIPE_STATE, true),
                    currentPipe -> render(device, currentPipe));
        }
        if (started) {
            System.out.println("[CLIENT_GAMETEST_RECORDING] Game sound renders into the recording through an OpenAL loopback device");
        }
    }

    /** Stops rendering before the sound engine closes the device. */
    public static void deviceClosing() {
        synchronized (LOCK) {
            SESSION.stop();
        }
    }

    /** From now on the rendered mix goes to the recording, sample 0 at {@code captureStartUs}. */
    static void startWriting(long captureStartUs) {
        startUs = captureStartUs;
    }

    /** Adds the sound capture's counts to the recording's boundary evidence. */
    static void describe(Properties evidence) {
        if (startUs == Long.MIN_VALUE) {
            return;
        }
        evidence.setProperty("gameSoundFramesWritten", Long.toString(PIPE_STATE.writtenFrames));
        evidence.setProperty("gameSoundSilentFrames", Long.toString(PIPE_STATE.silentFrames));
        RENDER_BATCHES.describe(evidence);
        evidence.setProperty("gameSoundDroppedFrames", Long.toString(PIPE_STATE.droppedFrames));
    }

    static double renderBatchMs(int frames) {
        return frames * 1000.0 / SAMPLE_RATE;
    }

    private static void render(long device, SoundPipe currentPipe) {
        long renderStartUs = epochMicros();
        long renderStartNanos = System.nanoTime();
        ByteBuffer buffer = MemoryUtil.memAlloc(SAMPLE_RATE * BYTES_PER_FRAME);
        long rendered = 0;
        // The recording's sample index of this device's rendered sample 0, once the capture has started.
        long offset = Long.MIN_VALUE;
        try {
            while (SESSION.isRunning()) {
                long due = (System.nanoTime() - renderStartNanos) * SAMPLE_RATE / 1_000_000_000L;
                while (SESSION.isRunning() && rendered < due) {
                    int count = (int) Math.min(due - rendered, SAMPLE_RATE);
                    buffer.clear();
                    long starts;
                    // Source starts and rendering share a boundary, so a racing start belongs to exactly one batch.
                    synchronized (SOURCE_LOCK) {
                        SOFTLoopback.alcRenderSamplesSOFT(device, buffer, count);
                        starts = SOURCE_STARTS.drain();
                    }
                    long first = rendered;
                    rendered += count;
                    long captureStart = startUs;
                    if (captureStart == Long.MIN_VALUE || currentPipe == null || currentPipe.isPipeClosed()) {
                        continue;
                    }
                    if (offset == Long.MIN_VALUE) {
                        offset = SoundClock.frameIndex(renderStartUs, captureStart);
                    }
                    long firstIndex = offset + first;
                    RENDER_BATCHES.record(firstIndex, count, starts);
                    currentPipe.enqueue(buffer, count, firstIndex);
                }
                LockSupport.parkNanos(INTERVAL_NANOS);
            }
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    static final class SourceStarts {
        private long count;

        void started() {
            count++;
        }

        long drain() {
            long starts = count;
            count = 0;
            return starts;
        }
    }

    /**
     * Owns the active renderer thread and sound pipe across sound device reloads. Stuckness is derived from whether
     * a previous renderer or writer is still alive after a stop attempt, so a writer that exits moments after a
     * transient timeout lets the next device start cleanly.
     */
    static final class SoundSession {
        private final long stopJoinMs;
        private Thread renderer;
        private SoundPipe pipe;
        private volatile boolean running;

        SoundSession(long stopJoinMs) {
            this.stopJoinMs = stopJoinMs;
        }

        boolean isRunning() {
            return running;
        }

        boolean isStuck() {
            return renderer != null || pipe != null;
        }

        boolean start(Supplier<SoundPipe> pipeFactory, Consumer<SoundPipe> renderLoop) {
            if (!stop()) {
                return false;
            }
            SoundPipe currentPipe = pipeFactory.get();
            pipe = currentPipe;
            running = true;
            renderer = new Thread(() -> renderLoop.accept(currentPipe), "Recording sound");
            renderer.setDaemon(true);
            renderer.start();
            return true;
        }

        boolean stop() {
            running = false;
            if (renderer != null) {
                LockSupport.unpark(renderer);
                try {
                    renderer.join(stopJoinMs);
                } catch (InterruptedException exception) {
                    Thread.currentThread().interrupt();
                }
                if (renderer.isAlive()) {
                    System.out.println("[CLIENT_GAMETEST_RECORDING] The sound renderer did not stop within a second.");
                    return false;
                }
                renderer = null;
            }
            if (pipe != null) {
                // The writer can be blocked in out.write on a full pipe; waiting for it without a bound would hang the
                // client's shutdown behind ffmpeg. It is a daemon thread, and the sound it still writes is the
                // recording's tail.
                if (!pipe.finish(stopJoinMs)) {
                    // Leave pipe non-null so a second writer cannot open behind it until this one exits.
                    System.out.println("[CLIENT_GAMETEST_RECORDING] The sound writer did not stop within a second.");
                    return false;
                }
                pipe = null;
            }
            return true;
        }
    }

    /**
     * Records render batches whose samples land in the recording ({@code firstIndex + count > 0}): the overall peak
     * batch length and every batch strictly longer than {@code logFloorFrames}, capped at {@code logLimit} entries
     * with a count of any further ones. Pre-allocated arrays keep the render thread allocation-free.
     */
    static final class LongRenderBatches {
        private final int logFloorFrames;
        private final long[] firstIndices;
        private final int[] frameCounts;
        private final long[] startCounts;
        private volatile int maxFrames;
        private int stored;
        private int omitted;

        LongRenderBatches(int logFloorFrames, int logLimit) {
            this.logFloorFrames = logFloorFrames;
            this.firstIndices = new long[logLimit];
            this.frameCounts = new int[logLimit];
            this.startCounts = new long[logLimit];
        }

        void record(long firstIndex, int count, long starts) {
            if (count <= 0 || firstIndex + count <= 0) {
                return;
            }
            if (count <= maxFrames && count <= logFloorFrames) {
                return;
            }
            synchronized (this) {
                if (count > maxFrames) {
                    maxFrames = count;
                }
                if (count > logFloorFrames) {
                    if (stored < firstIndices.length) {
                        firstIndices[stored] = firstIndex;
                        frameCounts[stored] = count;
                        startCounts[stored] = starts;
                        stored++;
                    } else {
                        omitted++;
                    }
                }
            }
        }

        void describe(Properties evidence) {
            int max;
            int count;
            int extra;
            StringBuilder list = new StringBuilder();
            synchronized (this) {
                max = maxFrames;
                count = stored;
                extra = omitted;
                for (int i = 0; i < count; i++) {
                    if (i > 0) {
                        list.append(' ');
                    }
                    list.append(firstIndices[i]).append(':').append(frameCounts[i])
                            .append(':').append(startCounts[i]);
                }
            }
            evidence.setProperty("gameSoundMaxRenderBatchMs",
                    String.format(Locale.ROOT, "%.3f", renderBatchMs(max)));
            evidence.setProperty("gameSoundLongRenderBatches", list.toString());
            evidence.setProperty("gameSoundLongRenderBatchesOmitted", Integer.toString(extra));
        }
    }

    @FunctionalInterface
    interface StreamOpener {
        OutputStream open() throws IOException;
    }

    /** Mutable state shared across sound device reloads so a reload keeps the same pipe and counts. */
    static final class PipeState {
        /** The sound pipe, shared by every device the sound engine opens, so a reload does not end the stream. */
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

        Chunk(int capacityFrames) {
            this.bytes = new byte[capacityFrames * BYTES_PER_FRAME];
        }
    }

    /**
     * Decouples OpenAL loopback rendering from blocking FIFO writes with a pool of fixed buffers. The render thread
     * never blocks on I/O: when the queue fills, incoming frames are dropped and counted rather than stalling
     * {@code alcRenderSamplesSOFT}.
     */
    static final class SoundPipe {
        private final BlockingQueue<Chunk> spare;
        private final BlockingQueue<Chunk> queued;
        private final int chunkFrames;
        private final StreamOpener opener;
        private final PipeState state;
        private final Thread writer;
        private volatile boolean closing;

        SoundPipe(int queueCapacity, int chunkFrames, StreamOpener opener, PipeState state, boolean startThread) {
            this.chunkFrames = chunkFrames;
            this.opener = opener;
            this.state = state;
            this.spare = new ArrayBlockingQueue<>(queueCapacity + POOL_EXTRA_CHUNKS);
            this.queued = new ArrayBlockingQueue<>(queueCapacity);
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

        /** Queues {@code count} rendered frames starting at recording index {@code firstIndex} without blocking. */
        void enqueue(ByteBuffer buffer, int count, long firstIndex) {
            int offsetFrames = 0;
            while (offsetFrames < count) {
                if (state.pipeClosed) {
                    return;
                }
                int piece = Math.min(chunkFrames, count - offsetFrames);
                Chunk chunk = spare.poll();
                if (chunk == null) {
                    if (!state.pipeClosed) {
                        state.droppedFrames += count - offsetFrames;
                    }
                    return;
                }
                buffer.get(offsetFrames * BYTES_PER_FRAME, chunk.bytes, 0, piece * BYTES_PER_FRAME);
                chunk.count = piece;
                chunk.firstIndex = firstIndex + offsetFrames;
                if (!queued.offer(chunk)) {
                    spare.offer(chunk);
                    if (!state.pipeClosed) {
                        state.droppedFrames += count - offsetFrames;
                    }
                    return;
                }
                offsetFrames += piece;
            }
        }

        boolean isPipeClosed() {
            return state.pipeClosed;
        }

        boolean finish(long timeoutMs) {
            closing = true;
            if (writer == null) {
                return true;
            }
            try {
                writer.join(timeoutMs);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            return !writer.isAlive();
        }

        boolean drainOne() throws IOException {
            Chunk chunk = queued.poll();
            if (chunk == null) {
                return false;
            }
            try {
                writeChunk(chunk);
            } finally {
                spare.offer(chunk);
            }
            return true;
        }

        private void runWriter() {
            if (state.pipeClosed) {
                return;
            }
            try {
                while (!closing || !queued.isEmpty()) {
                    Chunk chunk = queued.poll(WRITER_POLL_MS, TimeUnit.MILLISECONDS);
                    if (chunk == null) {
                        continue;
                    }
                    try {
                        writeChunk(chunk);
                    } finally {
                        spare.offer(chunk);
                    }
                }
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            } catch (IOException exception) {
                // Set pipeClosed before logging so a concurrent enqueue does not count drops on a closed pipe.
                state.pipeClosed = true;
                // The recorder stops ffmpeg once it has the sound it needs, which closes the pipe.
                System.out.println("[CLIENT_GAMETEST_RECORDING] The sound pipe closed: " + exception.getMessage());
            }
        }

        /**
         * Writes rendered frames whose recording index is {@code chunk.firstIndex} onwards: frames before the
         * capture's start are dropped, and a gap before the first rendered frame is filled with silence, so the
         * recording's sample {@code n} stays at {@code t0 + n / rate}.
         */
        private void writeChunk(Chunk chunk) throws IOException {
            if (state.out == null) {
                state.out = opener.open();
            }
            long firstIndex = chunk.firstIndex;
            int count = chunk.count;
            long gap = firstIndex - state.writtenFrames;
            if (gap > 0) {
                byte[] silence = new byte[(int) Math.min(gap, SAMPLE_RATE) * BYTES_PER_FRAME];
                for (long left = gap; left > 0; left -= SAMPLE_RATE) {
                    state.out.write(silence, 0, (int) Math.min(left, SAMPLE_RATE) * BYTES_PER_FRAME);
                }
                state.writtenFrames += gap;
                state.silentFrames += gap;
            }
            long skip = state.writtenFrames - firstIndex;
            if (skip >= count) {
                return;
            }
            int length = (count - (int) skip) * BYTES_PER_FRAME;
            state.out.write(chunk.bytes, (int) skip * BYTES_PER_FRAME, length);
            state.writtenFrames += count - skip;
        }
    }

    /** The recording's sample clock. */
    static final class SoundClock {
        private SoundClock() {}

        /** The index of the sample at {@code timeUs} in a recording whose sample 0 is at {@code startUs}. */
        static long frameIndex(long timeUs, long startUs) {
            return Math.floorDiv((timeUs - startUs) * SAMPLE_RATE, 1_000_000L);
        }
    }

    private static long epochMicros() {
        Instant now = Instant.now();
        return now.getEpochSecond() * 1_000_000L + now.getNano() / 1000L;
    }

    private static Path path(String suffix) {
        String value = System.getenv("CLIENT_GAMETEST_RECORDING_" + suffix);
        return value == null || value.isBlank() ? null : Path.of(value);
    }
}
