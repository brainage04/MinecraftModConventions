package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.world.entity.player.Inventory;
import net.minecraft.world.entity.player.Input;

import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.function.LongConsumer;

/**
 * The game side of the runtime rules ({@link StageChecks}): it feeds them the client and server ticks, the keys
 * the client receives and what the server receives, and turns a broken rule at an end marker into an
 * {@link AssertionError} that names the rule, so the take fails.
 *
 * <p>While a stage is open and a server is running, each client tick waits for the server to start its tick
 * first. The harness runs the two ticks in parallel, and a press sent before the server thread reaches its tick
 * is handled at the head of that tick ({@code MinecraftServer.processPacketsAndTick}, {@code MinecraftServer.java:985-993}
 * in the 26.3 server sources, runs {@code processQueuedPackets} before {@code tickServer}), ahead of the
 * {@code START_SERVER_TICK} callback that publishes the tick, so the server counts it one tick earlier than a
 * press sent after the callback. Under CPU load that moved presses sent five client ticks apart to four and six
 * server ticks apart. With the wait, one client tick is one server tick.
 *
 * <p>Everything here does nothing outside a film: the checks run from {@link #beginFilm}, which the recorder calls
 * when it starts recording a film ({@link GameTestRecorderEnvironment#isFilm}) and which gives the film a clean
 * state, to {@link #endFilm}. A unit test and a client test that is not a film see no rule.
 */
public final class RuntimeChecks {
    /** How long a client tick waits for the server to start its tick before the take fails. */
    static final long GUARD_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(5);

    /** The {@code stage_id} of the R6 verdict for drift while no stage was open. */
    static final String OUTSIDE_ANY_STAGE = "";

    /** The attack, use, pick and hotbar presses waiting to be settled; presses beyond it are left judged. */
    static final int MAX_PENDING_PRESSES = 64;

    private static volatile StageChecks checks = new StageChecks();

    private static volatile boolean active;
    private static volatile int clientTick;
    private static volatile int serverTick = StageChecks.NO_SERVER_TICK;
    private static volatile int clientSeenServerTick = StageChecks.NO_SERVER_TICK;
    private static volatile long guardTimeoutNanos = GUARD_TIMEOUT_NANOS;
    private static volatile boolean explicitSeen;
    private static volatile boolean captionSpanOpen;
    private static volatile long captionSpanStartMillis;
    private static volatile UUID filmingPlayer;
    private static volatile AssertionError failureAtWorldClear;
    private static final StageChecks.Kind[] pendingKinds = new StageChecks.Kind[MAX_PENDING_PRESSES];
    private static final int[] pendingPresses = new int[MAX_PENDING_PRESSES];
    private static final int[] pendingSerials = new int[MAX_PENDING_PRESSES];
    private static final int[] pendingPayloads = new int[MAX_PENDING_PRESSES];
    private static final int[] pendingTicks = new int[MAX_PENDING_PRESSES];
    private static int pendingCount;
    private static final long[] observedSettings = new long[FilmProfile.COUNT];
    private static volatile int attackPacketsThisTick;
    private static volatile int useGroupsThisTick;
    private static volatile int pickPacketsThisTick;
    private static final int[] carriedItemSendsThisTick = new int[Inventory.SELECTION_SIZE];
    private static final int[] carriedItemSendsLeft = new int[Inventory.SELECTION_SIZE];
    private static final int[] nextHotbarConsumeTicks = new int[Inventory.SELECTION_SIZE];
    private static boolean useClickOpen;
    private static int useClickRequests;
    private static boolean registered;

    /** The keys a press of which the server may answer, by what each key does. */
    enum Role {
        ATTACK, USE, MOVE, HOTBAR, DROP, SWAP, PICK, OTHER
    }

    private RuntimeChecks() {
    }

    /** Registers the hooks once. The rules stay off until a film begins. */
    static synchronized void initialize() {
        if (!registered) {
            ClientTickEvents.START_CLIENT_TICK.register(_ -> startClientTick());
            ClientTickEvents.END_CLIENT_TICK.register(_ -> endClientTick());
            ServerTickEvents.START_SERVER_TICK.register(server -> serverTickStarted(server.getTickCount()));
            ServerLifecycleEvents.SERVER_STOPPED.register(_ -> serverStopped());
            registered = true;
        }
    }

