package io.github.brainage04.minecraftmodconventions;

import java.io.IOException;
import java.io.StringWriter;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.Arrays;
import java.util.Properties;

/**
 * Loader-independent recording protocol. Tick and presentation callbacks come from Minecraft, not
 * tests.
 */
public final class ClientGameTestRecordingSession {
    private static final String PREFIX = "CLIENT_GAMETEST_RECORDING_";
    private static final long SIGNAL_TIMEOUT_NANOS = 120_000_000_000L;
    private static final boolean ENABLED = path("START_SIGNAL") != null;

    /**
     * With the trace on, every world present's CPU timestamps go to a file beside the boundaries.
     */
    private static final boolean TRACE = "true".equalsIgnoreCase(System.getenv(PREFIX + "TRACE"));

    private static long[] presentTimesUs = new long[TRACE ? 1 << 16 : 0];
    private static int presentTimes;

    /**
     * With the trace on, the time and name of every sound the game plays, to match against the
     * recording's sound.
     */
    private static final StringBuilder SOUND_TRACE = new StringBuilder("playUs,sound\n");

    private static final RecordingPerformanceStats PERFORMANCE = new RecordingPerformanceStats();
    private static boolean armed;
    private static boolean ready;
    private static boolean finished;
    private static long firstTickUs;
    private static long lastTickStartUs;
    private static long lastTickEndUs;
    private static long firstPresentBeforeUs;
    private static long firstPresentAfterUs;
    private static long lastPresentBeforeUs;
    private static long lastPresentAfterUs;
    private static long tickCount;
    private static long presentedFrames;
    private static long worldExitUs;
    private static long clockEpochUs;
    private static long clockNano;

    private ClientGameTestRecordingSession() {}

    public static boolean isEnabled() {
        return ENABLED;
    }

    public static synchronized boolean isStarted() {
        return armed;
    }

    /**
     * Call outside a world. The waiter must keep the client rendering while capture becomes ready.
     */
    public static void start(final Runnable waitForClient) {
        start(waitForClient, null);
    }

    /**
     * Starts the session and reports the client window's {@code x, y, width, height}, so the
     * recorder can place its capture on the window instead of on the display's origin.
     */
    public static void start(final Runnable waitForClient, final int[] window) {
        if (!ENABLED) {
            return;
        }
        synchronized (ClientGameTestRecordingSession.class) {
            if (ready && !finished) {
                return;
            }
            if (armed) {
                throw new IllegalStateException(
                        "A recording session is already starting or finished.");
            }
            armed = true;
            clockNano = System.nanoTime();
            clockEpochUs = epochMicros();
        }
        write(path("START_SIGNAL"), Long.toString(epochMicros()));
        final Path windowSignal = path("WINDOW");
        if (windowSignal != null && window != null && window.length == 4) {
            write(windowSignal, window[0] + " " + window[1] + " " + window[2] + " " + window[3]);
        }
        await("READY_SIGNAL", waitForClient);
        synchronized (ClientGameTestRecordingSession.class) {
            ready = true;
        }
        final Path events = path("EVENTS");
        if (events != null) {
            final String name = System.getenv(GameTestRecorderEnvironment.RECORDING_NAME_ENV);
            RecordingEvents.open(
                    events,
                    name == null || name.isBlank() ? events.getFileName().toString() : name);
        }
        System.out.println("[CLIENT_GAMETEST_BOUNDARY] CAPTURE_READY before world entry");
    }

    public static synchronized long worldTickCount() {
        return tickCount;
    }

    public static synchronized void beforeWorldTick() {
        if (!ENABLED) {
            return;
        }
        if (!ready || finished) {
            throw new IllegalStateException(
                    "World tick outside the acknowledged recording lifecycle.");
        }
        lastTickStartUs = epochMicros();
        if (firstTickUs == 0) {
            firstTickUs = lastTickStartUs;
            System.out.println(
                    "[CLIENT_GAMETEST_BOUNDARY] FIRST_WORLD_TICK epochUs=" + firstTickUs);
        }
        tickCount++;
    }

    public static synchronized void afterWorldTick() {
        if (ENABLED && ready && !finished) {
            lastTickEndUs = GameCapture.frameEndExclusiveUs();
        }
    }

