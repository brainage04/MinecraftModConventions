package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.textures.GpuTexture;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Instant;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Records the game's own picture: each frame is copied out of the main render target before it is
 * presented, the way vanilla's screenshot and Tracy frame capture read it ({@code
 * Screenshot.java:76-130}, {@code TracyFrameCapture.java:65-110} in the 26.3 sources), and written
 * as raw RGBA to the recorder's ffmpeg. The copy is asynchronous: the GPU fills a mappable buffer,
 * and a fenced task marks it ready a frame or two later.
 *
 * <p>Each presented picture owns one output slot. Audio and the client timer advance by the same
 * fixed frame interval, so a slow render delays capture work rather than adding repeated pictures
 * to the output.
 */
public final class GameCapture {
    private static final String PREFIX = "CLIENT_GAMETEST_RECORDING_";
    private static final Path CLOCK = path("CAPTURE_CLOCK");
    private static final Path VIDEO = path("CAPTURE_VIDEO");

    /**
     * Where the writer records, for each video slot, the id of the caption drawn into the picture
     * that fills it.
     */
    private static final Path CAPTIONS = path("CAPTURE_CAPTIONS");

    /** Copies in flight: the GPU finishes a copy a frame or two after it is issued. */
    private static final int BUFFERS = 4;

    /** Frames waiting for the writer before capture waits for FIFO backpressure. */
    static final int QUEUED_FRAMES = 3;

    /**
     * Extra pooled frames beyond the queue: one being filled by readback, one being written by the
     * writer.
     */
    static final int POOL_EXTRA_FRAMES = 2;

    private static final long WRITER_WAIT_SECONDS = 10L;

    /**
     * The main target's format: four bytes a pixel, which is what the copy buffers and ffmpeg's
     * rgba read.
     */
    private static final int BYTES_PER_PIXEL = 4;

    private static final long CLOCK_POLL_NANOS = 50_000_000L;
    private static final Object LOCK = new Object();
    private static final Poll CLOCK_POLL = new Poll(CLOCK_POLL_NANOS);
    private static final AtomicReference<String> FIRST_FAILURE = new AtomicReference<>();

    private static volatile GameCapture active;

    /** Why this run cannot capture the game at all; reported once, then never retried. */
    private static volatile String startFailure;

    private final Clock clock;
    private final Object timerLock = new Object();
    private volatile long timerBaseMillis = Long.MIN_VALUE;
    private volatile long presentationIndex;
    private final GpuBuffer[] buffers = new GpuBuffer[BUFFERS];
    private final int[] states = new int[BUFFERS];
    private final int[] captionIds = new int[BUFFERS];
    private final long[] issued = new long[BUFFERS];
    private final FrameRing spare = new FrameRing(QUEUED_FRAMES + POOL_EXTRA_FRAMES);
    private final FrameRing frames = new FrameRing(QUEUED_FRAMES);
    private final Thread writer;
    private long frameCount;
    private long dropped;
    private long readbacks;
    private long readbackNanosTotal;
    private long readbackNanosMax;
    private volatile long slotsWritten;
    private volatile String failure;

    /**
     * Set when the writer sees the pipe close: the recording has ended and no more frames are
     * wanted.
     */
    private volatile boolean stopped;

    private GameCapture(final Clock clock) {
        this.clock = clock;
        final long size = (long) clock.width() * clock.height() * BYTES_PER_PIXEL;
        for (int i = 0; i < BUFFERS; i++) {
            this.buffers[i] =
                    RenderSystem.getDevice()
                            .createBuffer(
                                    () -> "Recording capture",
                                    GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST,
                                    size);
        }
        for (int i = 0; i < QUEUED_FRAMES + POOL_EXTRA_FRAMES; i++) {
            this.spare.add(new Frame(new byte[(int) size]));
        }
        this.writer = new Thread(this::write, "Recording capture writer");
        this.writer.setDaemon(true);
        this.writer.start();
    }

