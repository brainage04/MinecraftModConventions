package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.renderpearl.api.buffers.GpuBuffer;
import com.mojang.renderpearl.api.buffers.GpuBufferSlice;
import com.mojang.renderpearl.api.textures.GpuTexture;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.channels.WritableByteChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.time.Instant;
import java.util.OptionalInt;
import java.util.Properties;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.IntConsumer;

public final class GameCapture {
    private static final String PREFIX = "CLIENT_GAMETEST_RECORDING_";
    private static final Path CLOCK = path("CAPTURE_CLOCK");
    private static final Path VIDEO = path("CAPTURE_VIDEO");

    private static final Path CAPTIONS = path("CAPTURE_CAPTIONS");

    static final int QUEUED_FRAMES = 3;

    private static final int BUFFERS = QUEUED_FRAMES + 5;

    private static final int FREE = 0;
    private static final int COPYING = 1;
    private static final int COPIED = 2;
    private static final int WRITING = 3;

    private static final long WRITER_WAIT_SECONDS = 10L;

    private static final int BYTES_PER_PIXEL = 4;

    private static final long CLOCK_POLL_NANOS = 50_000_000L;
    private static final Object LOCK = new Object();
    private static final Poll CLOCK_POLL = new Poll(CLOCK_POLL_NANOS);
    private static final AtomicReference<String> FIRST_FAILURE = new AtomicReference<>();

    private static volatile GameCapture active;

    private static volatile String startFailure;

    private static long renderedGameMillis;

    private final Clock clock;
    private final PictureRate pictureRate;
    private final Object timerLock = new Object();
    private volatile long timerBaseMillis = Long.MIN_VALUE;
    private volatile long presentationIndex;
    private final GpuBuffer[] buffers = new GpuBuffer[BUFFERS];
    private final int[] states = new int[BUFFERS];
    private final int[] captionIds = new int[BUFFERS];
    private final long[] issued = new long[BUFFERS];
    private final GpuBufferSlice.MappedView[] views = new GpuBufferSlice.MappedView[BUFFERS];
    private final Frame[] slots = new Frame[BUFFERS];
    private final FrameRing written = new FrameRing(BUFFERS);
    private final FrameRing frames = new FrameRing(QUEUED_FRAMES);
    private final IntConsumer releaseSlot = this::release;
    private final Thread writer;
    private long frameCount;
    private long dropped;
    private long readbacks;
    private long readbackNanosTotal;
    private long readbackNanosMax;
    private volatile long slotsWritten;
    private volatile String failure;

    private volatile boolean stopped;

    private GameCapture(final Clock clock) {
        this.clock = clock;
        this.pictureRate = new PictureRate(clock.framesPerSecond());
        final long size = (long) clock.width() * clock.height() * BYTES_PER_PIXEL;
        for (int i = 0; i < BUFFERS; i++) {
            this.buffers[i] =
                    RenderSystem.getDevice()
                            .createBuffer(
                                    () -> "Recording capture",
                                    GpuBuffer.USAGE_MAP_READ
                                            | GpuBuffer.USAGE_HINT_CLIENT_STORAGE
                                            | GpuBuffer.USAGE_COPY_DST,
                                    size);
            this.slots[i] = new Frame(i);
        }
        this.writer = new Thread(this::write, "Recording capture writer");
        this.writer.setDaemon(true);
        this.writer.start();
    }

    public static boolean isEnabled() {
        return CLOCK != null && VIDEO != null;
    }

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
            capture.releaseWritten();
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

    /** The recording's clock in nanoseconds, or the real one while nothing records. */
    static long nanos() {
        return active == null ? System.nanoTime() : TimeUnit.MICROSECONDS.toNanos(timeUs());
    }

    static boolean isCapturing() {
        final GameCapture capture = active;
        return capture != null && !capture.stopped && capture.failure == null;
    }

    static long frameNanos() {
        return TimeUnit.SECONDS.toNanos(1) / active.clock.framesPerSecond();
    }

