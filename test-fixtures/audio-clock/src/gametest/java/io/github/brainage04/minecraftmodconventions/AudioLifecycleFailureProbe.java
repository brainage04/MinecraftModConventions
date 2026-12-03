package io.github.brainage04.minecraftmodconventions;

import java.io.IOException;
import java.io.OutputStream;
import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

public final class AudioLifecycleFailureProbe {
    public static final boolean ENABLED = "true".equals(System.getenv("AUDIO_CLOCK_AUDIO_FAILURE"));
    private static final long WRITE_BOUND_SECONDS = 15;
    private static final long FINISH_BOUND_MS = 2_000;
    private static final CountDownLatch IN_WRITE = new CountDownLatch(1);
    private static final CountDownLatch RELEASE_WRITE = new CountDownLatch(1);
    private static boolean armed;
    private static boolean closed;

    private AudioLifecycleFailureProbe() {}

    private static Object field(final String name) {
        try {
            final Field field = GameCaptureAudio.class.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(null);
        } catch (final ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    public static void beforePresent() {
        if (!ENABLED || closed || ClientGameTestRecordingSession.worldTickCount() == 0) {
            return;
        }
        if (!armed) {
            final GameCaptureAudio.PipeState state = (GameCaptureAudio.PipeState) field("PIPE_STATE");
            final OutputStream output = state.out;
            if (output == null) {
                throw new IllegalStateException("The ready recording has no sound output.");
            }
            state.out = new OutputStream() {
                @Override
                public void write(final int value) throws IOException {
                    this.write(new byte[] {(byte) value}, 0, 1);
                }

                @Override
                public void write(final byte[] bytes, final int offset, final int length) throws IOException {
                    IN_WRITE.countDown();
                    try {
                        if (!RELEASE_WRITE.await(WRITE_BOUND_SECONDS, TimeUnit.SECONDS)) {
                            throw new IOException("The lifecycle probe did not release its sound output.");
                        }
                    } catch (final InterruptedException failure) {
                        Thread.currentThread().interrupt();
                        throw new IOException(failure);
                    }
                    output.write(bytes, offset, length);
                }

                @Override
                public void close() throws IOException {
                    output.close();
                }
            };
            armed = true;
            System.out.println("[AUDIO_LIFECYCLE_OUTPUT_ARMED]");
            return;
        }
        if (IN_WRITE.getCount() != 0) {
            return;
        }
        closed = true;
        final GameCaptureAudio.SoundPipe pipe = (GameCaptureAudio.SoundPipe) field("pipe");
        final long started = System.nanoTime();
        System.out.println("[AUDIO_LIFECYCLE_CLOSE_BEGIN] writer_blocked=true");
        try {
            GameCaptureAudio.deviceClosing();
            throw new IllegalStateException("The blocked sound writer unexpectedly stopped.");
        } catch (final IllegalStateException failure) {
            System.out.println("[AUDIO_LIFECYCLE_CLOSE_FAILURE] " + failure.getMessage());
            throw failure;
        } finally {
            RELEASE_WRITE.countDown();
            final boolean finished = pipe.finish(FINISH_BOUND_MS);
            System.out.printf("[AUDIO_LIFECYCLE_CLEANUP] writer_stopped=%s elapsed_ms=%d%n", finished,
                    TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
            if (!finished) {
                throw new IllegalStateException("The released lifecycle probe writer did not stop.");
            }
            GameCaptureAudio.deviceClosing();
        }
    }
}