    /**
     * True when the recorder captures the game's own picture and sound instead of grabbing the
     * screen.
     */
    public static boolean isEnabled() {
        return CLOCK != null && VIDEO != null;
    }

    /**
     * Captures one picture and its audio interval immediately before presentation, on the render
     * thread.
     */
    public static void beforePresent(final RenderTarget target) {
        final int captionId = RecordingHooks.consumeDrawnCaptionId();
        final GameCapture capture = capture();
        if (capture == null) {
            if (GameCaptureAudio.isEnabled()) {
                GameCaptureAudio.advanceUncaptured();
            }
            return;
        }
        if (capture.stopped || capture.failure != null) {
            capture.presentationIndex++;
            return;
        }
        final GpuTexture texture = target.getColorTexture();
        if (texture == null) {
            return;
        }
        if (target.width != capture.clock.width() || target.height != capture.clock.height()) {
            capture.fail(
                    "The client's frame is "
                            + target.width
                            + "x"
                            + target.height
                            + ", not the recording's "
                            + capture.clock.width()
                            + "x"
                            + capture.clock.height());
            return;
        }
        final String formatProblem = captureFormatProblem(texture.getFormat().blockSize());
        if (formatProblem != null) {
            capture.fail(formatProblem);
            return;
        }
        final long index = capture.presentationIndex;
        GameCaptureAudio.renderFrame(index, capture.clock.framesPerSecond());
        capture.frame(texture, captionId);
        capture.presentationIndex++;
    }

    /**
     * Adds the capture's counts to the recording's boundary evidence; nothing when the game is not
     * captured.
     */
    public static void describe(final Properties evidence) {
        final GameCapture capture;
        synchronized (LOCK) {
            capture = active;
        }
        if (capture == null) {
            return;
        }
        synchronized (capture) {
            evidence.setProperty("gameCaptureFrames", Long.toString(capture.frameCount));
            evidence.setProperty("gameCaptureDroppedFrames", Long.toString(capture.dropped));
            evidence.setProperty(
                    "gameCaptureReadbackMsMean",
                    String.format(
                            java.util.Locale.ROOT,
                            "%.3f",
                            capture.readbacks == 0
                                    ? 0.0
                                    : capture.readbackNanosTotal / 1e6 / capture.readbacks));
            evidence.setProperty(
                    "gameCaptureReadbackMsMax",
                    String.format(java.util.Locale.ROOT, "%.3f", capture.readbackNanosMax / 1e6));
        }
        evidence.setProperty("gameCaptureSlots", Long.toString(capture.slotsWritten));
        evidence.setProperty("gameCaptureClock", "fixed-presented-frame");
        if (capture.failure != null) {
            evidence.setProperty("gameCaptureFailure", capture.failure);
        }
    }

    private static GameCapture capture() {
        if (!isEnabled()) {
            return null;
        }
        synchronized (LOCK) {
            if (active != null) {
                return active;
            }
            if (startFailure != null) {
                return null;
            }
            if (!CLOCK_POLL.due(System.nanoTime()) || !Files.isRegularFile(CLOCK)) {
                return null;
            }
            final Clock clock = readClock(CLOCK);
            if (clock == null) {
                return null;
            }
            final String backendProblem =
                    backendProblem(RenderSystem.getDevice().getDeviceInfo().backendName());
            if (backendProblem != null) {
                startFailure = backendProblem;
                recordFailure(startFailure);
                return null;
            }
            active = new GameCapture(clock);
            final String firstFailure = FIRST_FAILURE.get();
            if (firstFailure != null) {
                active.failure = firstFailure;
            }
            GameCaptureAudio.startWriting(active.clock.startUs());
            return active;
        }
    }

