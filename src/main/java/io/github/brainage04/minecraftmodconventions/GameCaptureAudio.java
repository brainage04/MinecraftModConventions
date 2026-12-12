package io.github.brainage04.minecraftmodconventions;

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
import java.util.Properties;
import java.util.concurrent.locks.LockSupport;

public final class GameCaptureAudio {
    public static final int SAMPLE_RATE = 48_000;
    private static final int CHANNELS = 2;
    private static final int BYTES_PER_FRAME = CHANNELS * Short.BYTES;
    private static final long INTERVAL_NANOS = 5_000_000L;
    private static final Path AUDIO = path("CAPTURE_AUDIO");
    private static final Object LOCK = new Object();
    private static final Object WRITE_LOCK = new Object();

    private static Thread renderer;
    private static volatile boolean running;
    private static boolean stuck;
    private static volatile long startUs = Long.MIN_VALUE;
    private static OutputStream out;
    // Volatile read without WRITE_LOCK so test thread does not block behind ffmpeg pipe writes.
    private static volatile long writtenFrames;
    private static volatile long silentFrames;

    private GameCaptureAudio() {}

    public static boolean isEnabled() {
        return GameCapture.isEnabled() && AUDIO != null;
    }

    public static IntBuffer loopbackAttributes(IntBuffer attributes, IntBuffer memory) {
        memory.put(SOFTLoopback.ALC_FORMAT_CHANNELS_SOFT).put(SOFTLoopback.ALC_STEREO_SOFT);
        memory.put(SOFTLoopback.ALC_FORMAT_TYPE_SOFT).put(SOFTLoopback.ALC_SHORT_SOFT);
        memory.put(ALC10.ALC_FREQUENCY).put(SAMPLE_RATE);
        for (int i = attributes.position(); i < attributes.limit() && attributes.get(i) != 0; i += 2) {
            memory.put(attributes.get(i)).put(attributes.get(i + 1));
        }
        return memory.put(0).flip();
    }

    public static int loopbackAttributeCapacity(IntBuffer attributes) {
        return attributes.remaining() + 7;
    }

    public static long openDevice() {
        long device = SOFTLoopback.alcLoopbackOpenDeviceSOFT((CharSequence) null);
        if (device != 0 && !SOFTLoopback.alcIsRenderFormatSupportedSOFT(device, SAMPLE_RATE,
                SOFTLoopback.ALC_STEREO_SOFT, SOFTLoopback.ALC_SHORT_SOFT)) {
            ALC10.alcCloseDevice(device);
            return 0;
        }
        return device;
    }

    public static IllegalStateException loopbackUnavailable() {
        String message = "Failed to open OpenAL device: the recording renders the game's own mix through an OpenAL"
                + " Soft loopback device (ALC_SOFT_loopback), and this libopenal does not offer one. Record with"
                + " GTR_RECORDING_CAPTURE=x11grab, whose sound comes from a PulseAudio sink's monitor, or use a"
                + " libopenal built with the extension.";
        System.err.println("[CLIENT_GAMETEST_RECORDING] CAPTURE_FAILURE: " + message);
        return new IllegalStateException(message);
    }

    public static void deviceOpened(long device) {
        synchronized (LOCK) {
            stopRendering();
            if (stuck) {
                return;
            }
            running = true;
            renderer = new Thread(() -> render(device), "Recording sound");
            renderer.setDaemon(true);
            renderer.start();
        }
        System.out.println("[CLIENT_GAMETEST_RECORDING] Game sound renders into the recording through an OpenAL loopback device");
    }

    public static void deviceClosing() {
        synchronized (LOCK) {
            stopRendering();
        }
    }

    static void startWriting(long captureStartUs) {
        startUs = captureStartUs;
    }

    static void describe(Properties evidence) {
        if (startUs == Long.MIN_VALUE) {
            return;
        }
        evidence.setProperty("gameSoundFramesWritten", Long.toString(writtenFrames));
        evidence.setProperty("gameSoundSilentFrames", Long.toString(silentFrames));
    }

    private static void stopRendering() {
        running = false;
        if (renderer != null) {
            try {
                // Bounded wait on daemon writer: out.write may block on a full pipe and hang JVM shutdown.
                renderer.join(1000L);
            } catch (InterruptedException exception) {
                Thread.currentThread().interrupt();
            }
            if (renderer.isAlive()) {
                stuck = true;
                System.out.println("[CLIENT_GAMETEST_RECORDING] The sound writer did not stop within a second.");
                return;
            }
            renderer = null;
        }
    }

    private static void render(long device) {
        long renderStartUs = epochMicros();
        long renderStartNanos = System.nanoTime();
        ByteBuffer buffer = MemoryUtil.memAlloc(SAMPLE_RATE * BYTES_PER_FRAME);
        byte[] bytes = new byte[buffer.capacity()];
        long rendered = 0;
        long offset = Long.MIN_VALUE;
        boolean writing = true;
        try {
            while (running) {
                long due = (System.nanoTime() - renderStartNanos) * SAMPLE_RATE / 1_000_000_000L;
                while (rendered < due) {
                    int count = (int) Math.min(due - rendered, SAMPLE_RATE);
                    buffer.clear();
                    SOFTLoopback.alcRenderSamplesSOFT(device, buffer, count);
                    long first = rendered;
                    rendered += count;
                    long captureStart = startUs;
                    if (!writing || captureStart == Long.MIN_VALUE || AUDIO == null) {
                        continue;
                    }
                    if (offset == Long.MIN_VALUE) {
                        offset = SoundClock.frameIndex(renderStartUs, captureStart);
                    }
                    try {
                        write(buffer, bytes, count, offset + first);
                    } catch (IOException exception) {
                        System.out.println("[CLIENT_GAMETEST_RECORDING] The sound pipe closed: " + exception.getMessage());
                        writing = false;
                    }
                }
                LockSupport.parkNanos(INTERVAL_NANOS);
            }
        } finally {
            MemoryUtil.memFree(buffer);
        }
    }

    private static void write(ByteBuffer buffer, byte[] bytes, int count, long firstIndex) throws IOException {
        synchronized (WRITE_LOCK) {
            if (out == null) {
                out = new FileOutputStream(AUDIO.toFile());
            }
            long gap = firstIndex - writtenFrames;
            if (gap > 0) {
                byte[] silence = new byte[(int) Math.min(gap, SAMPLE_RATE) * BYTES_PER_FRAME];
                for (long left = gap; left > 0; left -= SAMPLE_RATE) {
                    out.write(silence, 0, (int) Math.min(left, SAMPLE_RATE) * BYTES_PER_FRAME);
                }
                writtenFrames += gap;
                silentFrames += gap;
            }
            long skip = writtenFrames - firstIndex;
            if (skip >= count) {
                return;
            }
            int length = (count - (int) skip) * BYTES_PER_FRAME;
            buffer.get((int) skip * BYTES_PER_FRAME, bytes, 0, length);
            out.write(bytes, 0, length);
            writtenFrames += count - skip;
        }
    }

    static final class SoundClock {
        private SoundClock() {}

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
