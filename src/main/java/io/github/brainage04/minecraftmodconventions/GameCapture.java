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
 * Records the game's own picture: each frame is copied out of the main render target before it is presented, the
 * way vanilla's screenshot and Tracy frame capture read it ({@code Screenshot.java:76-130},
 * {@code TracyFrameCapture.java:65-110} in the 26.3 sources), and written as raw RGBA to the recorder's ffmpeg. The
 * copy is asynchronous: the GPU fills a mappable buffer, and a fenced task marks it ready a frame or two later.
 *
 * <p>Each presented picture owns one output slot. Audio and the client timer advance by the same fixed frame
 * interval, so a slow render delays capture work rather than adding repeated pictures to the output.
 */
public final class GameCapture {
    private static final String PREFIX = "CLIENT_GAMETEST_RECORDING_";
    private static final Path CLOCK = path("CAPTURE_CLOCK");
    private static final Path VIDEO = path("CAPTURE_VIDEO");
    /** Where the writer records, for each video slot, the id of the caption drawn into the picture that fills it. */
    private static final Path CAPTIONS = path("CAPTURE_CAPTIONS");
    /** Copies in flight: the GPU finishes a copy a frame or two after it is issued. */
    private static final int BUFFERS = 4;
    /** Frames waiting for the writer before capture waits for FIFO backpressure. */
    static final int QUEUED_FRAMES = 3;
    /** Extra pooled frames beyond the queue: one being filled by readback, one being written by the writer. */
    static final int POOL_EXTRA_FRAMES = 2;
    private static final long WRITER_WAIT_SECONDS = 10L;
    /** The main target's format: four bytes a pixel, which is what the copy buffers and ffmpeg's rgba read. */
    private static final int BYTES_PER_PIXEL = 4;
    private static final long CLOCK_POLL_NANOS = 50_000_000L;
    private static final Object LOCK = new Object();
    private static final Poll CLOCK_POLL = new Poll(CLOCK_POLL_NANOS);
    private static final AtomicReference<String> FIRST_FAILURE = new AtomicReference<>();

    private static volatile GameCapture active;
    /** Why this run cannot capture the game at all; reported once, then never retried. */
    private static volatile String startFailure;

    private final Clock clock;
    private long timerBaseMillis = Long.MIN_VALUE;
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
    /** Set when the writer sees the pipe close: the recording has ended and no more frames are wanted. */
    private volatile boolean stopped;

    private GameCapture(Clock clock) {
        this.clock = clock;
        long size = (long) clock.width() * clock.height() * BYTES_PER_PIXEL;
        for (int i = 0; i < BUFFERS; i++) {
            buffers[i] = RenderSystem.getDevice().createBuffer(() -> "Recording capture", GpuBuffer.USAGE_MAP_READ | GpuBuffer.USAGE_COPY_DST, size);
        }
        for (int i = 0; i < QUEUED_FRAMES + POOL_EXTRA_FRAMES; i++) {
            spare.add(new Frame(new byte[(int) size]));
        }
        writer = new Thread(this::write, "Recording capture writer");
        writer.setDaemon(true);
        writer.start();
    }

    /** True when the recorder captures the game's own picture and sound instead of grabbing the screen. */
    public static boolean isEnabled() {
        return CLOCK != null && VIDEO != null;
    }

    /** Captures one picture and its audio interval immediately before presentation, on the render thread. */
    public static void beforePresent(RenderTarget target) {
        int captionId = ClientGameTestRecordingHud.consumeDrawnCaptionId();
        GameCapture capture = capture();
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
        GpuTexture texture = target.getColorTexture();
        if (texture == null) {
            return;
        }
        if (target.width != capture.clock.width() || target.height != capture.clock.height()) {
            capture.fail("The client's frame is " + target.width + "x" + target.height + ", not the recording's "
                    + capture.clock.width() + "x" + capture.clock.height());
            return;
        }
        String formatProblem = captureFormatProblem(texture.getFormat().blockSize());
        if (formatProblem != null) {
            capture.fail(formatProblem);
            return;
        }
        long index = capture.presentationIndex;
        GameCaptureAudio.renderFrame(index, capture.clock.framesPerSecond());
        capture.frame(texture, captionId);
        capture.presentationIndex++;
    }

