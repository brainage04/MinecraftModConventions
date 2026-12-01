package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.brainage04.minecraftmodconventions.mixin.MinecraftAccessor;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.core.component.DataComponents;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Input;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;

import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.TimeUnit;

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
    private static volatile boolean airAttackQueuedThisTick;
    private static boolean useClickOpen;
    private static int useClickRequests;
    private static boolean registered;

    /** The keys a press of which the server may answer, by what each key does. */
    enum Role {
        ATTACK, USE, MOVE, HOTBAR, DROP, SWAP, OTHER
    }

    /** What the crosshair is on when a key is pressed. */
    enum Target {
        AIR, BLOCK, ENTITY
    }

    private RuntimeChecks() {
    }

    /** Registers the hooks once. The rules stay off until a film begins. */
    static synchronized void initialize() {
        if (!registered) {
            ClientTickEvents.START_CLIENT_TICK.register(_ -> startClientTick());
            ServerTickEvents.START_SERVER_TICK.register(server -> serverTickStarted(server.getTickCount()));
            ServerLifecycleEvents.SERVER_STOPPED.register(_ -> serverStopped());
            UseItemCallback.EVENT.register((player, level, _) -> used(player.getUUID(), level));
            UseBlockCallback.EVENT.register((player, level, _, _) -> used(player.getUUID(), level));
            UseEntityCallback.EVENT.register((player, level, _, _, _) -> used(player.getUUID(), level));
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
        airAttackQueuedThisTick = false;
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
        try {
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
                checks.abandon();
                throw new AssertionError(failure);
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
        airAttackQueuedThisTick = false;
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
        airAttackQueuedThisTick = false;
        if (!active) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        LocalPlayer player = client == null ? null : client.player;
        if (player != null) {
            filmingPlayer = player.getUUID();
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

    // The stages.

    static void open(String id, StageOptions options) {
        if (!active) {
            return;
        }
        explicitSeen = true;
        if (captionSpanOpen) {
            captionSpanOpen = false;
            checks.abandon();
        }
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
        RecordingEvents.ruleCheck(id, "R1", verdict.r1());
        RecordingEvents.ruleCheck(id, "R2", verdict.r2());
        RecordingEvents.ruleCheck(id, "R4", verdict.r4());
        System.out.println(verdictLine(id, verdict));
        if (!verdict.ok()) {
            throw new AssertionError(verdict.failures());
        }
    }

    /** The stage's verdict as the one line the run's log keeps, so a pass is as visible as a failure. */
    static String verdictLine(String id, StageChecks.Verdict verdict) {
        return String.format(Locale.ROOT, "[RUNTIME_CHECKS] stage=%s R1=%s R2=%s R4=%s presses=%d", id,
                verdict.r1() == null ? "pass" : "FAIL", verdict.r2() == null ? "pass" : "FAIL",
                verdict.r4() == null ? "pass" : "FAIL", verdict.presses());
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
            clientSeenServerTick = serverTick;
            checks.open(id, StageOptions.DEFAULT, clientTick);
            captionSpanOpen = true;
            captionSpanStartMillis = System.currentTimeMillis();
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
        press(kind, key, payload, false);
    }

    private static void press(StageChecks.Kind kind, String key, int payload, boolean syncsSlot) {
        if (active) {
            checks.press(kind, key, true, payload, syncsSlot);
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
        Target target = targetOf(client.hitResult);
        Role role = roleOf(options, name, slot);
        StageChecks.Kind kind = expectedKind(role, client.gui.screen() != null, target != Target.AIR,
                !client.player.getMainHandItem().isEmpty() || !client.player.getOffhandItem().isEmpty(),
                mapping.isDown(), slot == client.player.getInventory().getSelectedSlot(),
                client.player.isUsingItem());
        if (kind != null) {
            judgePress(name, kind, target, client.player.getMainHandItem().has(DataComponents.PIERCING_WEAPON),
                    client.gameMode != null && client.gameMode.hasMissTime(),
                    ((MinecraftAccessor) client).minecraftModConventions$missTime(),
                    payloadOf(kind, options, name, slot));
        }
    }

    private static Target targetOf(HitResult hit) {
        if (hit == null) {
            return Target.AIR;
        }
        return switch (hit.getType()) {
            case MISS -> Target.AIR;
            case BLOCK -> Target.BLOCK;
            case ENTITY -> Target.ENTITY;
        };
    }

    /**
     * Judges a press the game sends something for ({@link #expectedKind}), given the client state at the key event.
     * Key events arrive between client ticks and the click is handled in the next one, with {@code missTime} as it
     * stands then: the end of a tick resets it to 0 when the attack key is up ({@code Minecraft.java:1590-1593},
     * called from {@code :1969}), so two released clicks 5 ticks apart both find 0.
     *
     * @param missTime    {@code Minecraft.missTime} at the key event
     * @param hasMissTime whether an attack at air sets {@code missTime} ({@code MultiPlayerGameMode.java:543-545})
     * @param piercing    whether the main hand holds a piercing weapon, which stabs before it looks at the target
     *                    ({@code Minecraft.java:1653-1656})
     */
    static void judgePress(String name, StageChecks.Kind kind, Target target, boolean piercing, boolean hasMissTime,
            int missTime, int payload) {
        if (kind == StageChecks.Kind.ATTACK) {
            if (!attackSends(missTime, airAttackQueuedThisTick)) {
                return;
            }
            if (hasMissTime && target == Target.AIR && !piercing) {
                airAttackQueuedThisTick = true;
            }
        }
        press(kind, name, payload, syncsCarriedItem(kind, target, piercing));
    }

    /**
     * Whether {@code startAttack} sends an attack: it returns while {@code missTime} is above 0
     * ({@code Minecraft.java:1617}), and an attack at air handled earlier in the same client tick has set it to 10
     * ({@code Minecraft.java:1677-1679}), though the key event that will make it has not run yet.
     */
    static boolean attackSends(int missTime, boolean airAttackQueuedThisTick) {
        return missTime <= 0 && !airAttackQueuedThisTick;
    }

    /**
     * Whether the game sends the selected slot before this press's own packet, so that a hotbar press in the same
     * client tick has its packet in that tick: an attack on an entity ({@code MultiPlayerGameMode.java:433-434}), a
     * piercing attack at any target ({@code :530-531}) and a drop ({@code :583-586}). A use is decided by the
     * requests its click sent ({@link StageChecks#useRequests}), and an attack at air only swings and punches. An
     * attack at a block is left out on purpose: {@code startDestroyBlock} sends no slot
     * ({@code MultiPlayerGameMode.java:153-213}), only {@code continueDestroyBlock} does ({@code :232-233}), which
     * {@code continueAttack} reaches when the key is still down at the end of the tick ({@code Minecraft.java:1969}).
     */
    static boolean syncsCarriedItem(StageChecks.Kind kind, Target target, boolean piercing) {
        return switch (kind) {
            case ATTACK -> piercing || target == Target.ENTITY;
            case DROP -> true;
            default -> false;
        };
    }

    // The use requests of one click.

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
     * What the server receives for a press, or null when it receives nothing. With a screen open the press goes to the
     * screen ({@code KeyboardHandler.java:568-570} in 26.3). While an item is in use the attack and use clicks are
     * swallowed ({@code Minecraft.java:1932-1948}). Every other attack sends a punch packet, at air too
     * ({@code Minecraft.java:1672-1685}), unless {@code missTime} stops it ({@link #judgePress}), a use with no target and empty hands sends nothing
     * ({@code Minecraft.java:1745} uses an item only when the stack is not empty), and a drop and a swap of the
     * offhand send their action packets whatever the hands hold ({@code Minecraft.java:1913-1923},
     * {@code MultiPlayerGameMode.java:583-587}). A key already down changes no input, and the game sends the
     * player's input only when it changes ({@code LocalPlayer.java:265-267}); the selected slot is sent only when it
     * changes ({@code MultiPlayerGameMode.java:310-316}).
     */
    static StageChecks.Kind expectedKind(Role role, boolean screenOpen, boolean targetsSomething,
            boolean holdsAnItem, boolean keyAlreadyDown, boolean slotAlreadySelected, boolean usingItem) {
        if (screenOpen) {
            return null;
        }
        return switch (role) {
            case ATTACK -> usingItem ? null : StageChecks.Kind.ATTACK;
            case USE -> !usingItem && (targetsSomething || holdsAnItem) ? StageChecks.Kind.USE : null;
            case MOVE -> keyAlreadyDown ? null : StageChecks.Kind.MOVE;
            case HOTBAR -> slotAlreadySelected ? null : StageChecks.Kind.HOTBAR;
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
        return name.equals(options.keySwapOffhand.saveString()) ? Role.SWAP : Role.MOVE;
    }

    /** The mapping of a key the server may answer (attack, use, movement, jump, sneak, sprint, hotbar, drop, swap), or null. */
    private static KeyMapping mappingOf(Options options, String name) {
        if (name.equals(options.keyAttack.saveString())) {
            return options.keyAttack;
        }
        if (name.equals(options.keyUse.saveString())) {
            return options.keyUse;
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

    /** The server handled an item, block or entity use, called by Fabric API's use callbacks. */
    static void useArrived(UUID player) {
        arrival(player, StageChecks.Kind.USE, StageChecks.NO_PAYLOAD);
    }

    private static InteractionResult used(UUID player, Level level) {
        if (!level.isClientSide()) {
            useArrived(player);
        }
        return InteractionResult.PASS;
    }

    private static void arrival(UUID player, StageChecks.Kind kind, int payload) {
        if (active && player.equals(filmingPlayer)) {
            checks.arrival(kind, serverTick, payload);
        }
    }
}
