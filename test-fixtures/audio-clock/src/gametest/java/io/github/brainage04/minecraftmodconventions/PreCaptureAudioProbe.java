package io.github.brainage04.minecraftmodconventions;

import java.lang.reflect.Field;
import java.nio.ShortBuffer;
import java.util.Locale;
import java.util.concurrent.TimeUnit;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.system.MemoryUtil;

public final class PreCaptureAudioProbe {
    private static final boolean ENABLED = Boolean.parseBoolean(System.getenv("AUDIO_CLOCK_PRECAPTURE"));
    private static final boolean LATE = "late".equals(System.getenv("AUDIO_CLOCK_PRECAPTURE_MODE"));
    private static final int STALL_MS = 500;
    private static final int MILLIS_PER_SECOND = 1_000;
    private static final double NANOS_PER_MILLI = 1_000_000.0;
    private static final int DURATION_MS = 100;
    private static final int TONE_HZ = 1_000;
    private static final int AMPLITUDE_DIVISOR = 4;
    private static int source;
    private static int soundBuffer;
    private static long startedNanos;
    private static long stalledNanos;
    private static long catchupStartedNanos;
    private static long catchupNanos;
    private static boolean playingProbe;
    private static boolean capturing;

    private PreCaptureAudioProbe() {}

    public static void opened() {
        if (!ENABLED || LATE) return;
        createSource();
        playSource();
    }

    private static void createSource() {
        GameCaptureAudio.runOnExecutor(() -> {
            int frames = GameCaptureAudio.SAMPLE_RATE * DURATION_MS / MILLIS_PER_SECOND;
            ShortBuffer samples = MemoryUtil.memAllocShort(frames);
            try {
                for (int i = 0; i < frames; i++) {
                    samples.put(i, (short) (Short.MAX_VALUE / AMPLITUDE_DIVISOR
                            * Math.sin(2 * Math.PI * TONE_HZ * i / GameCaptureAudio.SAMPLE_RATE)));
                }
                soundBuffer = AL10.alGenBuffers();
                AL10.alBufferData(soundBuffer, AL10.AL_FORMAT_MONO16, samples, GameCaptureAudio.SAMPLE_RATE);
                source = AL10.alGenSources();
                AL10.alSourcei(source, AL10.AL_BUFFER, soundBuffer);
                if (AL10.alGetError() != AL10.AL_NO_ERROR) {
                    throw new IllegalStateException("Could not create pre-capture finite sound");
                }
            } finally {
                MemoryUtil.memFree(samples);
            }
        });
    }

    private static void playSource() {
        GameCaptureAudio.runOnExecutor(() -> {
            catchupNanos = 0;
            playingProbe = true;
            try {
                GameCaptureAudio.playSource(source);
                startedNanos = System.nanoTime();
            } finally {
                playingProbe = false;
            }
            if (AL10.alGetError() != AL10.AL_NO_ERROR) {
                throw new IllegalStateException("Could not start pre-capture finite sound");
            }
        });
    }

    public static void beforeSourceMutationHead() {
        if (playingProbe) catchupStartedNanos = System.nanoTime();
    }

    public static void beforeSourceMutationReturn() {
        if (playingProbe) catchupNanos += System.nanoTime() - catchupStartedNanos;
    }

    public static void starting() {
        if (!ENABLED) return;
        if (LATE) {
            createSource();
            GameCaptureAudio.advanceUncaptured();
            stalledNanos = System.nanoTime();
            try {
                TimeUnit.MILLISECONDS.sleep(STALL_MS);
            } catch (InterruptedException failure) {
                Thread.currentThread().interrupt();
                throw new IllegalStateException("Interrupted pre-capture presentation stall", failure);
            }
            playSource();
            return;
        }
        if (source == 0) return;
        GameCaptureAudio.runOnExecutor(() -> {
            try {
                Field field = GameCaptureAudio.class.getDeclaredField("PIPE_STATE");
                field.setAccessible(true);
                GameCaptureAudio.PipeState state = (GameCaptureAudio.PipeState) field.get(null);
                System.out.printf(Locale.ROOT,
                        "[PRE_CAPTURE_BEGIN] state=%d offset=%d elapsed_ms=%.3f written=%d%n",
                        AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE),
                        AL10.alGetSourcei(source, AL11.AL_SAMPLE_OFFSET),
                        (System.nanoTime() - startedNanos) / NANOS_PER_MILLI, state.writtenFrames);
                capturing = true;
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException(failure);
            }
        });
    }

    public static void activated() {
        if (!ENABLED || !LATE || source == 0) return;
        GameCaptureAudio.runOnExecutor(() -> {
            try {
                Field field = GameCaptureAudio.class.getDeclaredField("PIPE_STATE");
                field.setAccessible(true);
                GameCaptureAudio.PipeState state = (GameCaptureAudio.PipeState) field.get(null);
                long now = System.nanoTime();
                System.out.printf(Locale.ROOT,
                        "[PRE_CAPTURE_LATE_BEGIN] state=%d offset=%d source_age_ms=%.3f stall_ms=%.3f written=%d total_samples=%d sample_rate=%d catchup_ms=%.3f%n",
                        AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE),
                        AL10.alGetSourcei(source, AL11.AL_SAMPLE_OFFSET),
                        (now - startedNanos) / NANOS_PER_MILLI,
                        (now - stalledNanos) / NANOS_PER_MILLI, state.writtenFrames,
                        GameCaptureAudio.SAMPLE_RATE * DURATION_MS / MILLIS_PER_SECOND,
                        GameCaptureAudio.SAMPLE_RATE, catchupNanos / NANOS_PER_MILLI);
                capturing = true;
            } catch (ReflectiveOperationException failure) {
                throw new IllegalStateException(failure);
            }
        });
    }

    public static void rendered() {
        if (!ENABLED || !capturing || source == 0) return;
        GameCaptureAudio.runOnExecutor(() -> {
            System.out.printf("[PRE_CAPTURE_FIRST_FRAME] state=%d offset=%d%n",
                    AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE),
                    AL10.alGetSourcei(source, AL11.AL_SAMPLE_OFFSET));
            AL10.alDeleteSources(source);
            AL10.alDeleteBuffers(soundBuffer);
            source = 0;
        });
    }
}