    /** Adds the capture's counts to the recording's boundary evidence; nothing when the game is not captured. */
    public static void describe(Properties evidence) {
        GameCapture capture;
        synchronized (LOCK) {
            capture = active;
        }
        if (capture == null) {
            return;
        }
        synchronized (capture) {
            evidence.setProperty("gameCaptureFrames", Long.toString(capture.frameCount));
            evidence.setProperty("gameCaptureDroppedFrames", Long.toString(capture.dropped));
            evidence.setProperty("gameCaptureReadbackMsMean", String.format(java.util.Locale.ROOT, "%.3f",
                    capture.readbacks == 0 ? 0.0 : capture.readbackNanosTotal / 1e6 / capture.readbacks));
            evidence.setProperty("gameCaptureReadbackMsMax", String.format(java.util.Locale.ROOT, "%.3f",
                    capture.readbackNanosMax / 1e6));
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
            Clock clock = readClock(CLOCK);
            if (clock == null) {
                return null;
            }
            String backendProblem = backendProblem(RenderSystem.getDevice().getDeviceInfo().backendName());
            if (backendProblem != null) {
                startFailure = backendProblem;
                recordFailure(startFailure);
                return null;
            }
            active = new GameCapture(clock);
            String firstFailure = FIRST_FAILURE.get();
            if (firstFailure != null) {
                active.failure = firstFailure;
            }
            GameCaptureAudio.startWriting(active.clock.startUs());
            return active;
        }
    }

    /**
     * The capture clock in {@code file}, or null when it is not there whole yet. The recorder replaces the file in
     * one move, but a poll may still catch it missing, empty or part-read, and the next poll must retry: an exception
     * here would be thrown out of {@code Minecraft.renderFrame} on the render thread and crash the client.
     */
    static Clock readClock(Path file) {
        String text;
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
        GameCapture capture = active;
        return capture == null ? epochMicros()
                : capture.clock.startUs() + capture.presentationIndex * 1_000_000L / capture.clock.framesPerSecond();
    }

    public static long frameEndExclusiveUs() {
        GameCapture capture = active;
        return capture == null ? epochMicros()
                : capture.clock.startUs() + (capture.presentationIndex + 1) * 1_000_000L / capture.clock.framesPerSecond();
    }

    public static long gameTimeMillis(long realMillis) {
        GameCapture capture = capture();
        if (capture == null) {
            return realMillis;
        }
        if (capture.timerBaseMillis == Long.MIN_VALUE) {
            capture.timerBaseMillis = realMillis - capture.presentationIndex * 1000L / capture.clock.framesPerSecond();
        }
        return capture.timerBaseMillis + capture.presentationIndex * 1000L / capture.clock.framesPerSecond();
    }


    private synchronized void frame(GpuTexture texture, int captionId) {
        if (stopped) {
            return;
        }
        for (int pass = 0; pass < BUFFERS; pass++) {
            int oldest = -1;
            for (int i = 0; i < BUFFERS; i++) {
                if (states[i] != 0 && (oldest < 0 || issued[i] < issued[oldest])) {
                    oldest = i;
                }
            }
            if (oldest < 0 || states[oldest] != 2) {
                break;
            }
            hand(oldest);
        }
        int slot = -1;
        for (int i = 0; i < BUFFERS; i++) {
            if (states[i] == 0) {
                slot = i;
                break;
            }
        }
        frameCount++;
        if (slot < 0) {
            dropped++;
            fail("The recording GPU readback queue filled.");
            return;
        }
        int index = slot;
        states[index] = 1;
        captionIds[index] = captionId;
        issued[index] = frameCount;
        RenderSystem.getDevice().createCommandEncoder().copyTextureToBuffer(texture, buffers[index], 0L, () -> {
            synchronized (this) {
                states[index] = 2;
            }
        }, 0);
    }

