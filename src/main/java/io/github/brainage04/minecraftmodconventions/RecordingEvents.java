package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;

public final class RecordingEvents {
    private static volatile RecordingEventLog log;
    private static Vec3 cameraPosition;
    /**
     * Blocks the camera must move between two frames to shift what is four blocks away by a pixel of a 1080p picture. A
     * happy ghast that rests bobs by less.
     */
    private static final double VISIBLE_STEP = 0.004D;
    private static Vec3 lastView;
    private static final int NOWHERE = -1;
    private static int stopwatchLeft = NOWHERE;
    private static int stopwatchTop = NOWHERE;

    private RecordingEvents() {}

    static void open(final Path file, final String takeId) {
        if (RecordingHooks.installed()) {
            FilmAdvancements.reset();
        }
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
        if (RecordingHooks.installed()) {
            FilmAdvancements.required(log, GameCapture.timeUs() / 1000L);
        }
    }

    static void close() {
        final RecordingEventLog closing = log;
        log = null;
        cameraPosition = null;
        lastView = null;
        stopwatchLeft = NOWHERE;
        stopwatchTop = NOWHERE;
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

    public static void tick(final Minecraft client) {
        final RecordingEventLog active = log;
        if (active == null) {
            return;
        }
        final Entity camera = client.getCameraEntity();
        active.serverTick(RecordingHooks.pairedServerTick());
        final float moved = moved(camera);
        if (camera == null) {
            active.position(Float.NaN, Float.NaN, Float.NaN);
        } else {
            active.position((float) cameraPosition.x, (float) cameraPosition.y, (float) cameraPosition.z);
        }
        active.tick(
                ClientGameTestRecordingSession.worldTickCount(),
                GameCapture.timeUs() / 1000L,
                camera == null ? Float.NaN : camera.getYRot(),
                camera == null ? Float.NaN : camera.getXRot(),
                moved,
                RecordingHooks.caption());
    }

    private static float moved(final Entity camera) {
        final Vec3 before = cameraPosition;
        cameraPosition = camera == null ? null : camera.position();
        return before == null || camera == null ? Float.NaN : (float) before.distanceTo(cameraPosition);
    }

    public static void chat(final Component message) {
        final RecordingEventLog active = log;
        if (active != null) {
            final long time = GameCapture.timeUs() / 1000L;
            active.chat(time, message.getString());
            FilmAdvancements.chat(message);
        }
    }

    public static void chatDrawn(final java.util.List<net.minecraft.client.multiplayer.chat.GuiMessage.Line> lines,
                                 final int offset, final int count) {
        final RecordingEventLog active = log;
        if (active == null || !FilmAdvancements.pending()) {
            return;
        }
        for (int i = offset; i < Math.min(lines.size(), offset + count); i++) {
            FilmAdvancements.drawn(active, lines.get(i).parent().content(), GameCapture.timeUs() / 1000L);
        }
    }

    /** Something that the film waited for has just happened, such as a blast. */
    static void outcome(final String description) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.textEvent(RecordingEventLog.EVENT_OUTCOME, GameCapture.timeUs() / 1000L, description);
        }
    }

    static void typed(final int character) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.textEvent("typed", GameCapture.timeUs() / 1000L, Character.toString(character));
        }
    }

    /** The cursor rests on this advancement, and the screen shows its description. */
    static void advancementShown(final String id) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.textEvent("advancement_shown", GameCapture.timeUs() / 1000L, id);
        }
    }

    static void award(final String id) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.textEvent("award", GameCapture.timeUs() / 1000L, id);
        }
    }

    public static void advancements(final net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket packet) {
        final RecordingEventLog active = log;
        if (active != null && !packet.shouldReset()) {
            FilmAdvancements.progress(active, packet);
        }
    }

    static void spanStart(final long startMillis, final String stageId) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.spanStart(startMillis, stageId);
        }
    }

    static void span(final long startMillis, final String stageId) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.span(startMillis, (GameCapture.timeUs() / 1000L), stageId);
        }
    }

    static void ruleCheck(final String stageId, final String rule, final String failure) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.ruleCheck((GameCapture.timeUs() / 1000L), rule, stageId, failure);
        }
    }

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

    static void cursor(final float x, final float y) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.cursor(GameCapture.timeUs() / 1000L, x, y);
        }
    }

    /** Where the film's keyboard goes: to its corner, or aside for what a menu shows there. */
    static void keyboard(final String spot) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.textEvent("keyboard", GameCapture.timeUs() / 1000L, spot);
        }
    }

    /** Where the stopwatch goes on the cut film, in video pixels. Only a new place makes a line. */
    static void stopwatch(final int left, final int top) {
        final RecordingEventLog active = log;
        if (active != null && (left != stopwatchLeft || top != stopwatchTop)) {
            stopwatchLeft = left;
            stopwatchTop = top;
            active.stopwatch(GameCapture.timeUs() / 1000L, left, top);
        }
    }

    static void server(final double tps, final double tickRate) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.server(GameCapture.timeUs() / 1000L, (float) tps, (float) tickRate);
        }
    }

    /** The view of the frame about to be shown, blended between ticks as the renderer blends it. */
    public static void view(final Minecraft client) {
        final RecordingEventLog active = log;
        if (active != null && client.level != null && client.getCameraEntity() != null) {
            final var camera = client.gameRenderer.mainCamera();
            final Vec3 position = camera.position();
            active.view(GameCapture.timeUs() / 1000L, camera.yRot(), camera.xRot(),
                    lastView != null && position.distanceTo(lastView) >= VISIBLE_STEP);
            lastView = position;
        }
    }

    static void craft(final List<Integer> cells, final boolean drag) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.craft((GameCapture.timeUs() / 1000L), cells, drag);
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

    static void caption(final int captionId, final String text, final String stageId) {
        final RecordingEventLog active = log;
        if (active != null) {
            active.caption((GameCapture.timeUs() / 1000L), captionId, text, stageId);
        }
    }
}
