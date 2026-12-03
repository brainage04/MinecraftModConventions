package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;

import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The recording's event log ({@link RecordingEventLog}) and the game events that feed it. There is a log
 * only between {@link ClientGameTestRecordingSession#start} and {@link ClientGameTestRecordingSession#finish}
 * of a recording; every other call returns at once, so a plain client GameTest run does nothing here.
 */
public final class RecordingEvents {
    private static volatile RecordingEventLog log;

    private RecordingEvents() {
    }

    static void open(Path file, String takeId) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            log = new RecordingEventLog(new FileOutputStream(file.toFile()), takeId, (GameCapture.timeUs() / 1000L));
        } catch (IOException exception) {
            throw new AssertionError("Could not open the recording's event log " + file, exception);
        }
    }

    static void close() {
        RecordingEventLog closing = log;
        log = null;
        if (closing != null) {
            closing.close((GameCapture.timeUs() / 1000L));
        }
    }

    static void key(String id, int action) {
        RecordingEventLog active = log;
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
     * One client tick, from the end of every {@code Minecraft.tick}. Vanilla ticks the level only with a
     * world and no pause ({@code Minecraft.java:1814-1826}), so the ticks of a paused game and of a screen
     * with no world are lines too, and input in them keeps its tick.
     */
    public static void tick(Minecraft client) {
        RecordingEventLog active = log;
        if (active == null) {
            return;
        }
        Entity camera = client.getCameraEntity();
        active.serverTick(RuntimeChecks.pairedServerTick());
        active.tick(ClientGameTestRecordingSession.worldTickCount(), (GameCapture.timeUs() / 1000L),
                camera == null ? Float.NaN : camera.getYRot(),
                camera == null ? Float.NaN : camera.getXRot(),
                ClientGameTestRecordingHud.caption());
    }

    public static void chat(Component message) {
        RecordingEventLog active = log;
        if (active != null) {
            active.chat((GameCapture.timeUs() / 1000L), message.getString());
        }
    }

    /** A caption span that starts at {@code startMillis}, now. */
    static void spanStart(long startMillis, String stageId) {
        RecordingEventLog active = log;
        if (active != null) {
            active.spanStart(startMillis, stageId);
        }
    }

    /** A caption span that ends now, which started at {@code startMillis}. */
    static void span(long startMillis, String stageId) {
        RecordingEventLog active = log;
        if (active != null) {
            active.span(startMillis, (GameCapture.timeUs() / 1000L), stageId);
        }
    }

    /** A stage's verdict on a rule, written at its end marker. */
    static void ruleCheck(String stageId, String rule, String failure) {
        RecordingEventLog active = log;
        if (active != null) {
            active.ruleCheck((GameCapture.timeUs() / 1000L), rule, stageId, failure);
        }
    }

    /** A film lets a setting differ from the film profile: for the stage {@code stageId}, or the whole take when null. */
    static void settingOptOut(String stageId, String setting, String reason) {
        RecordingEventLog active = log;
        if (active != null) {
            active.settingOptOut((GameCapture.timeUs() / 1000L), stageId, setting, reason);
        }
    }

    static void hold(boolean start, int ticks) {
        RecordingEventLog active = log;
        if (active != null) {
            active.hold((GameCapture.timeUs() / 1000L), start, ticks);
        }
    }

    static void stage(boolean start, long millis, String stageId, boolean liveCaption) {
        RecordingEventLog active = log;
        if (active != null) {
            active.stage(start, millis, stageId, liveCaption);
        }
    }

    /** A caption pushed now, with the id the frame record names it by and the marked stage it opens, or null. */
    static void caption(int captionId, String text, String stageId) {
        RecordingEventLog active = log;
        if (active != null) {
            active.caption((GameCapture.timeUs() / 1000L), captionId, text, stageId);
        }
    }
}