    private void hand(int index) {
        // The pool covers the bounded queue, its writer and this serialized producer.
        Frame frame = spare.poll();
        long start = System.nanoTime();
        try (GpuBufferSlice.MappedView view = buffers[index].map(true, false)) {
            view.data().get(0, frame.bytes);
        }
        long took = System.nanoTime() - start;
        readbacks++;
        readbackNanosTotal += took;
        readbackNanosMax = Math.max(readbackNanosMax, took);
        frame.captionId = captionIds[index];
        try {
            if (!frames.offer(frame, WRITER_WAIT_SECONDS, TimeUnit.SECONDS)) {
                spare.add(frame);
                dropped++;
                fail("The recording video writer stopped accepting frames.");
            }
        } catch (InterruptedException exception) {
            spare.add(frame);
            Thread.currentThread().interrupt();
            fail("Interrupted while waiting for the recording video writer.");
        }
        states[index] = 0;
    }

    private void write() {
        long periodNanos = 1_000_000_000L / clock.framesPerSecond();
        try (OutputStream out = new FileOutputStream(VIDEO.toFile());
                OutputStream captionOut = CAPTIONS == null ? OutputStream.nullOutputStream()
                        : new FileOutputStream(CAPTIONS.toFile())) {
            writeFrames(frames, spare, out, captionOut, periodNanos, this::slotWritten);
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
        } catch (IOException exception) {
            // The recorder stops ffmpeg once it has the video it needs, which closes the pipe under the writer;
            // a capture that ends early fails in the recorder, which sees the video stop.
            System.out.println("[CLIENT_GAMETEST_RECORDING] The capture pipe closed: " + exception.getMessage());
        } finally {
            stopped = true;
        }
    }

    private void slotWritten() {
        slotsWritten++;
    }

