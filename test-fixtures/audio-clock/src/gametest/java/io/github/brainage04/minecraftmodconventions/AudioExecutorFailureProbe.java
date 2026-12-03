package io.github.brainage04.minecraftmodconventions;

import net.minecraft.client.sounds.SoundEngineExecutor;

import java.lang.reflect.Field;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.locks.LockSupport;

public final class AudioExecutorFailureProbe {
    private static final String MODE = System.getenv("AUDIO_CLOCK_EXECUTOR_FAILURE");
    public static final String NATIVE_DIAGNOSTIC = "Executor fixture native render failed.";
    private static final long WAIT_BOUND_SECONDS = 5;
    private static final long POLL_NANOS = TimeUnit.MILLISECONDS.toNanos(1);
    private static final int SYNC_PENDING = 1;
    private static final int SYNC_RUNNING = 2;
    private static final CountDownLatch BLOCKED = new CountDownLatch(1);
    private static final CountDownLatch RELEASE_BLOCKER = new CountDownLatch(1);
    private static final CountDownLatch RESTARTED = new CountDownLatch(1);
    private static volatile Throwable controllerFailure;
    private static SoundEngineExecutor executor;
    private static boolean armed;
    private static volatile boolean nativeFailed;
    private static long completedNativeCalls;
    private static long started;

    private AudioExecutorFailureProbe() {}

    private static Object field(final Class<?> owner, final Object instance, final String name) {
        try {
            final Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return field.get(instance);
        } catch (final ReflectiveOperationException failure) {
            throw new IllegalStateException(failure);
        }
    }

    private static Object audioField(final String name) {
        return field(GameCaptureAudio.class, null, name);
    }

    private static void await(final CountDownLatch latch, final String description) {
        try {
            if (!latch.await(WAIT_BOUND_SECONDS, TimeUnit.SECONDS)) {
                throw new IllegalStateException("Executor probe timed out waiting for " + description);
            }
        } catch (final InterruptedException failure) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException(failure);
        }
    }

    public static boolean beforeFrame() {
        if (MODE == null || armed || ClientGameTestRecordingSession.worldTickCount() == 0) {
            return false;
        }
        if (!MODE.equals("render") && !MODE.equals("release") && !MODE.equals("native")) {
            throw new IllegalArgumentException("Unknown executor failure mode: " + MODE);
        }
        armed = true;
        started = System.nanoTime();
        executor = (SoundEngineExecutor) audioField("executor");
        if (MODE.equals("native")) {
            if (completedNativeCalls == 0 || (long) audioField("device") == 0 || audioField("buffer") == null) {
                throw new IllegalStateException("The native failure probe has no preceding live native render.");
            }
            System.out.println("[AUDIO_EXECUTOR_ARMED] mode=native preceding_native_calls=" + completedNativeCalls);
            return true;
        }
        executor.schedule(() -> {
            BLOCKED.countDown();
            try {
                if (!RELEASE_BLOCKER.await(WAIT_BOUND_SECONDS, TimeUnit.SECONDS)) {
                    throw new IllegalStateException("Executor probe sound blocker timed out.");
                }
            } catch (final InterruptedException expected) {
                System.out.println("[AUDIO_EXECUTOR_BLOCKER_INTERRUPTED] mode=" + MODE);
            }
        });
        await(BLOCKED, "the real sound thread blocker");
        final Runnable expectedTask = (Runnable) audioField(MODE.equals("render") ? "RENDER_FRAME" : "RELEASE_DEVICE");
        final Thread controller = new Thread(() -> cancelPending(expectedTask), "Audio executor failure controller");
        controller.setDaemon(true);
        controller.start();
        System.out.println("[AUDIO_EXECUTOR_ARMED] mode=" + MODE + " sound_thread_blocked=true");
        return true;
    }

    private static void cancelPending(final Runnable expectedTask) {
        boolean stopped = false;
        try {
            final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(WAIT_BOUND_SECONDS);
            while (true) {
                final int state = (int) field(SoundEngineExecutor.class, executor, "recordingSyncState");
                if (state == SYNC_PENDING && field(SoundEngineExecutor.class, executor, "recordingSyncTask") == expectedTask) {
                    break;
                }
                if (System.nanoTime() >= deadline) {
                    throw new IllegalStateException("Executor probe did not observe its actual pending " + MODE + " request.");
                }
                LockSupport.parkNanos(POLL_NANOS);
            }
            System.out.println("[AUDIO_EXECUTOR_PENDING] mode=" + MODE + " actual_task=true");
            executor.shutDown();
            stopped = true;
            System.out.println("[AUDIO_EXECUTOR_CANCELLED] mode=" + MODE + " shutdown_returned=true");
        } catch (final Throwable failure) {
            controllerFailure = failure;
        } finally {
            RELEASE_BLOCKER.countDown();
            if (stopped) {
                executor.startUp();
            }
            RESTARTED.countDown();
        }
    }

    public static void beforeNativeRender() {
        if (!"native".equals(MODE) || !armed || nativeFailed) {
            return;
        }
        nativeFailed = true;
        final int state = (int) field(SoundEngineExecutor.class, executor, "recordingSyncState");
        if (!executor.isSameThread() || state != SYNC_RUNNING) {
            throw new IllegalStateException("The native failure did not run in the real sound sync slot.");
        }
        System.out.println("[AUDIO_EXECUTOR_NATIVE] actual_sync_running=true cause=" + NATIVE_DIAGNOSTIC);
        throw new IllegalStateException(NATIVE_DIAGNOSTIC);
    }

    public static void afterNativeRender() {
        if ("native".equals(MODE)) {
            completedNativeCalls++;
        }
    }

    public static void beforeOriginalFrame(final boolean active) {
        if (active && MODE.equals("release")) {
            GameCaptureAudio.deviceClosing();
            throw new IllegalStateException("The pending release unexpectedly succeeded.");
        }
    }

    public static void failure(final boolean active, final Throwable failure) {
        if (active) {
            System.out.println("[AUDIO_EXECUTOR_FAILURE] mode=" + MODE + " failure=" + failure);
            if (failure.getCause() != null) {
                System.out.println("[AUDIO_EXECUTOR_CAUSE] " + failure.getCause());
            }
        }
    }

    public static void cleanup(final boolean active) {
        if (!active) {
            return;
        }
        if (!MODE.equals("native")) {
            RELEASE_BLOCKER.countDown();
            await(RESTARTED, "executor restart");
        }
        if (controllerFailure != null) {
            throw new IllegalStateException("Executor probe controller failed.", controllerFailure);
        }
        GameCaptureAudio.deviceClosing();
        final boolean[] executed = {false};
        final boolean accepted = ((IRecordingSoundExecutor) executor).runAfterQueuedTasks(() -> executed[0] = true);
        System.out.printf("[AUDIO_EXECUTOR_CLEANUP] mode=%s restarted=%s executor_usable=%s buffer_released=%s elapsed_ms=%d%n",
                MODE, !MODE.equals("native"), accepted && executed[0], audioField("buffer") == null,
                TimeUnit.NANOSECONDS.toMillis(System.nanoTime() - started));
        if (!accepted || !executed[0] || audioField("buffer") != null) {
            throw new IllegalStateException("Executor probe did not restore and release its sound resources.");
        }
    }
}