    /** {@code Util.getMillis} during a recording, so that what the game animates by it runs at the film's speed. */
    public static long filmMillis(final long realMillis) {
        final GameCapture capture = active;
        return capture == null || capture.timerBaseMillis == Long.MIN_VALUE
                ? realMillis
                : capture.timerBaseMillis
                        + capture.presentationIndex * 1000L / capture.clock.framesPerSecond();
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

    /** The time for the game's next picture. A picture shown again keeps the time of the one before. */
    public static long advanceGameTime(final long realMillis) {
        renderedGameMillis = gameTimeMillis(realMillis);
        return renderedGameMillis;
    }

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
        this.releaseWritten();
        for (int pass = 0; pass < BUFFERS && !this.stopped; pass++) {
            int oldest = -1;
            for (int i = 0; i < BUFFERS; i++) {
                if ((this.states[i] == COPYING || this.states[i] == COPIED) && (oldest < 0 || this.issued[i] < this.issued[oldest])) {
                    oldest = i;
                }
            }
            if (oldest < 0 || this.states[oldest] != COPIED) {
                break;
            }
            this.hand(oldest);
        }
        int slot = -1;
        for (int i = 0; i < BUFFERS; i++) {
            if (this.states[i] == FREE) {
                slot = i;
                break;
            }
        }
        this.frameCount++;
        if (slot < 0) {
            this.dropped++;
            this.pictureRate.dropped();
            this.fail("The recording GPU readback queue filled.");
            return;
        }
        this.pictureRate.presented(renderedGameMillis);
        final int index = slot;
        this.states[index] = COPYING;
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
                                this.states[index] = COPIED;
                            }
                        },
                        0);
    }

    /** The writer reads the mapped buffer itself, so the buffer stays mapped until the picture is written. */
    private void hand(final int index) {
        final Frame frame = this.slots[index];
        final long start = System.nanoTime();
        this.views[index] = this.buffers[index].map(true, false);
        final long took = System.nanoTime() - start;
        this.readbacks++;
        this.readbackNanosTotal += took;
        this.readbackNanosMax = Math.max(this.readbackNanosMax, took);
        frame.pixels = this.views[index].data();
        frame.captionId = this.captionIds[index];
        this.states[index] = WRITING;
        try {
            if (this.frames.offer(frame, WRITER_WAIT_SECONDS, TimeUnit.SECONDS)) {
                return;
            }
            this.dropped++;
            this.fail("The recording video writer stopped accepting frames.");
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            this.fail("Interrupted while waiting for the recording video writer.");
        }
        this.release(index);
    }

    private synchronized void releaseWritten() {
        releaseWritten(this.written, this.frames, this.stopped, this.releaseSlot);
    }

    /** A stopped writer makes room, so that the game does not wait for it with a picture in hand. */
    static void abandonQueue(final FrameRing frames, final FrameRing written) {
        for (Frame left = frames.poll(); left != null; left = frames.poll()) {
            written.add(left);
        }
    }

    /** The game may have queued one more picture just after the writer stopped. */
    static void releaseWritten(
            final FrameRing written,
            final FrameRing frames,
            final boolean writerStopped,
            final IntConsumer release) {
        if (writerStopped) {
            abandonQueue(frames, written);
        }
        for (Frame done = written.poll(); done != null; done = written.poll()) {
            release.accept(done.slot);
        }
    }

    private void release(final int index) {
        this.slots[index].pixels = null;
        this.views[index].close();
        this.views[index] = null;
        this.states[index] = FREE;
    }

    /** Empty for a recording of the screen, which does not see the game's pictures one by one. */
    static OptionalInt pictureFps() {
        final GameCapture capture = active;
        return capture == null ? OptionalInt.empty() : OptionalInt.of(capture.pictureRate.fps());
    }

    /** The pictures of the last second that the game rendered for a point in time of their own. */
    static final class PictureRate {
        private final boolean[] fresh;
        private int index;
        private int seen;
        private int count;
        private long previous = Long.MIN_VALUE;

        PictureRate(final int framesPerSecond) {
            this.fresh = new boolean[framesPerSecond];
        }

        void presented(final long gameMillis) {
            this.add(gameMillis != this.previous);
            this.previous = gameMillis;
        }

        void dropped() {
            this.add(false);
        }

        private void add(final boolean isFresh) {
            if (this.fresh[this.index] != isFresh) {
                this.count += isFresh ? 1 : -1;
                this.fresh[this.index] = isFresh;
            }
            this.index = (this.index + 1) % this.fresh.length;
            this.seen = Math.min(this.seen + 1, this.fresh.length);
        }

        /** Before a whole second has passed, the rate of the pictures so far. */
        int fps() {
            return this.seen == 0 ? 0 : Math.round((float) this.count * this.fresh.length / this.seen);
        }
    }

    private void write() {
        final long periodNanos = 1_000_000_000L / this.clock.framesPerSecond();
        try (FileChannel out = FileChannel.open(VIDEO, StandardOpenOption.WRITE);
                OutputStream captionOut =
                        CAPTIONS == null
                                ? OutputStream.nullOutputStream()
                                : new FileOutputStream(CAPTIONS.toFile())) {
            writeFrames(this.frames, this.written, out, captionOut, periodNanos, this::slotWritten);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (IOException exception) {
            System.out.println(
                    "[CLIENT_GAMETEST_RECORDING] The capture pipe closed: "
                            + exception.getMessage());
        } finally {
            this.stopped = true;
            abandonQueue(this.frames, this.written);
        }
    }

    private void slotWritten() {
        this.slotsWritten++;
    }

    static void writeFrames(
            final FrameRing frames,
            final FrameRing written,
            final WritableByteChannel out,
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
                while (frame.pixels.hasRemaining()) {
                    out.write(frame.pixels);
                }
                captions.append(frame.captionId);
                onSlotWritten.run();
            } finally {
                written.add(frame);
            }
        }
    }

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
        System.err.println("[CLIENT_GAMETEST_RECORDING] CAPTURE_FAILURE: " + message);
    }

    static final class Frame {
        final int slot;
        ByteBuffer pixels;
        int captionId;

        Frame(final int slot) {
            this.slot = slot;
        }
    }

    // synchronized + wait/notifyAll avoids AQS node allocations on per-frame blocking.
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
