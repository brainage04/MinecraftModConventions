package io.github.brainage04.minecraftmodconventions;

import java.util.Arrays;
import java.util.Locale;

/**
 * The runtime rules of a filmed stage, with no game state so they are unit-tested without a client.
 *
 * <ul>
 * <li><b>R1</b>: every scripted press reaches the server on its planned tick. A client tick that opens
 * while the stage runs is paired with a server tick ({@link #pairTick}); the planned tick of a press is the
 * server tick of the client tick after it, since the game sends the press in that tick. The server reports
 * every attack, use, movement input change and hotbar change it receives ({@link #arrival}). At the end marker each checked press needs an
 * arrival of its kind on its planned tick, no client tick between the first and the last checked press may
 * have advanced the server by more or less than one tick (the harness's test thread can take longer than a
 * server tick between two client ticks, which the film's presses must not straddle), and a key declared with
 * {@link #cadence} must have been pressed exactly that many server ticks apart.
 * <li><b>R2</b>: the end marker is not written before the stage's work is done: no checked press is still on
 * its way, the last caption change has been on screen {@link #STAGE_TAIL_TICKS}, the stage ran its declared
 * minimum, and it started and ended once with no other stage open.
 * <li><b>R4</b>: a caption changes only at the start of a stage, within {@link #CAPTION_SETTLE_TICKS} client
 * ticks of it, unless the stage declared a live caption.
 * </ul>
 *
 * <p>The per-tick calls ({@link #pairTick}, {@link #press}, {@link #arrival}, {@link #caption}) write into
 * arrays sized once and allocate nothing. A message is built only for a broken rule, and a stage that
 * outgrows an array fails R1 at its end marker.
 */
final class StageChecks {
    /**
     * What a press makes the server receive: an attack on an entity or a block, the use of an item, block or entity,
     * a change to the player's movement input (a movement, jump, sneak or sprint key), or a change of the selected
     * hotbar slot.
     */
    enum Kind {
        ATTACK, USE, MOVE, HOTBAR
    }

    /**
     * A caption that changed less than this many client ticks before the end marker may never be drawn: the cut
     * keeps a stage up to its marker, so a caption pushed on the marker's own tick is lost. It is the 4 ticks
     * Accelerated Damage's film used, 200 ms, ten frames of a 30 fps recording.
     */
    static final int STAGE_TAIL_TICKS = 4;

    /** The client ticks after a stage's start marker in which its own caption may still arrive. */
    static final int CAPTION_SETTLE_TICKS = 2;

    /**
     * The extra client ticks a hotbar press takes to reach the server. The slot changes in the tick after the
     * press, in {@code handleKeybinds}, and the game sends it from {@code MultiPlayerGameMode.tick}, which runs
     * before {@code handleKeybinds} in {@code Minecraft.tick} ({@code Minecraft.java:1775} and {@code :1789};
     * {@code MultiPlayerGameMode.java:297}, {@code :310-316}), so the packet leaves one tick later than an attack's.
     */
    static final int HOTBAR_DELAY_TICKS = 1;

    /** How far from its planned tick an arrival is still named as that press's, late or early. */
    static final int ARRIVAL_WINDOW_TICKS = 3;

    static final int MAX_PRESSES = 512;
    static final int MAX_ARRIVALS = 512;
    static final int MAX_CADENCES = 4;
    /** The client ticks that did not advance the server by one tick that a stage remembers; the first is named. */
    static final int MAX_SLIPS = 16;
    static final int NO_SERVER_TICK = -1;
    private static final int NOT_SET = -1;

    /**
     * The rules' verdict at an end marker: a message for each broken rule, or null for a rule that held, and how many
     * presses R1 judged, so a pass that judged none can be told from one that judged some.
     */
    record Verdict(String r1, String r2, String r4, int presses) {
        boolean ok() {
            return r1 == null && r2 == null && r4 == null;
        }

        String failures() {
            StringBuilder text = new StringBuilder();
            for (String failure : new String[] {r1, r2, r4}) {
                if (failure != null) {
                    text.append(text.isEmpty() ? "" : "\n").append(failure);
                }
            }
            return text.toString();
        }
    }