    /**
     * The capture clock in {@code file}, or null when it is not there whole yet. The recorder
     * replaces the file in one move, but a poll may still catch it missing, empty or part-read, and
     * the next poll must retry: an exception here would be thrown out of {@code
     * Minecraft.renderFrame} on the render thread and crash the client.
     */
    static Clock readClock(final Path file) {
        final String text;
        try {
            text = Files.readString(file);
        } catch (IOException exception) {
            return null;
        }
        try {
            return Clock.parse(text);
        } catch (RuntimeException exception) {
            return null;
        }
    }

    public static long timeUs() {
        final GameCapture capture = active;
        return capture == null
                ? epochMicros()
                : capture.clock.startUs()
                        + capture.presentationIndex * 1_000_000L / capture.clock.framesPerSecond();
    }

    public static long frameEndExclusiveUs() {
        final GameCapture capture = active;
        return capture == null
                ? epochMicros()
                : capture.clock.startUs()
                        + (capture.presentationIndex + 1)
                                * 1_000_000L
                                / capture.clock.framesPerSecond();
    }

    /**
     * The game's clock for a recording. The client's render thread (RecordingMinecraftMixin) and the
     * GameTest thread ({@code ClientGameTestWaits.holdFor}) both call it. Only the render thread
     * may start the capture, because that creates GPU buffers; the GameTest thread reads the capture
     * the render thread has started, and gets the real time until then.
     */
    public static long gameTimeMillis(final long realMillis) {
        final GameCapture capture = RenderSystem.isOnRenderThread() ? capture() : active;
        if (capture == null) {
            return realMillis;
        }
        final long offset = capture.presentationIndex * 1000L / capture.clock.framesPerSecond();
        long base = capture.timerBaseMillis;
        if (base == Long.MIN_VALUE) {
            synchronized (capture.timerLock) {
                base = capture.timerBaseMillis;
                if (base == Long.MIN_VALUE) {
                    base = realMillis - offset;
                    capture.timerBaseMillis = base;
                }
            }
        }
        return base + offset;
    }

    private synchronized void frame(final GpuTexture texture, final int captionId) {
        if (this.stopped) {
            return;
        }
        for (int pass = 0; pass < BUFFERS; pass++) {
            int oldest = -1;
            for (int i = 0; i < BUFFERS; i++) {
                if (this.states[i] != 0 && (oldest < 0 || this.issued[i] < this.issued[oldest])) {
                    oldest = i;
                }
            }
            if (oldest < 0 || this.states[oldest] != 2) {
                break;
            }
            this.hand(oldest);
        }
        int slot = -1;
        for (int i = 0; i < BUFFERS; i++) {
            if (this.states[i] == 0) {
                slot = i;
                break;
            }
        }
        this.frameCount++;
        if (slot < 0) {
            this.dropped++;
            this.fail("The recording GPU readback queue filled.");
            return;
        }
        final int index = slot;
        this.states[index] = 1;
        this.captionIds[index] = captionId;
        this.issued[index] = this.frameCount;
        RenderSystem.getDevice()
                .createCommandEncoder()
                .copyTextureToBuffer(
                        texture,
                        this.buffers[index],
                        0L,
                        () -> {
                            synchronized (this) {
                                this.states[index] = 2;
                            }
                        },
                        0);
    }

    private void hand(final int index) {
        // The pool covers the bounded queue, its writer and this serialized producer.
        final Frame frame = this.spare.poll();
        final long start = System.nanoTime();
        try (GpuBufferSlice.MappedView view = this.buffers[index].map(true, false)) {
            view.data().get(0, frame.bytes);
        }
        final long took = System.nanoTime() - start;
        this.readbacks++;
        this.readbackNanosTotal += took;
        this.readbackNanosMax = Math.max(this.readbackNanosMax, took);
        frame.captionId = this.captionIds[index];
        try {
            if (!this.frames.offer(frame, WRITER_WAIT_SECONDS, TimeUnit.SECONDS)) {
                this.spare.add(frame);
                this.dropped++;
                this.fail("The recording video writer stopped accepting frames.");
            }
        } catch (InterruptedException exception) {
            this.spare.add(frame);
            Thread.currentThread().interrupt();
            this.fail("Interrupted while waiting for the recording video writer.");
        }
        this.states[index] = 0;
    }