    public static synchronized void beforePresent(final boolean worldLoaded) {
        if (ENABLED && ready && !finished && worldLoaded) {
            lastPresentBeforeUs = epochMicros();
            if (firstPresentBeforeUs == 0) {
                firstPresentBeforeUs = lastPresentBeforeUs;
            }
        }
    }

    public static synchronized void afterPresent(final boolean worldLoaded) {
        if (ENABLED && ready && !finished && worldLoaded) {
            lastPresentAfterUs = epochMicros();
            if (firstPresentAfterUs == 0) {
                firstPresentAfterUs = lastPresentAfterUs;
                System.out.println(
                        "[CLIENT_GAMETEST_BOUNDARY] FIRST_WORLD_PRESENT epochUs="
                                + firstPresentAfterUs);
            }
            presentedFrames++;
            if (TRACE) {
                if (presentTimes + 2 > presentTimesUs.length) {
                    presentTimesUs = Arrays.copyOf(presentTimesUs, presentTimesUs.length * 2);
                }
                presentTimesUs[presentTimes++] = lastPresentBeforeUs;
                presentTimesUs[presentTimes++] = lastPresentAfterUs;
            }
        }
    }

    /** Notes a sound the game starts, with the trace on and the capture ready. */
    public static synchronized void notePlayedSound(final String sound) {
        if (TRACE && ready && !finished) {
            SOUND_TRACE.append(epochMicros()).append(',').append(sound).append('\n');
        }
    }

    /**
     * One rendered frame's performance numbers, kept while the capture runs; see {@link
     * RecordingPerformanceStats}. {@code server} is null when no server is in reach or it is
     * paused.
     */
    static void recordPerformance(
            final int fps,
            final double frameTimeMs,
            final ServerTickWindow.Reading server,
            final long usedBytes,
            final long maxBytes) {
        final int second;
        synchronized (ClientGameTestRecordingSession.class) {
            if (!ENABLED || !ready || finished) {
                return;
            }
            second = firstTickUs == 0 ? -1 : (int) ((epochMicros() - firstTickUs) / 1_000_000L);
        }
        PERFORMANCE.add(fps, frameTimeMs, server, usedBytes, maxBytes, second);
    }

    static void recordEnvironment(
            final String rendererName,
            final boolean softwareRenderer,
            final int guiScale,
            final int windowWidth,
            final int windowHeight,
            final int fov,
            final double fovEffectScale) {
        synchronized (ClientGameTestRecordingSession.class) {
            if (!ENABLED || !ready || finished) {
                return;
            }
        }
        PERFORMANCE.recordEnvironment(
                rendererName,
                softwareRenderer,
                guiScale,
                windowWidth,
                windowHeight,
                fov,
                fovEffectScale);
    }

    public static synchronized void worldCleared() {
        if (ENABLED && ready && !finished && firstTickUs != 0) {
            worldExitUs = epochMicros();
            System.out.println(
                    "[CLIENT_GAMETEST_BOUNDARY] WORLD_CLEARED epochUs="
                            + worldExitUs
                            + " lastTickStartUs="
                            + lastTickStartUs
                            + " lastTickEndUs="
                            + lastTickEndUs
                            + " lastPresentAfterUs="
                            + lastPresentAfterUs);
        }
    }

