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
 * arrival of its kind on its planned tick (a use click that made several requests needs one arrival for each,
 * {@link #useRequests}), no client tick between the first and the last checked press may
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
     * a change to the player's movement input (a movement, jump, sneak or sprint key), a change of the selected
     * hotbar slot, a drop of the held item, a swap with the offhand, or a pick of the targeted block or entity.
     */
    enum Kind {
        ATTACK, USE, MOVE, HOTBAR, DROP, SWAP, PICK
    }

    /** A press or arrival that carries no payload: it matches any payload of its kind. */
    static final int NO_PAYLOAD = -1;

    /**
     * The bits of a movement packet's input state, in the order {@code Input.STREAM_CODEC} writes them: forward,
     * backward, left, right, jump, shift, sprint. One {@code ServerboundPlayerInputPacket} can carry several.
     */
    static final int INPUT_FORWARD = 1;
    static final int INPUT_BACKWARD = 2;
    static final int INPUT_LEFT = 4;
    static final int INPUT_RIGHT = 8;
    static final int INPUT_JUMP = 16;
    static final int INPUT_SHIFT = 32;
    static final int INPUT_SPRINT = 64;

    /**
     * A caption that changed less than this many client ticks before the end marker may never be drawn: the cut
     * keeps a stage up to its marker, so a caption pushed on the marker's own tick is lost. It is the 4 ticks
     * Accelerated Damage's film used, 200 ms, six frames of a 30 fps recording.
     */
    static final int STAGE_TAIL_TICKS = 4;

    /** The client ticks after a stage's start marker in which its own caption may still arrive. */
    static final int CAPTION_SETTLE_TICKS = 2;

    /**
     * The extra client ticks a hotbar press is planned after the tick that handles it, until the game's own send is
     * seen ({@link #carriedItemSent}). The slot changes in the tick after the press, in {@code handleKeybinds}, and
     * the game sends it from {@code MultiPlayerGameMode.tick}, which runs before {@code handleKeybinds} in
     * {@code Minecraft.tick} ({@code Minecraft.java:1775} and {@code :1789}; {@code MultiPlayerGameMode.java:296-297},
     * {@code :310-316}), so a lone press has its packet one tick later than an attack's. Any action in the same
     * {@code handleKeybinds} that calls {@code ensureHasSentCarriedItem} sends it earlier, in the handling tick
     * itself.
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

    /** What {@link #press} returns when it recorded nothing: no stage is open, or the stage outgrew its arrays. */
    static final int NO_PRESS = -1;

    /**
     * The rules' verdict at an end marker: a message for each broken rule, or null for a rule that held, and how many
     * presses R1 judged, so a pass that judged none can be told from one that judged some.
     */
    record Verdict(String r1, String r2, String r4, String r6, int presses) {
        boolean ok() {
            return r1 == null && r2 == null && r4 == null && r6 == null;
        }

        String failures() {
            StringBuilder text = new StringBuilder();
            for (String failure : new String[] {r1, r2, r4, r6}) {
                if (failure != null) {
                    text.append(text.isEmpty() ? "" : "\n").append(failure);
                }
            }
            return text.toString();
        }
    }

    private boolean open;
    private int stageSerial;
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
    private int totalSlips;

    private final Kind[] pressKinds = new Kind[MAX_PRESSES];
    private final String[] pressKeys = new String[MAX_PRESSES];
    private final int[] pressClientTicks = new int[MAX_PRESSES];
    private final int[] pressPlanned = new int[MAX_PRESSES];
    private final boolean[] pressChecked = new boolean[MAX_PRESSES];
    private final boolean[] pressJudged = new boolean[MAX_PRESSES];
    private final int[] pressPayloads = new int[MAX_PRESSES];
    private final int[] pressSendServerTicks = new int[MAX_PRESSES];
    private final int[] pressSlipsAtSend = new int[MAX_PRESSES];
    private final int[] pressSentClientTicks = new int[MAX_PRESSES];
    private final int[] pressSlotSentServerTicks = new int[MAX_PRESSES];
    private final int[] pressRequests = new int[MAX_PRESSES];
    private int presses;
    private final Kind[] arrivalKinds = new Kind[MAX_ARRIVALS];
    private final int[] arrivalTicks = new int[MAX_ARRIVALS];
    private final int[] arrivalPayloads = new int[MAX_ARRIVALS];
    private final boolean[] arrivalConsumed = new boolean[MAX_ARRIVALS];
    private int arrivals;
    private boolean overflow;
    private final String[] cadenceKeys = new String[MAX_CADENCES];
    private final int[] cadenceGaps = new int[MAX_CADENCES];
    private int cadences;

    private String caption = "";
    private int lastCaptionChange = NOT_SET;
    private String captionFailure;
    private final FilmProfileGuard profile = new FilmProfileGuard();

    /**
     * Starts holding the film profile: the settings held from launch take {@code launch}, and the mask of the
     * settings whose value differs from what is now held, which the caller writes, comes back.
     */
    synchronized long beginProfile(long[] launch) {
        return profile.begin(launch);
    }

    /** The mask of settings that {@code current} has drifted on and the caller puts back; see {@link FilmProfileGuard#check}. */
    synchronized long checkProfile(long[] current) {
        return profile.check(current, open);
    }

    synchronized long finishProfile(long[] current) {
        return profile.finish(current, open);
    }

    synchronized long heldProfileValue(int setting) {
        return profile.held(setting);
    }

    /** Lets the film change {@code setting} for the open stage, or for the whole take when {@code forTake}. */
    synchronized void allowSetting(FilmProfile setting, boolean forTake) {
        if (!forTake && !open) {
            throw new IllegalStateException("No stage is open to allow " + setting.id() + " in");
        }
        profile.allow(setting, forTake);
    }

    /** The R6 failure of drift outside every stage, at the take's end, or null. */
    synchronized String outsideProfileFailure() {
        return profile.outsideFailure();
    }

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

    /**
     * The open stage when a caption pushed on client tick {@code clientTick} is the stage's own, one that came within
     * {@link #CAPTION_SETTLE_TICKS} of its start marker (the window {@link #caption} gives R4), else null.
     */
    synchronized String stageOpenedByCaption(int clientTick) {
        return open && clientTick - startTick <= CAPTION_SETTLE_TICKS ? stage : null;
    }

    /**
     * Drops the open stage with no verdict, and with it the presses and arrivals it collected. Returns the stage's R6
     * failure, which the caller reports, or null.
     */
    synchronized String abandon() {
        String drift = open ? profile.closeStage(stage) : null;
        open = false;
        stageSerial++;
        Arrays.fill(pressKeys, 0, presses, null);
        Arrays.fill(pressKinds, 0, presses, null);
        Arrays.fill(arrivalKinds, 0, arrivals, null);
        presses = 0;
        arrivals = 0;
        return drift;
    }

    /** Starts a stage. Returns the R2 failure when another stage is still open, which the new stage then replaces. */
    synchronized String open(String id, StageOptions stageOptions, int clientTick) {
        String failure = open
                ? "R2 FAIL stage " + id + ": it started while stage " + stage + " was still open"
                : null;
        open = true;
        stageSerial++;
        profile.openStage();
        stage = id;
        options = stageOptions;
        startTick = clientTick;
        openFailure = failure;
        slips = 0;
        totalSlips = 0;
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
        if (open && serverTick != NO_SERVER_TICK && pairedServerTick != NO_SERVER_TICK
                && pairedClientTick == clientTick - 1 && serverTick - pairedServerTick != 1) {
            totalSlips++;
            if (slips < MAX_SLIPS) {
                slipClientTicks[slips] = clientTick;
                slipServerTicks[slips] = serverTick;
                slipDeltas[slips] = serverTick - pairedServerTick;
                slips++;
            }
        }
        for (int press = presses - 1; press >= 0 && pressClientTicks[press] >= clientTick; press--) {
            if (pressClientTicks[press] == clientTick) {
                pressSendServerTicks[press] = serverTick;
                pressSlipsAtSend[press] = totalSlips;
                if (serverTick != NO_SERVER_TICK && pressPlanned[press] != NO_SERVER_TICK) {
                    pressPlanned[press] = serverTick;
                }
            }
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
        press(kind, key, checked, NO_PAYLOAD);
    }

    /**
     * As {@link #press(Kind, String, boolean)}, with the payload its packet must carry: the slot for a hotbar
     * press, the {@code INPUT_} bit for a movement press.
     */
    synchronized int press(Kind kind, String key, boolean checked, int payload) {
        if (!open) {
            return NO_PRESS;
        }
        if (presses == MAX_PRESSES) {
            overflow = true;
            return NO_PRESS;
        }
        pressKinds[presses] = kind;
        pressKeys[presses] = key;
        pressClientTicks[presses] = pairedClientTick + 1;
        pressPlanned[presses] = pairedServerTick == NO_SERVER_TICK ? NO_SERVER_TICK : pairedServerTick + 1;
        pressChecked[presses] = checked;
        pressJudged[presses] = true;
        pressPayloads[presses] = payload;
        pressSentClientTicks[presses] = pressClientTicks[presses];
        pressSlotSentServerTicks[presses] = NO_SERVER_TICK;
        pressRequests[presses] = NOT_SET;
        pressSendServerTicks[presses] = NO_SERVER_TICK;
        pressSlipsAtSend[presses] = NOT_SET;
        presses++;
        return presses - 1;
    }

    /** Identifies the open stage, so a press index kept across a marker is not applied to the next stage. */
    synchronized int stageSerial() {
        return stageSerial;
    }

    /**
     * Takes back a press the game turned out not to send: it is no longer judged, counted, or part of a cadence or of
     * the first and last send. Ignored when the stage it was made in has ended ({@code serial} from
     * {@link #stageSerial} when the press was made).
     */
    synchronized void skipPress(int press, int serial) {
        if (open && serial == stageSerial && press >= 0 && press < presses) {
            pressJudged[press] = false;
        }
    }

    /**
     * One {@code Minecraft.startUseItem} call in the current client tick sent {@code count} use requests. The group
     * goes to the first use press of this tick that has none yet, so the click answers its own requests: a press
     * needs one arrival for each, since the server handles one packet for each request. A group of no request goes
     * to no press, which then still needs one arrival, and a group with no press of its tick (the held-key repeat
     * at {@code Minecraft.java:1964-1966}) is dropped.
     */
    synchronized void useRequests(int count) {
        if (!open || count <= 0) {
            return;
        }
        int first = presses;
        while (first > 0 && pressClientTicks[first - 1] >= pairedClientTick) {
            first--;
        }
        for (int press = first; press < presses; press++) {
            if (pressKinds[press] == Kind.USE && pressClientTicks[press] == pairedClientTick
                    && pressRequests[press] == NOT_SET) {
                pressRequests[press] = count;
                return;
            }
        }
    }

    /**
     * The client sent a set-carried-item packet for {@code slot} during the current client tick. It is the send of
     * the first hotbar press for that slot that is still judged, unanswered so far and made no later than this tick:
     * the game takes one click of a slot per tick, so a press can wait several ticks before its click is consumed. That
     * press is planned for the server tick this client tick started on, whichever path made the game send the slot.
     */
    synchronized void carriedItemSent(int slot) {
        if (!open || pairedServerTick == NO_SERVER_TICK) {
            return;
        }
        for (int press = 0; press < presses; press++) {
            if (pressKinds[press] == Kind.HOTBAR && pressJudged[press] && pressClientTicks[press] <= pairedClientTick
                    && pressSlotSentServerTicks[press] == NO_SERVER_TICK
                    && (pressPayloads[press] == NO_PAYLOAD || pressPayloads[press] == slot)) {
                pressSlotSentServerTicks[press] = pairedServerTick;
                pressSentClientTicks[press] = pairedClientTick;
                pressSendServerTicks[press] = pairedServerTick;
                pressSlipsAtSend[press] = totalSlips;
                return;
            }
        }
    }

    /** The server received a packet of {@code kind} on server tick {@code serverTick}, carrying no payload. */
    synchronized void arrival(Kind kind, int serverTick) {
        arrival(kind, serverTick, NO_PAYLOAD);
    }

    /** The server received a packet of {@code kind} on server tick {@code serverTick}, carrying {@code payload}. */
    synchronized void arrival(Kind kind, int serverTick, int payload) {
        if (!open) {
            return;
        }
        if (arrivals == MAX_ARRIVALS) {
            overflow = true;
            return;
        }
        arrivalKinds[arrivals] = kind;
        arrivalTicks[arrivals] = serverTick;
        arrivalPayloads[arrivals] = payload;
        arrivalConsumed[arrivals] = false;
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
            return new Verdict(null, "R2 FAIL stage " + id + ": its end marker came with no stage open", null, null, 0);
        }
        if (!id.equals(stage)) {
            String failure = "R2 FAIL stage " + id + ": its end marker came while stage " + stage + " was open";
            return new Verdict(null, failure, null, abandon(), 0);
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
        Verdict verdict = new Verdict(r1, r2, captionFailure, profile.closeStage(stage), judgedPresses());
        open = false;
        stageSerial++;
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
        int firstSendPress = NOT_SET;
        int lastSendPress = NOT_SET;
        for (int press = 0; press < presses; press++) {
            if (pressPlanned[press] != NO_SERVER_TICK && isChecked(press)) {
                if (pressSentClientTicks[press] < firstSend) {
                    firstSend = pressSentClientTicks[press];
                    firstSendPress = press;
                }
                if (pressSentClientTicks[press] > lastSend) {
                    lastSend = pressSentClientTicks[press];
                    lastSendPress = press;
                }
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
        if (firstSendPress != NOT_SET && slipsAtSend(lastSendPress) > slipsAtSend(firstSendPress)) {
            return String.format(Locale.ROOT,
                    "R1 FAIL stage %s: %d client ticks between two scripted presses did not start one server tick"
                            + " after the client tick before them",
                    stage, slipsAtSend(lastSendPress) - slipsAtSend(firstSendPress));
        }
        for (int press = 0; press < presses; press++) {
            if (pressPlanned[press] == NO_SERVER_TICK || !isChecked(press)) {
                continue;
            }
            int expected = expectedTick(press);
            int needed = arrivalsNeeded(press);
            for (int request = 0; request < needed; request++) {
                int arrival = answeringArrival(press);
                if (arrival == NOT_SET) {
                    if (pendingFailure == null) {
                        pendingFailure = String.format(Locale.ROOT,
                                "R2 FAIL stage %s: it ended before %s press #%d (planned for server tick %d) reached"
                                        + " the server%s",
                                stage, pressKeys[press], ordinal(press), expected,
                                needed == 1 ? "" : " with all " + needed + " of its requests");
                    }
                    break;
                }
                if (arrivalTicks[arrival] != expected) {
                    String sentOn = pressSendServerTicks[press] == NO_SERVER_TICK ? ""
                            : String.format(Locale.ROOT, " (the client tick that sent it started on server tick %d)",
                                    pressSendServerTicks[press]);
                    return String.format(Locale.ROOT,
                            "R1 FAIL stage %s: %s press #%d (client tick %d) was planned for server tick %d and"
                                    + " reached the server on tick %d%s",
                            stage, pressKeys[press], ordinal(press), pressClientTicks[press], expected,
                            arrivalTicks[arrival], sentOn);
                }
            }
        }
        for (int declared = 0; declared < cadences; declared++) {
            int previous = NOT_SET;
            int number = 0;
            for (int press = 0; press < presses; press++) {
                if (!pressJudged[press] || !pressKeys[press].equals(cadenceKeys[declared])
                        || pressPlanned[press] == NO_SERVER_TICK) {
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

    /** The slips counted up to and including the client tick that sent {@code press}, or all of them if it never paired. */
    private int slipsAtSend(int press) {
        return pressSlipsAtSend[press] == NOT_SET ? totalSlips : pressSlipsAtSend[press];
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
        if (!pressJudged[press]) {
            return false;
        }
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

    /**
     * The arrival that answers {@code press}, or NOT_SET. An arrival on the expected tick wins, else the nearest one
     * within the window. A packet that answers one press (everything but movement) is used up, so a second press
     * needs an arrival of its own. A movement packet carries every key that is down, so it may answer several.
     */
    private int answeringArrival(int press) {
        Kind kind = pressKinds[press];
        int best = NOT_SET;
        int bestDistance = Integer.MAX_VALUE;
        for (int arrival = 0; arrival < arrivals; arrival++) {
            if (arrivalKinds[arrival] != kind || kind != Kind.MOVE && arrivalConsumed[arrival]
                    || !payloadAnswers(press, arrival)) {
                continue;
            }
            int distance = Math.abs(arrivalTicks[arrival] - expectedTick(press));
            if (distance <= ARRIVAL_WINDOW_TICKS && distance < bestDistance) {
                best = arrival;
                bestDistance = distance;
            }
        }
        if (best != NOT_SET && kind != Kind.MOVE) {
            arrivalConsumed[best] = true;
        }
        return best;
    }

    private boolean payloadAnswers(int press, int arrival) {
        int wanted = pressPayloads[press];
        int carried = arrivalPayloads[arrival];
        if (wanted == NO_PAYLOAD || carried == NO_PAYLOAD) {
            return true;
        }
        return pressKinds[press] == Kind.MOVE ? (carried & wanted) != 0 : carried == wanted;
    }

    /**
     * The server tick {@code press}'s packet must be handled on: the server tick of the client tick that sent it. A
     * hotbar press whose slot send was seen ({@link #carriedItemSent}) is planned for that send. One whose send was
     * not seen is planned {@link #HOTBAR_DELAY_TICKS} after the tick that handles it, so it still fails when the
     * packet comes at another tick or never.
     */
    private int expectedTick(int press) {
        if (pressKinds[press] != Kind.HOTBAR || pressPlanned[press] == NO_SERVER_TICK) {
            return pressPlanned[press];
        }
        return pressSlotSentServerTicks[press] != NO_SERVER_TICK ? pressSlotSentServerTicks[press]
                : pressPlanned[press] + HOTBAR_DELAY_TICKS;
    }

    /** The arrivals {@code press} needs: one for each request its use click sent, and one for any other press. */
    private int arrivalsNeeded(int press) {
        return pressKinds[press] == Kind.USE && pressRequests[press] > 1 ? pressRequests[press] : 1;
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
