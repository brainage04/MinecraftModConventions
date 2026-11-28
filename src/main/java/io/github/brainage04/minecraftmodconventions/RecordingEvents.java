package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;

import java.io.BufferedWriter;
import java.io.IOException;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * The recording's event log ({@link RecordingEventLog}) and the game events that feed it. There is a log
 * only between {@link ClientGameTestRecordingSession#start} and {@link ClientGameTestRecordingSession#finish}
 * of a recording; every other call returns at once, so a plain client GameTest run does nothing here.
 */
public final class RecordingEvents {
    /** The writer's buffer in chars, so most ticks only fill it and the disk is written a few times a second. */
    private static final int WRITER_BUFFER_CHARS = 1 << 16;

    private static volatile RecordingEventLog log;

    private RecordingEvents() {
    }

    static void open(Path file, String takeId) {
        try {
            Files.createDirectories(file.toAbsolutePath().getParent());
            Writer out = new BufferedWriter(
                    new OutputStreamWriter(Files.newOutputStream(file), StandardCharsets.UTF_8), WRITER_BUFFER_CHARS);
            log = new RecordingEventLog(out, takeId, System.currentTimeMillis());
        } catch (IOException exception) {
            throw new AssertionError("Could not open the recording's event log " + file, exception);
        }
    }

    static void close() {
        RecordingEventLog closing = log;
        log = null;
        if (closing != null) {
            closing.close();
        }
    }

    /**
     * A key or mouse button the game received, from the same call that feeds the overlay's press queue
     * ({@link InputOverlay#onKey}). A key repeat is not a press.
     */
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

    /** One client tick, called where the recording counts it ({@code Minecraft.tick}, before the level ticks). */
    public static void tick(Minecraft client) {
        RecordingEventLog active = log;
        if (active == null) {
            return;
        }
        Entity camera = client.getCameraEntity();
        active.tick(System.currentTimeMillis(),
                camera == null ? Float.NaN : camera.getYRot(),
                camera == null ? Float.NaN : camera.getXRot(),
                ClientGameTestRecordingHud.caption());
    }

    /** A line that reached the chat, from {@code ChatComponent.logChatMessage}, which vanilla logs it from too. */
    public static void chat(Component message) {
        RecordingEventLog active = log;
        if (active != null) {
            active.chat(System.currentTimeMillis(), message.getString());
        }
    }

    /** A stage boundary, with the time its {@code STAGE_START} or {@code STAGE_END} line carries. */
    static void stage(boolean start, long millis, String stageId) {
        RecordingEventLog active = log;
        if (active != null) {
            active.stage(start, millis, stageId);
        }
    }
}
