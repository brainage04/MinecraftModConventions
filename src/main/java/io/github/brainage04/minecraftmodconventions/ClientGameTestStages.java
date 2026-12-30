package io.github.brainage04.minecraftmodconventions;

import java.util.Objects;
import java.util.Set;
import java.util.function.Function;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.SharedConstants;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Options;

public final class ClientGameTestStages {
    static final String START_MARKER = "STAGE_START";
    static final String END_MARKER = "STAGE_END";

    public static final int STAGE_TAIL_TICKS = StageChecks.STAGE_TAIL_TICKS;

    static final int STAGE_TAIL_MILLIS = 200;

    public static final int END_OF_SCENARIO_FILLER_TICKS =
            ShowcaseStandard.END_OF_SCENARIO_FILLER_TICKS;

    static final int TRAIL_TICKS = Math.ceilDiv(STAGE_TAIL_MILLIS, SharedConstants.MILLIS_PER_TICK);

    private ClientGameTestStages() {}

    public static void markStage(final String id) {
        markStage(id, StageOptions.DEFAULT);
    }

    public static void markStage(final String id, final StageOptions options) {
        Objects.requireNonNull(options, "options");
        stage(START_MARKER, id, options.liveCaption());
        RuntimeChecks.open(id.strip(), options);
    }

    public static void endStage(final String id) {
        stage(END_MARKER, id, false);
        RuntimeChecks.close(id.strip());
    }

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

    public static void allowSetting(
            final ClientGameTestContext context, final String setting, final String reason) {
        allow(context, setting, reason, false);
    }

    public static void allowSettingForTake(
            final ClientGameTestContext context, final String setting, final String reason) {
        allow(context, setting, reason, true);
    }

    /**
     * Lets one change happen in the open stage without a visible input. R20 names it: {@code "gamerule <id>"},
     * {@code "config <file>"}, {@code "option <caption>"}, {@code "command reply"}, {@code "screen <class name>"}
     * or {@code "console /<exact command>"}. Not a waiver for a hidden player command, Key Binds or a wrong target.
     */
    public static void allowHiddenChange(
            final ClientGameTestContext context, final String name, final String reason) {
        allowHiddenChange(context, name, reason, false);
    }

    /** {@link #allowHiddenChange} for the whole take. */
    public static void allowHiddenChangeForTake(
            final ClientGameTestContext context, final String name, final String reason) {
        allowHiddenChange(context, name, reason, true);
    }

    private static void allowHiddenChange(
            final ClientGameTestContext context,
            final String name,
            final String reason,
            final boolean forTake) {
        Objects.requireNonNull(context, "context");
        if (name.isBlank() || reason.isBlank()) {
            throw new IllegalArgumentException("Name the change and the reason why the film cannot show its cause");
        }
        context.runOnClient(_ -> RuntimeChecks.allowHiddenChange(name.strip(), reason.strip(), forTake));
    }

    /** Lets the open stage lay this item, such as {@code "minecraft:leather"}, down and pick it up again (R21). */
    public static void allowItemDetour(
            final ClientGameTestContext context, final String item, final String reason) {
        Objects.requireNonNull(context, "context");
        if (item.isBlank() || reason.isBlank()) {
            throw new IllegalArgumentException("Name the item and the reason why it is laid down first");
        }
        context.runOnClient(_ -> RuntimeChecks.allowItemDetour(item.strip(), reason.strip()));
    }

    /** Lets the camera turn after the open stage's last input, to show what only a turn can show (R22). */
    public static void allowClosingTurn(
            final ClientGameTestContext context, final String shown, final String reason) {
        Objects.requireNonNull(context, "context");
        if (shown.isBlank() || reason.isBlank()) {
            throw new IllegalArgumentException("Name what the closing turn shows and why only a turn can show it");
        }
        context.runOnClient(_ -> RuntimeChecks.allowClosingTurn(shown.strip(), reason.strip()));
    }

    /** Lets text of the open stage appear at once, such as a command that a click puts into the chat (R26). */
    public static void allowInstantText(
            final ClientGameTestContext context, final String text, final String reason) {
        Objects.requireNonNull(context, "context");
        if (text.isBlank() || reason.isBlank()) {
            throw new IllegalArgumentException("Name the text and why it isn't typed");
        }
        context.runOnClient(_ -> RuntimeChecks.allowInstantText(text.strip(), reason.strip()));
    }

