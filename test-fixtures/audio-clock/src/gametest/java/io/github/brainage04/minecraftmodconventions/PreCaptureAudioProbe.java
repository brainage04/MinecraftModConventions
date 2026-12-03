package io.github.brainage04.minecraftmodconventions;

import java.lang.reflect.Field;
import java.nio.ShortBuffer;
import org.lwjgl.openal.AL10;
import org.lwjgl.openal.AL11;
import org.lwjgl.system.MemoryUtil;

public final class PreCaptureAudioProbe {
    private static final boolean ENABLED = Boolean.parseBoolean(System.getenv("AUDIO_CLOCK_PRECAPTURE"));
    private static final int DURATION_MS = 100;
    private static final int TONE_HZ = 1_000;
    private static final int AMPLITUDE_DIVISOR = 4;
    private static int source;
    private static int soundBuffer;
    private static long startedNanos;
    private static boolean capturing;

    private PreCaptureAudioProbe() {}

    public static void opened() {
        if (!ENABLED) return;
        GameCaptureAudio.runOnExecutor(() -> {
            int frames = GameCaptureAudio.SAMPLE_RATE * DURATION_MS / 1000;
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
                AL10.alSourcePlay(source);
                if (AL10.alGetError() != AL10.AL_NO_ERROR) {
                    throw new IllegalStateException("Could not start pre-capture finite sound");
                }
                startedNanos = System.nanoTime();
            } finally {
                MemoryUtil.memFree(samples);
            }
        });
    }

    public static void starting() {
        if (!ENABLED || source == 0) return;
        GameCaptureAudio.runOnExecutor(() -> {
            try {
                Field field = GameCaptureAudio.class.getDeclaredField("PIPE_STATE");
                field.setAccessible(true);
                GameCaptureAudio.PipeState state = (GameCaptureAudio.PipeState) field.get(null);
                System.out.printf("[PRE_CAPTURE_BEGIN] state=%d offset=%d elapsed_ms=%.3f written=%d%n",
                        AL10.alGetSourcei(source, AL10.AL_SOURCE_STATE),
                        AL10.alGetSourcei(source, AL11.AL_SAMPLE_OFFSET),
                        (System.nanoTime() - startedNanos) / 1_000_000.0, state.writtenFrames);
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
