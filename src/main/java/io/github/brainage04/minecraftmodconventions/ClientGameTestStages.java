package io.github.brainage04.minecraftmodconventions;

import java.util.Objects;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.SharedConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;

/**
 * The wall-clock stage markers a recorded client GameTest prints around what belongs in the video.
 *
 * <p>{@code scripts/trim_stages.py} cuts a recording to the stages between a {@code STAGE_START}
 * and its {@code STAGE_END}, so the line is a contract with that script: the marker name, the epoch
 * time in milliseconds and one non-blank stage id, separated by single spaces.
 *
 * <p>Between its two markers a stage is also checked by the runtime rules ({@link StageChecks}): R1
 * every scripted press reaches the server on its planned tick, R2 the end marker is not written
 * before the stage's work is done, R4 the caption changes only as the stage starts, R6 the client
 * settings stay at the film profile ({@link FilmProfile}) unless the film opts out by name ({@link
 * #allowSetting}, {@link #allowSettingForTake}). A broken rule fails the test with an {@link
 * AssertionError} that names it. A film declares what its stage needs with {@link StageOptions},
 * {@link #pressCadence} and {@link #hold}.
 */
public final class ClientGameTestStages {
    static final String START_MARKER = "STAGE_START";
    static final String END_MARKER = "STAGE_END";

    /**
     * The client ticks a stage's last caption change needs on screen before its end marker (R2):
     * the cut keeps a stage up to its marker, so a caption pushed on the marker's own tick is never
     * drawn.
     */
    public static final int STAGE_TAIL_TICKS = StageChecks.STAGE_TAIL_TICKS;

    /**
     * How long the film must hold every stage after its end marker: {@code STAGE_TAIL_MS} in {@code
     * scripts/flipbook.py} (line 120), which fails R2 for a stage whose marker and tail are not in
     * the video. It also covers the {@code TRAIL} the cut keeps after a marker ({@code
     * scripts/trim_stages.py}, line 29, 0.12 s). {@code ClientGameTestStagesTest} reads both
     * scripts and checks this value against them.
     */
    static final int STAGE_TAIL_MILLIS = 200;

    /**
     * The standard 1.0-second (20-tick) end-of-scenario filler beat every showcase holds before
     * cutting to the next scenario.
     */
    public static final int END_OF_SCENARIO_FILLER_TICKS =
            ShowcaseStandard.END_OF_SCENARIO_FILLER_TICKS;

    /**
     * The ticks a stage's scene stays as it is after its end marker, {@link #STAGE_TAIL_MILLIS}
     * rounded up.
     */
    static final int TRAIL_TICKS = Math.ceilDiv(STAGE_TAIL_MILLIS, SharedConstants.MILLIS_PER_TICK);

    private ClientGameTestStages() {}

    /** Starts a filmed stage. */
    public static void markStage(final String id) {
        markStage(id, StageOptions.DEFAULT);
    }

    /** Starts a filmed stage that declares what the runtime rules should expect of it. */
    public static void markStage(final String id, final StageOptions options) {
        Objects.requireNonNull(options, "options");
        stage(START_MARKER, id, options.liveCaption());
        RuntimeChecks.open(id.strip(), options);
    }

    /** Ends a filmed stage, and fails the test when it broke a runtime rule. */
    public static void endStage(final String id) {
        stage(END_MARKER, id, false);
        RuntimeChecks.close(id.strip());
    }

    /**
     * Declares that the open stage presses {@code key} (the attack or use key) every {@code
     * gapTicks} server ticks: R1 fails the stage when two presses of it are planned any other
     * number of ticks apart, or when a press does not reach the server on its planned tick.
     */
    public static void pressCadence(
            final ClientGameTestContext context,
            final Function<Options, KeyMapping> key,
            final int gapTicks) {
        Objects.requireNonNull(context, "context");
        Objects.requireNonNull(key, "key");
        context.runOnClient(
                client -> {
                    final KeyMapping mapping = key.apply(client.options);
                    RuntimeChecks.cadence(
                            mapping.saveString(),
                            RuntimeChecks.kindOf(client.options, mapping),
                            gapTicks);
                });
    }

    /**
     * Lets the film change the client setting {@code setting} (a name of the film profile, for
     * example {@code "fov"}) until the open stage ends, and says why in the event log. The profile
     * value is put back when the stage ends. Any other change to a profile setting fails R6. Fails
     * when no stage is open (use {@link #allowSettingForTake} for a setting the whole film
     * changes), when the name is unknown or when the reason is blank.
     */
    public static void allowSetting(
            final ClientGameTestContext context, final String setting, final String reason) {
        allow(context, setting, reason, false);
    }

    /**
     * As {@link #allowSetting}, for the whole take: the setting may differ from the film profile
     * from now until the recording stops, in every stage.
     */
    public static void allowSettingForTake(
            final ClientGameTestContext context, final String setting, final String reason) {
        allow(context, setting, reason, true);
    }

    private static void allow(
            final ClientGameTestContext context,
            final String setting,
            final String reason,
            final boolean forTake) {
        Objects.requireNonNull(context, "context");
        final FilmProfile profile = FilmProfile.forOptOut(setting, reason);
        context.runOnClient(_ -> RuntimeChecks.allowSetting(profile, reason.strip(), forTake));
    }

