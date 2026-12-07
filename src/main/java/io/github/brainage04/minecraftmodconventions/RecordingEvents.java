package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;

/**
 * The recording's event log ({@link RecordingEventLog}) and the game events that feed it. There is
 * a log only between {@link ClientGameTestRecordingSession#start} and {@link
 * ClientGameTestRecordingSession#finish} of a recording; every other call returns at once, so a
 * plain client GameTest run does nothing here.
 */
public final class RecordingEvents {
    private static volatile RecordingEventLog log;
    private static long serverTickStartNanos;
    private static long serverTickStartMillis;
    private static int serverTickStartCount;
    private static RecordingEventLog serverTickLog;

    private RecordingEvents() {}

    static void open(final Path file, final String takeId) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            log =
                    new RecordingEventLog(
                            new FileOutputStream(file.toFile()),
                            takeId,
                            (GameCapture.timeUs() / 1000L));
        } catch (IOException exception) {
            throw new AssertionError("Could not open the recording's event log " + file, exception);
        }
    }

    static void close() {
        final RecordingEventLog closing = log;
        log = null;
        if (closing != null) {
            closing.close((GameCapture.timeUs() / 1000L));
        }
    }

    static void key(final String id, final int action) {
        final RecordingEventLog active = log;
        if (active == null) {
            return;
        }
        if (action == InputConstants.PRESS) {
            active.key(id, true);
        } else if (action == InputConstants.RELEASE) {
            active.key(id, false);
        }
    }

    /**
     * One client tick, from the end of every {@code Minecraft.tick}. Vanilla ticks the level only
     * with a world and no pause ({@code Minecraft.java:1814-1826}), so the ticks of a paused game
     * and of a screen with no world are lines too, and input in them keeps its tick.
     */
    public static void tick(final Minecraft client) {
        final RecordingEventLog active = log;
        if (active == null) {
            return;
        }
        final Entity camera = client.getCameraEntity();
        active.serverTick(RecordingHooks.pairedServerTick());
        active.tick(
                ClientGameTestRecordingSession.worldTickCount(),
                GameCapture.timeUs() / 1000L,
                camera == null ? Float.NaN : camera.getYRot(),
                camera == null ? Float.NaN : camera.getXRot(),
                RecordingHooks.caption());
    }

    public static void serverTickStarted(final int tick) {
        serverTickLog = log;
        if (serverTickLog != null) {
            serverTickStartNanos = System.nanoTime();
            serverTickStartMillis = GameCapture.timeUs() / 1000L;
            serverTickStartCount = tick;
        }
    }

    public static void serverTickEnded(final int tick, final float tickRate, final long durationNanos) {
        final RecordingEventLog active = serverTickLog;
        serverTickLog = null;
        if (active != null && active == log && tick == serverTickStartCount + 1) {
            active.serverTiming(tick, tickRate, serverTickStartMillis, serverTickStartNanos, durationNanos);
        }
    }

    public static void chat(final Component message) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.chat((GameCapture.timeUs() / 1000L), message.getString());
        }
    }

    /** A caption span that starts at {@code startMillis}, now. */
    static void spanStart(final long startMillis, final String stageId) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.spanStart(startMillis, stageId);
        }
    }

    /** A caption span that ends now, which started at {@code startMillis}. */
    static void span(final long startMillis, final String stageId) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.span(startMillis, (GameCapture.timeUs() / 1000L), stageId);
        }
    }

    /** A stage's verdict on a rule, written at its end marker. */
    static void ruleCheck(final String stageId, final String rule, final String failure) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.ruleCheck((GameCapture.timeUs() / 1000L), rule, stageId, failure);
        }
    }

    /**
     * A film lets a setting differ from the film profile: for the stage {@code stageId}, or the
     * whole take when null.
     */
    static void settingOptOut(final String stageId, final String setting, final String reason) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.settingOptOut((GameCapture.timeUs() / 1000L), stageId, setting, reason);
        }
    }

    static void hold(final boolean start, final int ticks) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.hold((GameCapture.timeUs() / 1000L), start, ticks);
        }
    }

    static void stage(
            final boolean start,
            final long millis,
            final String stageId,
            final boolean liveCaption) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.stage(start, millis, stageId, liveCaption);
        }
    }

    /**
     * A caption pushed now, with the id the frame record names it by and the marked stage it opens,
     * or null.
     */
    static void caption(final int captionId, final String text, final String stageId) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.caption((GameCapture.timeUs() / 1000L), captionId, text, stageId);
        }
    }
}