    private boolean open;
    private String stage = "";
    private StageOptions options = StageOptions.DEFAULT;
    private int startTick;
    private String openFailure;
    private String pendingFailure;
    private int pairedClientTick = NOT_SET;
    private int pairedServerTick = NO_SERVER_TICK;
    private final int[] slipClientTicks = new int[MAX_SLIPS];
    private final int[] slipServerTicks = new int[MAX_SLIPS];
    private final int[] slipDeltas = new int[MAX_SLIPS];
    private int slips;

    private final Kind[] pressKinds = new Kind[MAX_PRESSES];
    private final String[] pressKeys = new String[MAX_PRESSES];
    private final int[] pressClientTicks = new int[MAX_PRESSES];
    private final int[] pressPlanned = new int[MAX_PRESSES];
    private final boolean[] pressChecked = new boolean[MAX_PRESSES];
    private int presses;
    private final Kind[] arrivalKinds = new Kind[MAX_ARRIVALS];
    private final int[] arrivalTicks = new int[MAX_ARRIVALS];
    private int arrivals;
    private boolean overflow;
    private final String[] cadenceKeys = new String[MAX_CADENCES];
    private final int[] cadenceGaps = new int[MAX_CADENCES];
    private int cadences;

    private String caption = "";
    private int lastCaptionChange = NOT_SET;
    private String captionFailure;

    synchronized boolean isOpen() {
        return open;
    }

    synchronized String stage() {
        return stage;
    }

    /** The caption now on screen, or an empty text when none has been pushed. */
    synchronized String currentCaption() {
        return caption;
    }

    /** Drops the open stage with no verdict, and with it the presses and arrivals it collected. */
    synchronized void abandon() {
        open = false;
        Arrays.fill(pressKeys, 0, presses, null);
        Arrays.fill(pressKinds, 0, presses, null);
        Arrays.fill(arrivalKinds, 0, arrivals, null);
        presses = 0;
        arrivals = 0;
    }

    /** Starts a stage. Returns the R2 failure when another stage is still open, which the new stage then replaces. */
    synchronized String open(String id, StageOptions stageOptions, int clientTick) {
        String failure = open
                ? "R2 FAIL stage " + id + ": it started while stage " + stage + " was still open"
                : null;
        open = true;
        stage = id;
        options = stageOptions;
        startTick = clientTick;
        openFailure = failure;
        slips = 0;
        presses = 0;
        arrivals = 0;
        overflow = false;
        cadences = 0;
        captionFailure = null;
        return failure;
    }

    /**
     * A client tick, {@code clientTick} counting from the start of the run, that opened on server tick
     * {@code serverTick}, or {@link #NO_SERVER_TICK} when no server is running. A tick that is not one server
     * tick after the one before is remembered, and fails R1 when it falls between two checked presses.
     */
    synchronized void pairTick(int clientTick, int serverTick) {
        if (open && slips < MAX_SLIPS && serverTick != NO_SERVER_TICK && pairedServerTick != NO_SERVER_TICK
                && pairedClientTick == clientTick - 1 && serverTick - pairedServerTick != 1) {
            slipClientTicks[slips] = clientTick;
            slipServerTicks[slips] = serverTick;
            slipDeltas[slips] = serverTick - pairedServerTick;
            slips++;
        }
        pairedClientTick = clientTick;
        pairedServerTick = serverTick;
    }

    /**
     * A press of a key the server answers (attack, use, movement or hotbar) during the stage. {@code checked}
     * presses (the ones the game sends to the server, which the caller decides) and presses of a key declared with
     * {@link #cadence} must arrive on the tick planned for them.
     */
    synchronized void press(Kind kind, String key, boolean checked) {
        if (!open) {
            return;
        }
        if (presses == MAX_PRESSES) {
            overflow = true;
            return;
        }
        pressKinds[presses] = kind;
        pressKeys[presses] = key;
        pressClientTicks[presses] = pairedClientTick + 1;
        pressPlanned[presses] = pairedServerTick == NO_SERVER_TICK ? NO_SERVER_TICK
                : pairedServerTick + 1 + (kind == Kind.HOTBAR ? HOTBAR_DELAY_TICKS : 0);
        pressChecked[presses] = checked;
        presses++;
    }