    /**
     * Holds the picture still for {@code ticks} client ticks inside the open stage, on purpose. The
     * recording's event log marks the hold, and R3 lets the picture stand still through it (and a
     * little either side) where it fails a still run of more than {@code MAX_FROZEN_FRAMES} frames
     * anywhere else in a stage.
     */
    public static void hold(final ClientGameTestContext context, final int ticks) {
        Objects.requireNonNull(context, "context");
        if (ticks < 1) {
            throw new IllegalArgumentException("ticks must be at least 1: " + ticks);
        }
        hold(() -> context.waitTicks(ticks), ticks);
    }

    /**
     * {@link #hold(ClientGameTestContext, int)} for a still that the film times itself, such as a
     * wait on the clock: runs {@code still}, which must keep the picture still, and marks it as a
     * hold.
     */
    public static void hold(final Runnable still) {
        hold(Objects.requireNonNull(still, "still"), RecordingEventLog.NO_TICKS);
    }

    private static void hold(final Runnable still, final int plannedTicks) {
        RecordingEvents.hold(true, plannedTicks);
        final int from = RuntimeChecks.clientTicks();
        try {
            still.run();
        } finally {
            RecordingEvents.hold(false, RuntimeChecks.clientTicks() - from);
        }
    }

    private static void stage(final String marker, final String id, final boolean liveCaption) {
        final long millis = GameCapture.timeUs() / 1000L;
        // The trim scripts read this line from the client log, so it prints to stdout, not through
        // a logger.
        System.out.println(markerLine(marker, millis, id));
        RecordingEvents.stage(START_MARKER.equals(marker), millis, id.strip(), liveCaption);
    }

    /**
     * Holds the step for {@link StepPacing}'s time as a declared hold, inside the stage because the
     * cut keeps only a {@link #TRAIL_TICKS} trail after the end marker, then ends the stage and
     * keeps the scene as it is for {@code holdAfterTicks}: the picture the cut keeps after the
     * marker must still show this stage.
     */
    public static void endStage(
            final ClientGameTestContext context, final String id, final int holdAfterTicks) {
        Objects.requireNonNull(context, "context");
        if (holdAfterTicks < 0) {
            throw new IllegalArgumentException(
                    "holdAfterTicks must not be negative: " + holdAfterTicks);
        }
        holdStep(context, stepHoldTicks(context, 0));
        endStage(id);
        context.waitTicks(holdAfterTicks);
    }

    /**
     * Holds the standard 1.0-second ({@value #END_OF_SCENARIO_FILLER_TICKS}-tick) end-of-scenario
     * filler beat as a declared hold, so R3 permits the still picture and every showcase ends each
     * scenario with consistent pacing.
     */
    public static void holdEndOfScenario(final ClientGameTestContext context) {
        hold(context, END_OF_SCENARIO_FILLER_TICKS);
    }

    /**
     * Ends a showcase scenario with at least {@link #END_OF_SCENARIO_FILLER_TICKS} (1.0 s) of
     * declared hold (or longer when {@link StepPacing} needs more reading time), then writes the
     * stage end marker and holds {@link #TRAIL_TICKS} after it.
     */
    public static void endScenario(final ClientGameTestContext context, final String id) {
        Objects.requireNonNull(context, "context");
        holdStep(context, stepHoldTicks(context, END_OF_SCENARIO_FILLER_TICKS));
        endStage(id);
        context.waitTicks(TRAIL_TICKS);
    }

    /**
     * Ends a filmed stage after {@link StepPacing}'s hold, and leaves the scene as it is for {@link
     * #TRAIL_TICKS}.
     */
    public static void endStage(final ClientGameTestContext context, final String id) {
        endStage(context, id, TRAIL_TICKS);
    }

    /**
     * {@code max(remaining rule hold, explicit)} for a step with {@code captionLines} lines of
     * caption shown {@code captionAgeTicks} ago and {@code chatLines} lines of chat whose newest
     * arrived {@code chatAgeTicks} ago.
     */
    static int stepHoldTicks(
            final int captionLines,
            final int captionAgeTicks,
            final int chatLines,
            final int chatAgeTicks,
            final int explicitTicks) {
        final int newestAge =
                Math.min(
                        captionLines > 0 ? captionAgeTicks : StepPacing.NO_TEXT,
                        chatLines > 0 ? chatAgeTicks : StepPacing.NO_TEXT);
        return Math.max(
                StepPacing.remainingHoldTicks(Math.addExact(captionLines, chatLines), newestAge),
                explicitTicks);
    }

    /**
     * {@link #stepHoldTicks(int, int, int, int, int)} for the text on screen now: the caption
     * panel's and the chat's.
     */
    static int stepHoldTicks(final ClientGameTestContext context, final int explicitTicks) {
        final ClientGameTestCommands.VisibleChat chat = ClientGameTestCommands.visibleChat(context);
        return stepHoldTicks(
                ClientGameTestRecordingHud.captionTextLines(),
                ClientGameTestRecordingHud.captionAgeTicks(),
                chat.lines(),
                chat.newestAgeTicks(),
                explicitTicks);
    }

    /** Holds {@code ticks} as a declared hold, or nothing when none are left. */
    static void holdStep(final ClientGameTestContext context, final int ticks) {
        if (ticks > 0) {
            hold(context, ticks);
        }
    }

    static String markerLine(final String marker, final long millis, final String id) {
        Objects.requireNonNull(marker, "marker");
        Objects.requireNonNull(id, "id");
        final String stage = id.strip();
        if (stage.isEmpty() || stage.chars().anyMatch(Character::isWhitespace)) {
            throw new IllegalArgumentException(
                    "A stage id is one non-blank token, because the trim scripts split the marker line on spaces: \""
                            + id
                            + "\"");
        }
        return marker + " " + millis + " " + stage;
    }
}