    /**
     * Call after actual disconnection, keeping the client alive until the capture file is
     * finalized.
     */
    public static void finish(final Runnable waitForClient) {
        if (!ENABLED) {
            return;
        }
        final Properties evidence = new Properties();
        synchronized (ClientGameTestRecordingSession.class) {
            if (finished) {
                return;
            }
            if (!ready
                    || firstTickUs == 0
                    || lastTickEndUs == 0
                    || worldExitUs == 0
                    || presentedFrames == 0) {
                throw new IllegalStateException(
                        "Recording must contain world ticks, presentations and an observed world clear before completion.");
            }
            finished = true;
            evidence.setProperty("schemaVersion", "1");
            evidence.setProperty(
                    "clock",
                    GameCapture.isEnabled()
                            ? "game-frame-epoch-microseconds"
                            : "unix-epoch-microseconds");
            evidence.setProperty(
                    "tickDefinition",
                    GameCapture.isEnabled()
                            ? "ClientLevel.tick frame start and exclusive frame end on the recording timeline"
                            : "ClientLevel.tick invocation start/completion on the recording timeline");
            evidence.setProperty(
                    "presentationDefinition",
                    "GpuSurface.present callbacks on the recording timeline");
            evidence.setProperty("firstWorldTickStartUs", Long.toString(firstTickUs));
            evidence.setProperty("lastWorldTickStartUs", Long.toString(lastTickStartUs));
            evidence.setProperty("lastWorldTickEndUs", Long.toString(lastTickEndUs));
            evidence.setProperty("firstWorldPresentBeforeUs", Long.toString(firstPresentBeforeUs));
            evidence.setProperty("firstWorldPresentAfterUs", Long.toString(firstPresentAfterUs));
            evidence.setProperty("lastWorldPresentBeforeUs", Long.toString(lastPresentBeforeUs));
            evidence.setProperty("lastWorldPresentAfterUs", Long.toString(lastPresentAfterUs));
            evidence.setProperty("worldClearedUs", Long.toString(worldExitUs));
            evidence.setProperty("worldTickCount", Long.toString(tickCount));
            evidence.setProperty("worldPresentedFrameCount", Long.toString(presentedFrames));
            if (!GameCapture.isEnabled()) {
                evidence.setProperty(
                        "clockDriftUs",
                        Long.toString(
                                epochMicros()
                                        - clockEpochUs
                                        - (System.nanoTime() - clockNano) / 1000L));
            }
        }
        evidence.putAll(PERFORMANCE.summary());
        GameCapture.describe(evidence);
        GameCaptureAudio.describe(evidence);
        try {
            final StringWriter text = new StringWriter();
            evidence.store(text, "Actual Minecraft world tick and GPU presentation boundaries");
            write(path("BOUNDARIES"), text.toString());
        } catch (IOException exception) {
            throw new AssertionError("Could not serialize recording boundaries", exception);
        }
        if (TRACE) {
            final StringBuilder presents = new StringBuilder("beforePresentUs,afterPresentUs\n");
            synchronized (ClientGameTestRecordingSession.class) {
                for (int i = 0; i < presentTimes; i += 2) {
                    presents.append(presentTimesUs[i])
                            .append(',')
                            .append(presentTimesUs[i + 1])
                            .append('\n');
                }
            }
            final String sounds;
            synchronized (ClientGameTestRecordingSession.class) {
                sounds = SOUND_TRACE.toString();
            }
            final Path boundaries = path("BOUNDARIES");
            final String take = boundaries.getFileName().toString().replace(".properties", "");
            write(boundaries.resolveSibling(take + "-presents.csv"), presents.toString());
            write(boundaries.resolveSibling(take + "-sounds.csv"), sounds);
        }
        RecordingEvents.close();
        write(path("STOP_SIGNAL"), Long.toString(epochMicros()));
        await("COMPLETE_SIGNAL", waitForClient);
        System.out.println(
                "[CLIENT_GAMETEST_BOUNDARY] CAPTURE_COMPLETE acknowledged; client may close");
    }

    private static void await(final String signal, final Runnable waitForClient) {
        final Path file = path(signal);
        if (file == null) {
            throw new IllegalStateException("Missing recording protocol path: " + PREFIX + signal);
        }
        final long deadline = System.nanoTime() + SIGNAL_TIMEOUT_NANOS;
        while (!Files.isRegularFile(file)) {
            if (System.nanoTime() >= deadline) {
                throw new AssertionError("Timed out waiting for " + signal);
            }
            waitForClient.run();
        }
    }

    private static long epochMicros() {
        return GameCapture.timeUs();
    }

    private static Path path(final String suffix) {
        final String value = System.getenv(PREFIX + suffix);
        return value == null || value.isBlank() ? null : Path.of(value);
    }

    private static void write(final Path path, final String value) {
        if (path == null) {
            throw new IllegalStateException("Missing recording signal path");
        }
        try {
            Files.createDirectories(path.toAbsolutePath().getParent());
            final Path temporary = path.resolveSibling(path.getFileName() + ".tmp");
            Files.writeString(temporary, value);
            Files.move(
                    temporary,
                    path,
                    StandardCopyOption.REPLACE_EXISTING,
                    StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException exception) {
            throw new AssertionError("Could not write recording signal " + path, exception);
        }
    }
}
