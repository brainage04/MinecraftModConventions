package io.github.brainage04.minecraftmodconventions;

import java.util.Arrays;
import java.util.Locale;

final class StageChecks {
    enum Kind {
        ATTACK, USE, MOVE, HOTBAR, DROP, SWAP, PICK
    }

    static final int NO_PAYLOAD = -1;

    static final int INPUT_FORWARD = 1;
    static final int INPUT_BACKWARD = 2;
    static final int INPUT_LEFT = 4;
    static final int INPUT_RIGHT = 8;
    static final int INPUT_JUMP = 16;
    static final int INPUT_SHIFT = 32;
    static final int INPUT_SPRINT = 64;

    static final int STAGE_TAIL_TICKS = 4;

    static final int CAPTION_SETTLE_TICKS = 2;

    static final int HOTBAR_DELAY_TICKS = 1;

    static final int ARRIVAL_WINDOW_TICKS = 3;

    static final int MAX_PRESSES = 512;
    static final int MAX_ARRIVALS = 512;
    static final int MAX_CADENCES = 4;
    static final int MAX_SLIPS = 16;
    static final int NO_SERVER_TICK = -1;
    private static final int NOT_SET = -1;

    static final int NO_PRESS = -1;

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

    synchronized long beginProfile(long[] launch) {
        return profile.begin(launch);
    }

    synchronized long checkProfile(long[] current) {
        return profile.check(current, open);
    }

    synchronized long finishProfile(long[] current) {
        return profile.finish(current, open);
    }

    synchronized long heldProfileValue(int setting) {
        return profile.held(setting);
    }

    synchronized void allowSetting(FilmProfile setting, boolean forTake) {
        if (!forTake && !open) {
            throw new IllegalStateException("No stage is open to allow " + setting.id() + " in");
        }
        profile.allow(setting, forTake);
    }

    synchronized String outsideProfileFailure() {
        return profile.outsideFailure();
    }

    synchronized boolean isOpen() {
        return open;
    }

    synchronized String stage() {
        return stage;
    }

    /** The ticks since the open stage began, or as many as there can be while none is open. */
    synchronized int ticksSinceStart(int clientTick) {
        return open ? clientTick - startTick : Integer.MAX_VALUE;
    }

    synchronized String currentCaption() {
        return caption;
    }

    synchronized String stageOpenedByCaption(int clientTick) {
        return open && clientTick - startTick <= CAPTION_SETTLE_TICKS ? stage : null;
    }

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

    synchronized void pairTick(int clientTick, int serverTick, boolean paused) {
        if (open && serverTick != NO_SERVER_TICK && pairedServerTick != NO_SERVER_TICK
                && pairedClientTick == clientTick - 1 && serverTick - pairedServerTick != 1
                && !(paused && serverTick == pairedServerTick)) {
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

    synchronized void press(Kind kind, String key, boolean checked) {
        press(kind, key, checked, NO_PAYLOAD);
    }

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

    synchronized int stageSerial() {
        return stageSerial;
    }

    synchronized void skipPress(int press, int serial) {
        if (open && serial == stageSerial && press >= 0 && press < presses) {
            pressJudged[press] = false;
        }
    }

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

    synchronized void arrival(Kind kind, int serverTick) {
        arrival(kind, serverTick, NO_PAYLOAD);
    }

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

    synchronized void typedCommand(final String command) {
        final String failure = FilmCaptions.commandFailure(command, this.caption);
        if (failure != null && this.captionFailure == null) {
            this.captionFailure = "R4 FAIL stage " + this.stage + ": " + failure;
        }
    }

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

    private int expectedTick(int press) {
        if (pressKinds[press] != Kind.HOTBAR || pressPlanned[press] == NO_SERVER_TICK) {
            return pressPlanned[press];
        }
        return pressSlotSentServerTicks[press] != NO_SERVER_TICK ? pressSlotSentServerTicks[press]
                : pressPlanned[press] + HOTBAR_DELAY_TICKS;
    }

    private int arrivalsNeeded(int press) {
        return pressKinds[press] == Kind.USE && pressRequests[press] > 1 ? pressRequests[press] : 1;
    }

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