    /**
     * Starts a film's checks with a clean state: no stage, no caption span, no earlier film's markers. The recorder
     * calls it when it starts recording.
     */
    static void beginFilm() {
        checks = new StageChecks();
        explicitSeen = false;
        captionSpanOpen = false;
        failureAtWorldClear = null;
        pendingCount = 0;
        attackPacketsThisTick = 0;
        useGroupsThisTick = 0;
        pickPacketsThisTick = 0;
        Arrays.fill(carriedItemSendsThisTick, 0);
        Arrays.fill(nextHotbarConsumeTicks, 0);
        useClickOpen = false;
        clientSeenServerTick = serverTick;
        active = true;
    }

    /**
     * Ends a film's checks when the recording stops: the last caption span ends here, and a marked stage still open
     * fails R2 naming it, because the film ended before its end marker. The checks are off afterwards.
     */
    static void endFilm() {
        if (!active) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client == null) {
            endFilm(null, null);
        } else {
            FilmProfileOptions.read(client, observedSettings);
            endFilm(observedSettings, mask -> putBack(client, mask));
        }
    }

    static void endFilm(long[] current, LongConsumer restore) {
        if (!active) {
            return;
        }
        try {
            if (current != null) {
                restore.accept(checks.finishProfile(current));
            }
            AssertionError found = failureAtWorldClear;
            failureAtWorldClear = null;
            closeCaptionSpan();
            if (found != null) {
                throw found;
            }
            if (checks.isOpen()) {
                String id = checks.stage();
                String failure = "R2 FAIL stage " + id + ": the film ended before its end marker";
                RecordingEvents.ruleCheck(id, "R2", failure);
                String drift = checks.abandon();
                if (drift != null) {
                    RecordingEvents.ruleCheck(id, "R6", drift);
                    failure += "\n" + drift;
                }
                throw new AssertionError(failure);
            }
            String drift = checks.outsideProfileFailure();
            if (drift != null) {
                RecordingEvents.ruleCheck(OUTSIDE_ANY_STAGE, "R6", drift);
                throw new AssertionError(drift);
            }
        } finally {
            active = false;
        }
    }

    /**
     * The client left its world, called from {@code RecordingMinecraftMixin}. The last caption span ends here, with
     * the last of the film's content: {@code stopRecording} runs after the disconnect, and a span ended there would
     * end after the picture does. A rule the span broke fails the film at {@link #endFilm}, since a failure thrown from
     * the disconnect would leave the client half torn down. A marked stage is left to its own end marker.
     */
    public static void worldCleared() {
        if (!active || !captionSpanOpen) {
            return;
        }
        try {
            closeCaptionSpan();
        } catch (AssertionError failure) {
            failureAtWorldClear = failure;
        }
    }

    /** The filming player, for a test. Production reads it from the client player at every tick. */
    static void setFilmingPlayer(UUID player) {
        filmingPlayer = player;
    }

    /** Forgets every stage, tick and setting, for a test. */
    static void reset() {
        active = false;
        checks = new StageChecks();
        clientTick = 0;
        serverTick = StageChecks.NO_SERVER_TICK;
        clientSeenServerTick = StageChecks.NO_SERVER_TICK;
        guardTimeoutNanos = GUARD_TIMEOUT_NANOS;
        explicitSeen = false;
        captionSpanOpen = false;
        filmingPlayer = null;
        failureAtWorldClear = null;
        pendingCount = 0;
        attackPacketsThisTick = 0;
        useGroupsThisTick = 0;
        pickPacketsThisTick = 0;
        Arrays.fill(carriedItemSendsThisTick, 0);
        Arrays.fill(nextHotbarConsumeTicks, 0);
        useClickOpen = false;
    }

    static void setGuardTimeoutNanos(long nanos) {
        guardTimeoutNanos = nanos;
    }

    /** The client ticks started since the run began. */
    static int clientTicks() {
        return clientTick;
    }

    /** The server tick the client's latest tick started on, or {@link StageChecks#NO_SERVER_TICK}. */
    static int pairedServerTick() {
        return clientSeenServerTick;
    }

    static boolean isStageOpen() {
        return active && checks.isOpen();
    }

    // The ticks.

    /** The start of every server tick: the tick count the server is now on. */
    static void serverTickStarted(int tick) {
        serverTick = tick;
    }

    static void serverStopped() {
        serverTick = StageChecks.NO_SERVER_TICK;
    }

    /** The start of every client tick, on the client thread. */
    static void startClientTick() {
        int tick = clientTick + 1;
        clientTick = tick;
        attackPacketsThisTick = 0;
        useGroupsThisTick = 0;
        pickPacketsThisTick = 0;
        Arrays.fill(carriedItemSendsThisTick, 0);
        if (!active) {
            pendingCount = 0;
            return;
        }
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client == null ? null : client.player;
        if (player != null) {
            filmingPlayer = player.getUUID();
        }
        if (client != null) {
            FilmProfileOptions.read(client, observedSettings);
            putBack(client, observeSettings(observedSettings));
        }
        StageChecks current = checks;
        if (current.isOpen() && serverTick != StageChecks.NO_SERVER_TICK) {
            long deadline = System.nanoTime() + guardTimeoutNanos;
            while (serverTick == clientSeenServerTick) {
                if (System.nanoTime() > deadline) {
                    throw new IllegalStateException(String.format(Locale.ROOT,
                            "R1 FAIL stage %s: the server did not start tick %d within %d ms of the client tick",
                            current.stage(), clientSeenServerTick + 1,
                            TimeUnit.NANOSECONDS.toMillis(guardTimeoutNanos)));
                }
                Thread.onSpinWait();
            }
        }
        int server = serverTick;
        clientSeenServerTick = server;
        current.pairTick(tick, server);
    }

    // The film profile: the client settings every film holds (R6).

    /**
     * Starts holding the film profile for the take, on the client thread: a setting held from launch keeps the value
     * the game has now, and a setting the profile fixes is written at once, without a violation.
     */
    static void holdProfile(Minecraft client) {
        if (!active) {
            return;
        }
        FilmProfileOptions.read(client, observedSettings);
        putBack(client, holdSettings(observedSettings));
    }

    /** {@link #holdProfile} with the values given: the mask of settings to write back. */
    static long holdSettings(long[] launch) {
        return active ? checks.beginProfile(launch) : 0;
    }

    /** One client tick's comparison: the mask of settings that drifted and must be written back. */
    static long observeSettings(long[] current) {
        return active ? checks.checkProfile(current) : 0;
    }

    /**
     * Writes the settings in {@code mask} back to their held values. The server keeps the render distance and the
     * particle status from the client's last information packet, so a put-back of either is broadcast once.
     */
    private static void putBack(Minecraft client, long mask) {
        for (long rest = mask; rest != 0; rest &= rest - 1) {
            int setting = Long.numberOfTrailingZeros(rest);
            FilmProfileOptions.write(client, FilmProfile.ALL[setting], checks.heldProfileValue(setting));
        }
        if (FilmProfile.sentToServer(mask)) {
            client.options.broadcastOptions();
        }
    }

    /** Lets the film change {@code setting} until the open stage ends, or until the take ends when {@code forTake}. */
    static void allowSetting(FilmProfile setting, String reason, boolean forTake) {
        if (!active) {
            return;
        }
        checks.allowSetting(setting, forTake);
        RecordingEvents.settingOptOut(forTake ? null : checks.stage(), setting.id(), reason);
    }

    // The stages.

    static void open(String id, StageOptions options) {
        if (!active) {
            return;
        }
        explicitSeen = true;
        if (captionSpanOpen) {
            captionSpanOpen = false;
            String span = checks.stage();
            String drift = checks.abandon();
            if (drift != null) {
                RecordingEvents.ruleCheck(span, "R6", drift);
                throw new AssertionError(drift);
            }
        }
        ClientGameTestRecordingHud.takeOverlap();
        clientSeenServerTick = serverTick;
        String failure = checks.open(id, options, clientTick);
        if (failure != null) {
            throw new AssertionError(failure);
        }
    }

    /** Ends the stage and fails the take with every broken rule, after the verdict is in the event log. */
    static void close(String id) {
        if (!active) {
            return;
        }
        StageChecks.Verdict verdict = checks.close(id, clientTick);
        String overlap = ClientGameTestRecordingHud.takeOverlap();
        RecordingEvents.ruleCheck(id, "R1", verdict.r1());
        RecordingEvents.ruleCheck(id, "R2", verdict.r2());
        RecordingEvents.ruleCheck(id, "R4", verdict.r4());
        RecordingEvents.ruleCheck(id, "R6", verdict.r6());
        RecordingEvents.ruleCheck(id, "R7", overlap);
        System.out.println(verdictLine(id, verdict, overlap));
        if (!verdict.ok() || overlap != null) {
            throw new AssertionError(
                    verdict.ok() ? overlap : overlap == null ? verdict.failures() : verdict.failures() + "\n" + overlap);
        }
    }

    /** The stage's verdict as the one line the run's log keeps, so a pass is as visible as a failure. */
    static String verdictLine(String id, StageChecks.Verdict verdict) {
        return verdictLine(id, verdict, null);
    }

    static String verdictLine(String id, StageChecks.Verdict verdict, String overlap) {
        return String.format(Locale.ROOT, "[RUNTIME_CHECKS] stage=%s R1=%s R2=%s R4=%s R6=%s R7=%s presses=%d", id,
                verdict.r1() == null ? "pass" : "FAIL", verdict.r2() == null ? "pass" : "FAIL",
                verdict.r4() == null ? "pass" : "FAIL", verdict.r6() == null ? "pass" : "FAIL",
                overlap == null ? "pass" : "FAIL", verdict.presses());
    }

    /**
     * The caption now on screen, shown by the step {@code id}. A film that marks no stage has its captions as
     * stages: each new caption ends the span of the one before and starts its own, and the end of the recording ends
     * the last ({@link #endFilm}). A film that marks a stage uses its markers instead, from the first
     * {@code markStage} on, and a caption pushed while its stage runs is checked by R4.
     */
    static void caption(String id, String text) {
        if (!active) {
            return;
        }
        if (!explicitSeen && !text.equals(checks.currentCaption())) {
            closeCaptionSpan();
            ClientGameTestRecordingHud.takeOverlap();
            clientSeenServerTick = serverTick;
            checks.open(id, StageOptions.DEFAULT, clientTick);
            captionSpanOpen = true;
            captionSpanStartMillis = (GameCapture.timeUs() / 1000L);
            RecordingEvents.spanStart(captionSpanStartMillis, id);
        }
        String failure = checks.caption(text, clientTick);
        if (failure != null) {
            throw new AssertionError(failure);
        }
    }

    /**
     * The marked stage a caption pushed now opens, for the event log: the stage's id while one is open and the caption
     * comes in its first {@link StageChecks#CAPTION_SETTLE_TICKS} client ticks, else null. A caption span of a film with
     * no markers is not a marked stage.
     */
    static String stageOpenedByCaption() {
        return active && explicitSeen ? checks.stageOpenedByCaption(clientTick) : null;
    }

    private static void closeCaptionSpan() {
        if (captionSpanOpen) {
            captionSpanOpen = false;
            String id = checks.stage();
            RecordingEvents.span(captionSpanStartMillis, id);
            close(id);
        }
    }

    static void cadence(String key, StageChecks.Kind kind, int gapTicks) {
        if (active) {
            checks.cadence(key, kind, gapTicks);
        }
    }

    // The input.

    /** A press that the game sends to the server, made while a stage is open. */
    static void press(StageChecks.Kind kind, String key, int payload) {
        if (active) {
            checks.press(kind, key, true, payload);
        }
    }

    /**
     * A key or button the client received, from {@link InputOverlay#onKey}. Every press of a key the server answers
     * is judged by R1, whoever made it: a film's click helper, its {@code TestInput} or a player.
     */
    static void key(String name, int action) {
        if (!active || action != InputConstants.PRESS || !checks.isOpen()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        if (client == null || client.player == null || client.gui == null) {
            return;
        }
        Options options = client.options;
        KeyMapping mapping = mappingOf(options, name);
        if (mapping == null) {
            return;
        }
        int slot = hotbarSlot(options, name);
        Role role = roleOf(options, name, slot);
        StageChecks.Kind kind = expectedKind(role, client.gui.screen() != null, mapping.isDown(),
                client.player.isUsingItem());
        if (kind == null) {
            return;
        }
        switch (kind) {
            case ATTACK -> attackPressed(name);
            case USE -> usePressed(name);
            case PICK -> pickPressed(name);
            case HOTBAR -> hotbarPressed(name, slot);
            default -> press(kind, name, payloadOf(kind, options, name, slot));
        }
    }

    /**
     * An attack, use or hotbar key was pressed. The press is recorded at once, so one the game sends but the server
     * never receives still fails as missing, and settled by what the client then sends ({@link #endClientTick}):
     * whether the game sends it depends on the item in hand, the target and the selected slot, and the game applies
     * every pending hotbar key (in ascending slot order) before the attack and use clicks of the tick, whatever order
     * the key events arrived in ({@code Minecraft.java:1891-1903}, {@code :1946-1952}).
     */
    static void attackPressed(String name) {
        candidatePressed(StageChecks.Kind.ATTACK, name, StageChecks.NO_PAYLOAD);
    }

    static void usePressed(String name) {
        candidatePressed(StageChecks.Kind.USE, name, StageChecks.NO_PAYLOAD);
    }

    static void pickPressed(String name) {
        candidatePressed(StageChecks.Kind.PICK, name, StageChecks.NO_PAYLOAD);
    }

    static void hotbarPressed(String name, int slot) {
        candidatePressed(StageChecks.Kind.HOTBAR, name, slot);
    }

    /**
     * The client tick whose {@code handleKeybinds} consumes the click. Every click of a key is handled in the next tick,
     * except a hotbar slot's: the game takes one click of a slot per tick ({@code Minecraft.java:1894}, an {@code if}
     * where the other keys loop), so a second click queued before the tick waits for the one after it.
     */
    private static int consumeTick(StageChecks.Kind kind, int slot) {
        int next = clientTick + 1;
        if (kind != StageChecks.Kind.HOTBAR || slot < 0 || slot >= nextHotbarConsumeTicks.length) {
            return next;
        }
        int consume = Math.max(next, nextHotbarConsumeTicks[slot]);
        nextHotbarConsumeTicks[slot] = consume + 1;
        return consume;
    }

    private static void candidatePressed(StageChecks.Kind kind, String name, int payload) {
        if (!active) {
            return;
        }
        StageChecks current = checks;
        int press = current.press(kind, name, true, payload);
        if (press != StageChecks.NO_PRESS && pendingCount < MAX_PENDING_PRESSES) {
            pendingKinds[pendingCount] = kind;
            pendingPresses[pendingCount] = press;
            pendingSerials[pendingCount] = current.stageSerial();
            pendingPayloads[pendingCount] = payload;
            pendingTicks[pendingCount] = consumeTick(kind, payload);
            pendingCount++;
        }
    }

    /**
     * The client sent an attack packet in the current client tick: a punch ({@code Minecraft.startAttack}, and
     * {@code continueAttack} while mining) or a piercing weapon's stab action ({@code MultiPlayerGameMode.piercingAttack}),
     * called by {@code RuntimeChecksPacketSendMixin}.
     */
    public static void attackPacketSent() {
        if (active) {
            attackPacketsThisTick++;
        }
    }

    /**
     * The end of a client tick settles the presses queued for it by what the client sent. The first attack presses
     * up to the attack packets sent, the first use presses up to the use clicks that sent a request, and for each
     * slot the first hotbar presses up to the packets sent for it, are the clicks the game handled; the rest are
     * taken back, because the game dropped them ({@code missTime}, hands busy, an item that is disabled, an empty
     * target, a slot it ended on without a change). Packets beyond the presses, from a held attack, judge nothing.
     * A hotbar click is judged in the tick that consumes it or the next, because a slot that changed is sent by an
     * action of the tick or else at the head of the next one, from {@code MultiPlayerGameMode.tick}
     * ({@code Minecraft.java:1775}, {@code MultiPlayerGameMode.java:296-316}).
     */
    static void endClientTick() {
        Minecraft client = Minecraft.getInstance();
        if (client != null && client.gui != null && client.gui.screen() != null) {
            clicksReleased();
        }
        StageChecks current = checks;
        int attacksLeft = attackPacketsThisTick;
        int usesLeft = useGroupsThisTick;
        int picksLeft = pickPacketsThisTick;
        System.arraycopy(carriedItemSendsThisTick, 0, carriedItemSendsLeft, 0, carriedItemSendsThisTick.length);
        int tick = clientTick;
        int kept = 0;
        for (int pending = 0; pending < pendingCount; pending++) {
            StageChecks.Kind kind = pendingKinds[pending];
            boolean sent;
            if (kind == StageChecks.Kind.ATTACK) {
                sent = attacksLeft-- > 0;
            } else if (kind == StageChecks.Kind.USE) {
                sent = usesLeft-- > 0;
            } else if (kind == StageChecks.Kind.PICK) {
                sent = picksLeft-- > 0;
            } else {
                int slot = pendingPayloads[pending];
                int consume = pendingTicks[pending];
                sent = consume <= tick && slot >= 0 && slot < carriedItemSendsLeft.length && carriedItemSendsLeft[slot]-- > 0;
                if (!sent && tick <= consume) {
                    pendingKinds[kept] = kind;
                    pendingPresses[kept] = pendingPresses[pending];
                    pendingSerials[kept] = pendingSerials[pending];
                    pendingPayloads[kept] = slot;
                    pendingTicks[kept] = consume;
                    kept++;
                    continue;
                }
            }
            if (!sent) {
                current.skipPress(pendingPresses[pending], pendingSerials[pending]);
            }
        }
        pendingCount = kept;
    }

    /**
     * The game cleared the clicks it had queued, which it does when a screen opens ({@code Gui.java:263},
     * {@code KeyMapping.java:57-60} and {@code :122-125}). A click not yet consumed is lost, so its press is taken
     * back and no later packet can be taken for it.
     */
    static void clicksReleased() {
        StageChecks current = checks;
        int kept = 0;
        for (int pending = 0; pending < pendingCount; pending++) {
            if (pendingTicks[pending] > clientTick) {
                current.skipPress(pendingPresses[pending], pendingSerials[pending]);
            } else {
                pendingKinds[kept] = pendingKinds[pending];
                pendingPresses[kept] = pendingPresses[pending];
                pendingSerials[kept] = pendingSerials[pending];
                pendingPayloads[kept] = pendingPayloads[pending];
                pendingTicks[kept] = pendingTicks[pending];
                kept++;
            }
        }
        pendingCount = kept;
        Arrays.fill(nextHotbarConsumeTicks, 0);
    }

    /**
     * The client sent a pick-item packet in the current client tick: from a block or an entity
     * ({@code Minecraft.pickBlockOrEntity}, {@code MultiPlayerGameMode.java:571-577}), called by
     * {@code RuntimeChecksPacketSendMixin}. A pick at air sends nothing.
     */
    public static void pickPacketSent() {
        if (active) {
            pickPacketsThisTick++;
        }
    }

    /** The client sent a set-carried-item packet for {@code slot}, called by {@code RuntimeChecksPacketSendMixin}. */
    public static void carriedItemSent(int slot) {
        if (active) {
            if (slot >= 0 && slot < carriedItemSendsThisTick.length) {
                carriedItemSendsThisTick[slot]++;
            }
            checks.carriedItemSent(slot);
        }
    }

    /** A {@code Minecraft.startUseItem} call begins, called by {@code RuntimeChecksMinecraftMixin}. */
    public static void useClickStarted() {
        useClickOpen = true;
        useClickRequests = 0;
    }

    /** The client sent a use request ({@code ServerboundUseItemPacket}, {@code ServerboundUseItemOnPacket} or {@code ServerboundInteractPacket}). */
    public static void useRequestSent() {
        if (useClickOpen) {
            useClickRequests++;
        }
    }

    /** The {@code startUseItem} call ends: the requests it sent are one scripted click's. */
    public static void useClickEnded() {
        if (useClickOpen) {
            useClickOpen = false;
            if (active) {
                if (useClickRequests > 0) {
                    useGroupsThisTick++;
                }
                checks.useRequests(useClickRequests);
            }
        }
    }

    private static int payloadOf(StageChecks.Kind kind, Options options, String name, int hotbarSlot) {
        return switch (kind) {
            case HOTBAR -> hotbarSlot;
            case MOVE -> inputBitOf(options, name);
            default -> StageChecks.NO_PAYLOAD;
        };
    }

    private static int inputBitOf(Options options, String name) {
        if (name.equals(options.keyUp.saveString())) {
            return StageChecks.INPUT_FORWARD;
        }
        if (name.equals(options.keyDown.saveString())) {
            return StageChecks.INPUT_BACKWARD;
        }
        if (name.equals(options.keyLeft.saveString())) {
            return StageChecks.INPUT_LEFT;
        }
        if (name.equals(options.keyRight.saveString())) {
            return StageChecks.INPUT_RIGHT;
        }
        if (name.equals(options.keyJump.saveString())) {
            return StageChecks.INPUT_JUMP;
        }
        if (name.equals(options.keyShift.saveString())) {
            return StageChecks.INPUT_SHIFT;
        }
        return name.equals(options.keySprint.saveString()) ? StageChecks.INPUT_SPRINT : StageChecks.NO_PAYLOAD;
    }

    /**
     * What the server may receive for a press, or null when it receives nothing, from state that pending input cannot
     * change. With a screen open the press goes to the screen ({@code KeyboardHandler.java:568-570} in 26.3). While
     * an item is in use the attack and use clicks are swallowed ({@code Minecraft.java:1932-1948}); no hotbar key ends
     * the use, which the entity tick does after the clicks. A key already down changes no input, and the game sends
     * the player's input only when it changes ({@code LocalPlayer.java:265-267}). A drop and a swap of the offhand
     * send their action packets whatever the hands hold ({@code Minecraft.java:1913-1923},
     * {@code MultiPlayerGameMode.java:583-587}). Whether an attack, use or hotbar press sends anything is settled by
     * {@link #endClientTick}.
     */
    static StageChecks.Kind expectedKind(Role role, boolean screenOpen, boolean keyAlreadyDown, boolean usingItem) {
        if (screenOpen) {
            return null;
        }
        return switch (role) {
            case ATTACK -> usingItem ? null : StageChecks.Kind.ATTACK;
            case USE -> usingItem ? null : StageChecks.Kind.USE;
            case PICK -> usingItem ? null : StageChecks.Kind.PICK;
            case MOVE -> keyAlreadyDown ? null : StageChecks.Kind.MOVE;
            case HOTBAR -> StageChecks.Kind.HOTBAR;
            case DROP -> StageChecks.Kind.DROP;
            case SWAP -> StageChecks.Kind.SWAP;
            case OTHER -> null;
        };
    }

    private static Role roleOf(Options options, String name, int hotbarSlot) {
        if (hotbarSlot >= 0) {
            return Role.HOTBAR;
        }
        if (name.equals(options.keyAttack.saveString())) {
            return Role.ATTACK;
        }
        if (name.equals(options.keyUse.saveString())) {
            return Role.USE;
        }
        if (name.equals(options.keyDrop.saveString())) {
            return Role.DROP;
        }
        if (name.equals(options.keyPickItem.saveString())) {
            return Role.PICK;
        }
        return name.equals(options.keySwapOffhand.saveString()) ? Role.SWAP : Role.MOVE;
    }

    /** The mapping of a key the server may answer (attack, use, pick, movement, jump, sneak, sprint, hotbar, drop, swap), or null. */
    private static KeyMapping mappingOf(Options options, String name) {
        if (name.equals(options.keyAttack.saveString())) {
            return options.keyAttack;
        }
        if (name.equals(options.keyUse.saveString())) {
            return options.keyUse;
        }
        if (name.equals(options.keyPickItem.saveString())) {
            return options.keyPickItem;
        }
        if (name.equals(options.keyUp.saveString())) {
            return options.keyUp;
        }
        if (name.equals(options.keyDown.saveString())) {
            return options.keyDown;
        }
        if (name.equals(options.keyLeft.saveString())) {
            return options.keyLeft;
        }
        if (name.equals(options.keyRight.saveString())) {
            return options.keyRight;
        }
        if (name.equals(options.keyJump.saveString())) {
            return options.keyJump;
        }
        if (name.equals(options.keyShift.saveString())) {
            return options.keyShift;
        }
        if (name.equals(options.keySprint.saveString())) {
            return options.keySprint;
        }
        if (name.equals(options.keyDrop.saveString())) {
            return options.keyDrop;
        }
        if (name.equals(options.keySwapOffhand.saveString())) {
            return options.keySwapOffhand;
        }
        int slot = hotbarSlot(options, name);
        return slot < 0 ? null : options.keyHotbarSlots[slot];
    }

    private static int hotbarSlot(Options options, String name) {
        for (int slot = 0; slot < options.keyHotbarSlots.length; slot++) {
            if (name.equals(options.keyHotbarSlots[slot].saveString())) {
                return slot;
            }
        }
        return -1;
    }

    /**
     * The server handled a player-input packet on its main thread, called by
     * {@code ServerGamePacketListenerImplMixin}. Like every arrival it is counted on the tick the server is on while
     * it handles packets: they are handled before {@code START_SERVER_TICK} fires ({@code MinecraftServer.java:985-993}).
     * Only the filming player's packets count.
     */
    public static void inputPacketArrived(UUID player, int inputBits) {
        arrival(player, StageChecks.Kind.MOVE, inputBits);
    }

    /** The server handled a set-carried-item packet for {@code slot}; see {@link #inputPacketArrived}. */
    public static void carriedItemPacketArrived(UUID player, int slot) {
        arrival(player, StageChecks.Kind.HOTBAR, slot);
    }

    /** The server handled an attack's punch packet, or a spear's stab action; see {@link #inputPacketArrived}. */
    public static void punchPacketArrived(UUID player) {
        arrival(player, StageChecks.Kind.ATTACK, StageChecks.NO_PAYLOAD);
    }

    /** The server handled a drop action; see {@link #inputPacketArrived}. */
    public static void dropPacketArrived(UUID player) {
        arrival(player, StageChecks.Kind.DROP, StageChecks.NO_PAYLOAD);
    }

    /** The server handled a swap-with-offhand action; see {@link #inputPacketArrived}. */
    public static void swapPacketArrived(UUID player) {
        arrival(player, StageChecks.Kind.SWAP, StageChecks.NO_PAYLOAD);
    }

    /** The input state of a movement packet as the {@code StageChecks.INPUT_} bits. */
    public static int inputBitsOf(Input input) {
        return (input.forward() ? StageChecks.INPUT_FORWARD : 0) | (input.backward() ? StageChecks.INPUT_BACKWARD : 0)
                | (input.left() ? StageChecks.INPUT_LEFT : 0) | (input.right() ? StageChecks.INPUT_RIGHT : 0)
                | (input.jump() ? StageChecks.INPUT_JUMP : 0) | (input.shift() ? StageChecks.INPUT_SHIFT : 0)
                | (input.sprint() ? StageChecks.INPUT_SPRINT : 0);
    }

    /** What the server receives for a press of {@code name}, or null for a key that is neither attack nor use. */
    static StageChecks.Kind kindOf(Options options, String name) {
        if (name.equals(options.keyAttack.saveString())) {
            return StageChecks.Kind.ATTACK;
        }
        return name.equals(options.keyUse.saveString()) ? StageChecks.Kind.USE : null;
    }

    static StageChecks.Kind kindOf(Options options, KeyMapping key) {
        StageChecks.Kind kind = kindOf(options, key.saveString());
        if (kind == null) {
            throw new IllegalArgumentException("A press cadence is for the attack or use key, not " + key.saveString());
        }
        return kind;
    }

    /** The server received a pick-item request, from a block or an entity; see {@link #inputPacketArrived}. */
    public static void pickPacketArrived(UUID player) {
        arrival(player, StageChecks.Kind.PICK, StageChecks.NO_PAYLOAD);
    }

    /** The server received a use request (item, block or entity); see {@link #inputPacketArrived}. */
    public static void usePacketArrived(UUID player) {
        arrival(player, StageChecks.Kind.USE, StageChecks.NO_PAYLOAD);
    }

    private static void arrival(UUID player, StageChecks.Kind kind, int payload) {
        if (active && player.equals(filmingPlayer)) {
            checks.arrival(kind, serverTick, payload);
        }
    }
}