    /** The server received an attack or use, on server tick {@code serverTick}. */
    synchronized void arrival(Kind kind, int serverTick) {
        if (!open) {
            return;
        }
        if (arrivals == MAX_ARRIVALS) {
            overflow = true;
            return;
        }
        arrivalKinds[arrivals] = kind;
        arrivalTicks[arrivals] = serverTick;
        arrivals++;
    }

    /** Declares that presses of {@code key} in this stage are {@code gapTicks} server ticks apart. */
    synchronized void cadence(String key, Kind kind, int gapTicks) {
        if (gapTicks < 1) {
            throw new IllegalArgumentException("gapTicks must be at least 1: " + gapTicks);
        }
        if (cadences == MAX_CADENCES) {
            throw new IllegalStateException("A stage declares at most " + MAX_CADENCES + " press cadences");
        }
        cadenceKeys[cadences] = key;
        cadenceGaps[cadences] = gapTicks;
        cadences++;
    }

    /** The caption now on screen. Returns the R4 failure when it changed mid-stage, or null. */
    synchronized String caption(String text, int clientTick) {
        if (text.equals(caption)) {
            return null;
        }
        caption = text;
        lastCaptionChange = clientTick;
        if (!open || options.liveCaption() || clientTick - startTick <= CAPTION_SETTLE_TICKS) {
            return null;
        }
        if (captionFailure == null) {
            captionFailure = String.format(Locale.ROOT,
                    "R4 FAIL stage %s: the caption changed to \"%s\" %d client ticks after the stage started, only the"
                            + " first %d are allowed",
                    stage, text, clientTick - startTick, CAPTION_SETTLE_TICKS);
        }
        return captionFailure;
    }

    /** Ends the stage at client tick {@code clientTick} and returns what each rule found. */
    synchronized Verdict close(String id, int clientTick) {
        if (!open) {
            return new Verdict(null, "R2 FAIL stage " + id + ": its end marker came with no stage open", null, 0);
        }
        if (!id.equals(stage)) {
            return new Verdict(null,
                    "R2 FAIL stage " + id + ": its end marker came while stage " + stage + " was open", null, 0);
        }
        String r1 = judgePresses();
        String r2 = pendingFailure != null ? pendingFailure : openFailure;
        if (r2 == null && clientTick - startTick < options.minTicks()) {
            r2 = String.format(Locale.ROOT,
                    "R2 FAIL stage %s: it ended after %d client ticks, the film declared at least %d",
                    stage, clientTick - startTick, options.minTicks());
        }
        if (r2 == null && lastCaptionChange >= startTick && clientTick - lastCaptionChange < STAGE_TAIL_TICKS) {
            r2 = String.format(Locale.ROOT,
                    "R2 FAIL stage %s: its last caption changed %d ticks before the end marker, it needs %d on screen",
                    stage, clientTick - lastCaptionChange, STAGE_TAIL_TICKS);
        }
        Verdict verdict = new Verdict(r1, r2, captionFailure, judgedPresses());
        open = false;
        Arrays.fill(pressKeys, 0, presses, null);
        Arrays.fill(pressKinds, 0, presses, null);
        Arrays.fill(arrivalKinds, 0, arrivals, null);
        presses = 0;
        arrivals = 0;
        return verdict;
    }

