package io.github.brainage04.minecraftmodconventions;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;

import java.util.Objects;
import java.util.function.Function;

/**
 * The wall-clock stage markers a recorded client GameTest prints around what belongs in the video.
 *
 * <p>{@code scripts/trim_stages.py} cuts a recording to the stages between a {@code STAGE_START} and
 * its {@code STAGE_END}, so the line is a contract with that script: the marker name, the epoch time
 * in milliseconds and one non-blank stage id, separated by single spaces.
 *
 * <p>Between its two markers a stage is also checked by the runtime rules ({@link StageChecks}): R1 every scripted
 * press reaches the server on its planned tick, R2 the end marker is not written before the stage's work is done,
 * R4 the caption changes only as the stage starts, R6 the client settings stay at the film profile
 * ({@link FilmProfile}) unless the film opts out by name ({@link #allowSetting}, {@link #allowSettingForTake}). A
 * broken rule fails the test with an {@link AssertionError} that names it. A film declares what its stage needs with {@link StageOptions}, {@link #pressCadence} and
 * {@link #hold}.
 */
public final class ClientGameTestStages {
    static final String START_MARKER = "STAGE_START";
    static final String END_MARKER = "STAGE_END";

    /**
     * The client ticks a stage's last caption change needs on screen before its end marker (R2): the cut keeps
     * a stage up to its marker, so a caption pushed on the marker's own tick is never drawn.
     */
    public static final int STAGE_TAIL_TICKS = StageChecks.STAGE_TAIL_TICKS;

    private ClientGameTestStages() {
    }

    /** Starts a filmed stage. */
    public static void markStage(String id) {
        markStage(id, StageOptions.DEFAULT);
    }

    /** Starts a filmed stage that declares what the runtime rules should expect of it. */
    public static void markStage(String id, StageOptions options) {
        Objects.requireNonNull(options, "options");
        stage(START_MARKER, id, options.liveCaption());
        RuntimeChecks.open(id.strip(), options);
    }

    /** Ends a filmed stage, and fails the test when it broke a runtime rule. */
    public static void endStage(String id) {
        stage(END_MARKER, id, false);
        RuntimeChecks.close(id.strip());
    }

    /**
     * Declares that the open stage presses {@code key} (the attack or use key) every {@code gapTicks} server
     * ticks: R1 fails the stage when two presses of it are planned any other number of ticks apart, or when a
     * press does not reach the server on its planned tick.
     */
    public static void pressCadence(ClientGameTestContext context, Function<Options, KeyMapping> key, int gapTicks) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(key, "key");
        context.runOnClient(client -> {
            KeyMapping mapping = key.apply(client.options);
            RuntimeChecks.cadence(mapping.saveString(), RuntimeChecks.kindOf(client.options, mapping), gapTicks);
        });
    }

    /**
     * Lets the film change the client setting {@code setting} (a name of the film profile, for example {@code "fov"})
     * until the open stage ends, and says why in the event log. The profile value is put back when the stage ends. Any
     * other change to a profile setting fails R6. Fails when no stage is open (use {@link #allowSettingForTake} for a
     * setting the whole film changes), when the name is unknown or when the reason is blank.
     */
    public static void allowSetting(ClientGameTestContext context, String setting, String reason) {
        allow(context, setting, reason, false);
    }

    /**
     * As {@link #allowSetting}, for the whole take: the setting may differ from the film profile from now until the
     * recording stops, in every stage.
     */
    public static void allowSettingForTake(ClientGameTestContext context, String setting, String reason) {
        allow(context, setting, reason, true);
    }

    private static void allow(ClientGameTestContext context, String setting, String reason, boolean forTake) {
        Objects.requireNonNull(context, "context");
        FilmProfile profile = FilmProfile.forOptOut(setting, reason);
        context.runOnClient(_ -> RuntimeChecks.allowSetting(profile, reason.strip(), forTake));
    }

    /**
     * Holds the picture still for {@code ticks} client ticks inside the open stage, on purpose. The recording's
     * event log marks the hold, and R3 lets the picture stand still through it (and a little either side) where
     * it fails a still run of more than {@code MAX_FROZEN_FRAMES} frames anywhere else in a stage.
     */
    public static void hold(ClientGameTestContext context, int ticks) {
        Objects.requireNonNull(context, "context");
        if (ticks < 1) {
            throw new IllegalArgumentException("ticks must be at least 1: " + ticks);
        }
        hold(() -> context.waitTicks(ticks), ticks);
    }

    /**
     * {@link #hold(ClientGameTestContext, int)} for a still that the film times itself, such as a wait on the
     * clock: runs {@code still}, which must keep the picture still, and marks it as a hold.
     */
    public static void hold(Runnable still) {
        hold(Objects.requireNonNull(still, "still"), RecordingEventLog.NO_TICKS);
    }

    private static void hold(Runnable still, int plannedTicks) {
        RecordingEvents.hold(true, plannedTicks);
        int from = RuntimeChecks.clientTicks();
        try {
            still.run();
        } finally {
            RecordingEvents.hold(false, RuntimeChecks.clientTicks() - from);
        }
    }

    private static void stage(String marker, String id, boolean liveCaption) {
        long millis = System.currentTimeMillis();
        System.out.println(markerLine(marker, millis, id));
        RecordingEvents.stage(START_MARKER.equals(marker), millis, id.strip(), liveCaption);
    }

    /**
     * Ends a filmed stage and keeps the scene as it is for a moment: a cut keeps a little picture
     * after the end marker, and that picture must still show this stage.
     */
    public static void endStage(ClientGameTestContext context, String id, int holdAfterTicks) {
        Objects.requireNonNull(context, "context");
        if (holdAfterTicks < 0) {
            throw new IllegalArgumentException("holdAfterTicks must not be negative: " + holdAfterTicks);
        }
        endStage(id);
        context.waitTicks(holdAfterTicks);
    }

    static String markerLine(String marker, long millis, String id) {
        Objects.requireNonNull(marker, "marker");
        Objects.requireNonNull(id, "id");
        String stage = id.strip();
        if (stage.isEmpty() || stage.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException(
                    "A stage id is one non-blank token, because the trim scripts split the marker line on spaces: \""
                            + id + "\"");
        }
        return marker + " " + millis + " " + stage;
    }
}