    /** Says why the player walks in the open stage. R24 fails a scene that would work from one spot. */
    public static void allowWalk(final ClientGameTestContext context, final String reason) {
        allowMove(context, FilmMove.WALK, reason);
    }

    /** Says why the camera turns in the open stage. R24 fails a scene that would work with one view. */
    public static void allowTurn(final ClientGameTestContext context, final String reason) {
        allowMove(context, FilmMove.TURN, reason);
    }

    /** Says why the open stage starts at another place or view than the stage before it (R25). */
    public static void allowNewStart(final ClientGameTestContext context, final String reason) {
        allowMove(context, FilmMove.NEW_START, reason);
    }

    private static void allowMove(
            final ClientGameTestContext context, final FilmMove move, final String reason) {
        Objects.requireNonNull(context, "context");
        if (reason.isBlank()) {
            throw new IllegalArgumentException("Name what the scene needs this for");
        }
        context.runOnClient(_ -> RuntimeChecks.allowMove(move, reason.strip()));
    }

    /**
     * Lets the named parts of ridden models, such as tassels, touch the ground for the whole take. R9 leaves out only
     * these parts and still measures the rest of the model and its riders.
     */
    public static void allowPartsInGround(
            final ClientGameTestContext context, final Set<String> parts, final String reason) {
        Objects.requireNonNull(context, "context");
        if (parts.isEmpty() || reason.isBlank()) {
            throw new IllegalArgumentException("Name the parts and the reason they may touch the ground");
        }
        context.runOnClient(_ -> RuntimeChecks.allowPartsInGround(parts, reason.strip()));
    }

    /**
     * Lets chunks arrive and be drawn for the whole take, for a film whose subject is flying to chunks the client does
     * not have yet. R13 still fails a scene in which a chunk in view is missing.
     */
    public static void allowArrivingChunks(final ClientGameTestContext context, final String reason) {
        Objects.requireNonNull(context, "context");
        if (reason.isBlank()) {
            throw new IllegalArgumentException("Name the reason why chunks arrive during the film");
        }
        context.runOnClient(_ -> RuntimeChecks.allowArrivingChunks(reason.strip()));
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

    public static void hold(final ClientGameTestContext context, final int ticks) {
        Objects.requireNonNull(context, "context");
        if (ticks < 1) {
            throw new IllegalArgumentException("ticks must be at least 1: " + ticks);
        }
        hold(() -> context.waitTicks(ticks), ticks);
    }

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
        System.out.println(markerLine(marker, millis, id));
        RecordingEvents.stage(START_MARKER.equals(marker), millis, id.strip(), liveCaption);
    }

    public static void endStage(
            final ClientGameTestContext context, final String id, final int holdAfterTicks) {
        Objects.requireNonNull(context, "context");
        if (holdAfterTicks < 0) {
            throw new IllegalArgumentException(
                    "holdAfterTicks must not be negative: " + holdAfterTicks);
        }
        hold(context, END_OF_SCENARIO_FILLER_TICKS);
        endStage(id);
        context.waitTicks(holdAfterTicks);
    }

    /** Holds an open stage until its first second has passed. The first step of a stage does this by itself. */
    public static void holdStartOfScenario(final ClientGameTestContext context) {
        Objects.requireNonNull(context, "context");
        holdStep(context, ShowcaseStandard.SCENARIO_PADDING_TICKS - RuntimeChecks.stageTicks());
    }

    public static void holdEndOfScenario(final ClientGameTestContext context) {
        hold(context, END_OF_SCENARIO_FILLER_TICKS);
    }

    public static void endScenario(final ClientGameTestContext context, final String id) {
        endStage(context, id, TRAIL_TICKS);
    }

    public static void endStage(final ClientGameTestContext context, final String id) {
        endStage(context, id, TRAIL_TICKS);
    }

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

    static int stepHoldTicks(final ClientGameTestContext context, final int explicitTicks) {
        final ClientGameTestCommands.VisibleChat chat = ClientGameTestCommands.visibleChat(context);
        return stepHoldTicks(
                ClientGameTestRecordingHud.captionTextLines(),
                ClientGameTestRecordingHud.captionAgeTicks(),
                chat.lines(),
                chat.newestAgeTicks(),
                explicitTicks);
    }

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