    /** R1. A press that had not arrived when the stage ended is left in {@link #pendingFailure}, an R2 failure. */
    private String judgePresses() {
        pendingFailure = null;
        if (overflow) {
            return String.format(Locale.ROOT,
                    "R1 FAIL stage %s: more than %d presses or arrivals in one stage", stage, MAX_PRESSES);
        }
        int firstSend = Integer.MAX_VALUE;
        int lastSend = Integer.MIN_VALUE;
        for (int press = 0; press < presses; press++) {
            if (pressPlanned[press] != NO_SERVER_TICK && isChecked(press)) {
                firstSend = Math.min(firstSend, pressClientTicks[press]);
                lastSend = Math.max(lastSend, pressClientTicks[press]);
            }
        }
        for (int slip = 0; slip < slips; slip++) {
            if (slipClientTicks[slip] > firstSend && slipClientTicks[slip] <= lastSend) {
                return String.format(Locale.ROOT,
                        "R1 FAIL stage %s: client tick %d started on server tick %d, %d server ticks after the client"
                                + " tick before it (it must be 1), between two scripted presses",
                        stage, slipClientTicks[slip], slipServerTicks[slip], slipDeltas[slip]);
            }
        }
        for (int press = 0; press < presses; press++) {
            if (pressPlanned[press] == NO_SERVER_TICK || !isChecked(press)) {
                continue;
            }
            int nearest = nearestArrival(pressKinds[press], pressPlanned[press]);
            if (nearest == NOT_SET) {
                if (pendingFailure == null) {
                    pendingFailure = String.format(Locale.ROOT,
                            "R2 FAIL stage %s: it ended before %s press #%d (planned for server tick %d) reached the"
                                    + " server",
                            stage, pressKeys[press], ordinal(press), pressPlanned[press]);
                }
            } else if (nearest != pressPlanned[press]) {
                return String.format(Locale.ROOT,
                        "R1 FAIL stage %s: %s press #%d (client tick %d) was planned for server tick %d and reached the"
                                + " server on tick %d",
                        stage, pressKeys[press], ordinal(press), pressClientTicks[press], pressPlanned[press], nearest);
            }
        }
        for (int declared = 0; declared < cadences; declared++) {
            int previous = NOT_SET;
            int number = 0;
            for (int press = 0; press < presses; press++) {
                if (!pressKeys[press].equals(cadenceKeys[declared]) || pressPlanned[press] == NO_SERVER_TICK) {
                    continue;
                }
                number++;
                if (previous != NOT_SET && pressPlanned[press] - previous != cadenceGaps[declared]) {
                    return String.format(Locale.ROOT,
                            "R1 FAIL stage %s: %s press #%d was planned %d server ticks after the one before it, the"
                                    + " film declared %d",
                            stage, cadenceKeys[declared], number, pressPlanned[press] - previous,
                            cadenceGaps[declared]);
                }
                previous = pressPlanned[press];
            }
        }
        return null;
    }

    private int judgedPresses() {
        int judged = 0;
        for (int press = 0; press < presses; press++) {
            if (pressPlanned[press] != NO_SERVER_TICK && isChecked(press)) {
                judged++;
            }
        }
        return judged;
    }

    private boolean isChecked(int press) {
        if (pressChecked[press]) {
            return true;
        }
        for (int declared = 0; declared < cadences; declared++) {
            if (pressKeys[press].equals(cadenceKeys[declared])) {
                return true;
            }
        }
        return false;
    }

    /** The arrival tick of {@code kind} nearest to {@code planned} within the window, or NOT_SET. An exact one wins. */
    private int nearestArrival(Kind kind, int planned) {
        int best = NOT_SET;
        for (int arrival = 0; arrival < arrivals; arrival++) {
            if (arrivalKinds[arrival] != kind) {
                continue;
            }
            int distance = Math.abs(arrivalTicks[arrival] - planned);
            if (distance == 0) {
                return planned;
            }
            if (distance <= ARRIVAL_WINDOW_TICKS && (best == NOT_SET || distance < Math.abs(best - planned))) {
                best = arrivalTicks[arrival];
            }
        }
        return best;
    }

    /** The position of a press among the presses of its own key in this stage, from 1. */
    private int ordinal(int press) {
        int number = 0;
        for (int earlier = 0; earlier <= press; earlier++) {
            if (pressKeys[earlier].equals(pressKeys[press])) {
                number++;
            }
        }
        return number;
    }
}