    private void write() {
        final long periodNanos = 1_000_000_000L / this.clock.framesPerSecond();
        try (OutputStream out = new FileOutputStream(VIDEO.toFile());
                OutputStream captionOut =
                        CAPTIONS == null
                                ? OutputStream.nullOutputStream()
                                : new FileOutputStream(CAPTIONS.toFile())) {
            writeFrames(this.frames, this.spare, out, captionOut, periodNanos, this::slotWritten);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (IOException exception) {
            // The recorder stops ffmpeg once it has the video it needs, which closes the pipe under
            // the writer;
            // a capture that ends early fails in the recorder, which sees the video stop.
            System.out.println(
                    "[CLIENT_GAMETEST_RECORDING] The capture pipe closed: "
                            + exception.getMessage());
        } finally {
            this.stopped = true;
        }
    }

    private void slotWritten() {
        this.slotsWritten++;
    }

    static void writeFrames(
            final FrameRing frames,
            final FrameRing spare,
            final OutputStream out,
            final OutputStream captionOut,
            final long periodNanos,
            final Runnable onSlotWritten)
            throws IOException, InterruptedException {
        final CaptionRecord captions = new CaptionRecord(captionOut);
        while (true) {
            final Frame frame = frames.poll(periodNanos, TimeUnit.NANOSECONDS);
            if (frame == null) {
                continue;
            }
            try {
                out.write(frame.bytes);
                captions.append(frame.captionId);
                onSlotWritten.run();
            } finally {
                spare.add(frame);
            }
        }
    }

    /**
     * Why a frame whose format has {@code blockSize} bytes a pixel cannot be captured, or null. The
     * copy buffers hold four bytes a pixel and ffmpeg is told {@code rgba}, the main target's
     * format ({@code MainTarget.java:18} in the 26.3 sources) and the size vanilla's screenshot
     * asks the format for ({@code Screenshot.java:85}).
     */
    static String captureFormatProblem(final int blockSize) {
        if (blockSize == BYTES_PER_PIXEL) {
            return null;
        }
        return "The client's frame is "
                + blockSize
                + " bytes a pixel, and the recording reads "
                + BYTES_PER_PIXEL
                + " (RGBA8): this graphics format is not one the capture can record.";
    }

    /**
     * Why the capture cannot run on the graphics backend the client uses, or null on the one it was
     * verified on. The copy reads the main target's rows and the video flips them ({@code vflip}),
     * which is GL's bottom-up order and what vanilla's screenshot does ({@code Screenshot.java:102}
     * in the 26.3 sources). No Vulkan run has checked what {@code
     * VulkanCommandEncoder.copyTextureToBuffer} hands back, so a game take refuses a backend it has
     * not been tried on instead of shipping a picture that may be upside down.
     */
    static String backendProblem(final String backendName) {
        if ("OpenGL".equals(backendName)) {
            return null;
        }
        return "The game capture runs only on OpenGL, and this client renders through "
                + (backendName == null || backendName.isBlank()
                        ? "a backend with no name"
                        : backendName)
                + ": its frames are flipped assuming GL's row order, which no Vulkan run has checked. Record with "
                + "GTR_RECORDING_CAPTURE=x11grab, or run the client on OpenGL.";
    }

    private void fail(final String message) {
        recordFailure(message);
    }

    /** Prints the reason on the recorder's failure line, which fails the take with it. */
    static void recordFailure(final String message) {
        if (!FIRST_FAILURE.compareAndSet(null, message)) {
            return;
        }
        final GameCapture capture = active;
        if (capture == null) {
            startFailure = message;
        } else {
            capture.failure = message;
        }
        // The recorder reads this line from the client's output; see
        // RecordClientGameTestTask.CAPTURE_FAILURE_LINE.
        System.err.println("[CLIENT_GAMETEST_RECORDING] CAPTURE_FAILURE: " + message);
    }

    static final class Frame {
        final byte[] bytes;
        int captionId;

        Frame(final byte[] bytes) {
            this.bytes = bytes;
        }
    }

    /**
     * Bounded FIFO ring of pooled {@link Frame} entries guarded by its own monitor. Using {@code
     * synchronized} with {@code Object.wait}/{@code notifyAll} avoids AQS {@code
     * ConditionNode}/{@code ExclusiveNode} allocations on per-frame blocking while preserving
     * finite backpressure and non-spinning timeouts.
     */
    static final class FrameRing {
        private final Frame[] items;
        private int head;
        private int tail;
        private int count;

        FrameRing(final int capacity) {
            this.items = new Frame[capacity];
        }

        synchronized void add(final Frame frame) {
            if (this.count == this.items.length) {
                throw new IllegalStateException("Frame ring is full.");
            }
            this.items[this.tail] = frame;
            if (++this.tail == this.items.length) {
                this.tail = 0;
            }
            this.count++;
            this.notifyAll();
        }

        synchronized boolean offer(final Frame frame, final long timeout, final TimeUnit unit)
                throws InterruptedException {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            if (this.count == this.items.length) {
                long remaining = unit.toNanos(timeout);
                if (remaining <= 0L) {
                    return false;
                }
                final long deadline = System.nanoTime() + remaining;
                while (this.count == this.items.length) {
                    TimeUnit.NANOSECONDS.timedWait(this, remaining);
                    if (this.count < this.items.length) {
                        break;
                    }
                    remaining = deadline - System.nanoTime();
                    if (remaining <= 0L) {
                        return false;
                    }
                }
            }
            this.items[this.tail] = frame;
            if (++this.tail == this.items.length) {
                this.tail = 0;
            }
            this.count++;
            this.notifyAll();
            return true;
        }

        synchronized Frame poll() {
            if (this.count == 0) {
                return null;
            }
            final Frame frame = this.items[this.head];
            this.items[this.head] = null;
            if (++this.head == this.items.length) {
                this.head = 0;
            }
            this.count--;
            this.notifyAll();
            return frame;
        }

        synchronized Frame poll(final long timeout, final TimeUnit unit)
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

        synchronized int size() {
            return this.count;
        }
    }

    /**
     * The capture's start, rate and frame size, as the recorder writes them: {@code t0Us fps width
     * height}.
     */
    record Clock(long startUs, int framesPerSecond, int width, int height) {
        static Clock parse(final String text) {
            final String[] fields = text.strip().split("\\s+");
            if (fields.length != 4) {
                throw new IllegalArgumentException(
                        "Expected 't0Us fps width height' in the capture clock, not " + text);
            }
            return new Clock(
                    Long.parseLong(fields[0]),
                    Integer.parseInt(fields[1]),
                    Integer.parseInt(fields[2]),
                    Integer.parseInt(fields[3]));
        }
    }

    /**
     * Says when a check that runs every frame should look again, at most once per {@code
     * intervalNanos}.
     */
    static final class Poll {
        private final long intervalNanos;
        private long nextNanos = Long.MIN_VALUE;

        Poll(final long intervalNanos) {
            this.intervalNanos = intervalNanos;
        }

        boolean due(final long nowNanos) {
            if (this.nextNanos != Long.MIN_VALUE && nowNanos - this.nextNanos < 0) {
                return false;
            }
            this.nextNanos = nowNanos + this.intervalNanos;
            return true;
        }
    }

    private static long epochMicros() {
        final Instant now = Instant.now();
        return now.getEpochSecond() * 1_000_000L + now.getNano() / 1000L;
    }

    private static Path path(final String suffix) {
        final String value = System.getenv(PREFIX + suffix);
        return value == null || value.isBlank() ? null : Path.of(value);
    }
}