    static void writeFrames(FrameRing frames, FrameRing spare, OutputStream out, OutputStream captionOut,
            long periodNanos, Runnable onSlotWritten) throws IOException, InterruptedException {
        CaptionRecord captions = new CaptionRecord(captionOut);
        while (true) {
            Frame frame = frames.poll(periodNanos, TimeUnit.NANOSECONDS);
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
     * Why a frame whose format has {@code blockSize} bytes a pixel cannot be captured, or null. The copy buffers
     * hold four bytes a pixel and ffmpeg is told {@code rgba}, the main target's format ({@code MainTarget.java:18}
     * in the 26.3 sources) and the size vanilla's screenshot asks the format for ({@code Screenshot.java:85}).
     */
    static String captureFormatProblem(int blockSize) {
        if (blockSize == BYTES_PER_PIXEL) {
            return null;
        }
        return "The client's frame is " + blockSize + " bytes a pixel, and the recording reads "
                + BYTES_PER_PIXEL + " (RGBA8): this graphics format is not one the capture can record.";
    }

    /**
     * Why the capture cannot run on the graphics backend the client uses, or null on the one it was verified on.
     * The copy reads the main target's rows and the video flips them ({@code vflip}), which is GL's bottom-up
     * order and what vanilla's screenshot does ({@code Screenshot.java:102} in the 26.3 sources). No Vulkan run
     * has checked what {@code VulkanCommandEncoder.copyTextureToBuffer} hands back, so a game take refuses a
     * backend it has not been tried on instead of shipping a picture that may be upside down.
     */
    static String backendProblem(String backendName) {
        if ("OpenGL".equals(backendName)) {
            return null;
        }
        return "The game capture runs only on OpenGL, and this client renders through "
                + (backendName == null || backendName.isBlank() ? "a backend with no name" : backendName)
                + ": its frames are flipped assuming GL's row order, which no Vulkan run has checked. Record with "
                + "GTR_RECORDING_CAPTURE=x11grab, or run the client on OpenGL.";
    }

    private void fail(String message) {
        recordFailure(message);
    }

    /** Prints the reason on the recorder's failure line, which fails the take with it. */
    static void recordFailure(String message) {
        if (!FIRST_FAILURE.compareAndSet(null, message)) {
            return;
        }
        GameCapture capture = active;
        if (capture == null) {
            startFailure = message;
        } else {
            capture.failure = message;
        }
        // The recorder reads this line from the client's output; see RecordClientGameTestTask.CAPTURE_FAILURE_LINE.
        System.err.println("[CLIENT_GAMETEST_RECORDING] CAPTURE_FAILURE: " + message);
    }

    static final class Frame {
        final byte[] bytes;
        int captionId;

        Frame(byte[] bytes) {
            this.bytes = bytes;
        }
    }

    /**
     * Bounded FIFO ring of pooled {@link Frame} entries guarded by its own monitor. Using {@code synchronized} with
     * {@code Object.wait}/{@code notifyAll} avoids AQS {@code ConditionNode}/{@code ExclusiveNode} allocations on
     * per-frame blocking while preserving finite backpressure and non-spinning timeouts.
     */
    static final class FrameRing {
        private final Frame[] items;
        private int head;
        private int tail;
        private int count;

        FrameRing(int capacity) {
            this.items = new Frame[capacity];
        }

        synchronized void add(Frame frame) {
            if (count == items.length) {
                throw new IllegalStateException("Frame ring is full.");
            }
            items[tail] = frame;
            if (++tail == items.length) {
                tail = 0;
            }
            count++;
            notifyAll();
        }

        synchronized boolean offer(Frame frame, long timeout, TimeUnit unit) throws InterruptedException {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            if (count == items.length) {
                long remaining = unit.toNanos(timeout);
                if (remaining <= 0L) {
                    return false;
                }
                long deadline = System.nanoTime() + remaining;
                while (count == items.length) {
                    TimeUnit.NANOSECONDS.timedWait(this, remaining);
                    if (count < items.length) {
                        break;
                    }
                    remaining = deadline - System.nanoTime();
                    if (remaining <= 0L) {
                        return false;
                    }
                }
            }
            items[tail] = frame;
            if (++tail == items.length) {
                tail = 0;
            }
            count++;
            notifyAll();
            return true;
        }

        synchronized Frame poll() {
            if (count == 0) {
                return null;
            }
            Frame frame = items[head];
            items[head] = null;
            if (++head == items.length) {
                head = 0;
            }
            count--;
            notifyAll();
            return frame;
        }

        synchronized Frame poll(long timeout, TimeUnit unit) throws InterruptedException {
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            if (count == 0) {
                long remaining = unit.toNanos(timeout);
                if (remaining <= 0L) {
                    return null;
                }
                long deadline = System.nanoTime() + remaining;
                while (count == 0) {
                    TimeUnit.NANOSECONDS.timedWait(this, remaining);
                    if (count > 0) {
                        break;
                    }
                    remaining = deadline - System.nanoTime();
                    if (remaining <= 0L) {
                        return null;
                    }
                }
            }
            return poll();
        }

        synchronized int size() {
            return count;
        }
    }

    /** The capture's start, rate and frame size, as the recorder writes them: {@code t0Us fps width height}. */
    record Clock(long startUs, int framesPerSecond, int width, int height) {
        static Clock parse(String text) {
            String[] fields = text.strip().split("\\s+");
            if (fields.length != 4) {
                throw new IllegalArgumentException("Expected 't0Us fps width height' in the capture clock, not " + text);
            }
            return new Clock(Long.parseLong(fields[0]), Integer.parseInt(fields[1]), Integer.parseInt(fields[2]),
                    Integer.parseInt(fields[3]));
        }

    }

    /** Says when a check that runs every frame should look again, at most once per {@code intervalNanos}. */
    static final class Poll {
        private final long intervalNanos;
        private long nextNanos = Long.MIN_VALUE;

        Poll(long intervalNanos) {
            this.intervalNanos = intervalNanos;
        }

        boolean due(long nowNanos) {
            if (nextNanos != Long.MIN_VALUE && nowNanos - nextNanos < 0) {
                return false;
            }
            nextNanos = nowNanos + intervalNanos;
            return true;
        }
    }

    private static long epochMicros() {
        Instant now = Instant.now();
        return now.getEpochSecond() * 1_000_000L + now.getNano() / 1000L;
    }

    private static Path path(String suffix) {
        String value = System.getenv(PREFIX + suffix);
        return value == null || value.isBlank() ? null : Path.of(value);
    }
}
