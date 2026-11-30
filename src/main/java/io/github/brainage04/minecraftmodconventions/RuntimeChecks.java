package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackBlockCallback;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.Options;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;

import java.util.Locale;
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
 * <p>Everything here does nothing until {@link #initialize} runs, so a unit test and a client with no film see no
 * rule.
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
    private static boolean registered;

    /** The keys a press of which the server may answer, by what each key does. */
    enum Role {
        ATTACK, USE, MOVE, HOTBAR, OTHER
    }

    private RuntimeChecks() {
    }

    /** Registers the hooks once and turns the rules on. */
    static synchronized void initialize() {
        if (!registered) {
            ClientTickEvents.START_CLIENT_TICK.register(_ -> startClientTick());
            ServerTickEvents.START_SERVER_TICK.register(server -> serverTickStarted(server.getTickCount()));
            ServerLifecycleEvents.SERVER_STOPPED.register(_ -> serverStopped());
            AttackEntityCallback.EVENT.register((_, level, _, _, _) -> arrived(StageChecks.Kind.ATTACK, level));
            AttackBlockCallback.EVENT.register((_, level, _, _, _) -> arrived(StageChecks.Kind.ATTACK, level));
            UseItemCallback.EVENT.register((_, level, _) -> arrived(StageChecks.Kind.USE, level));
            UseBlockCallback.EVENT.register((_, level, _, _) -> arrived(StageChecks.Kind.USE, level));
            UseEntityCallback.EVENT.register((_, level, _, _, _) -> arrived(StageChecks.Kind.USE, level));
            registered = true;
        }
        active = true;
    }

    static void setActive(boolean value) {
        active = value;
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
        if (!active) {
            return;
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
     * the last ({@link #finishCaptionSpans}). A film that marks a stage uses its markers instead, from the first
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
        }
        String failure = checks.caption(text, clientTick);
        if (failure != null) {
            throw new AssertionError(failure);
        }
    }

    /** Ends the last caption span at the end of the recording, and fails the take when it broke a rule. */
    static void finishCaptionSpans() {
        if (active) {
            closeCaptionSpan();
        }
    }

    private static void closeCaptionSpan() {
        if (captionSpanOpen) {
            captionSpanOpen = false;
            close(checks.stage());
        }
    }

    static void cadence(String key, StageChecks.Kind kind, int gapTicks) {
        if (active) {
            checks.cadence(key, kind, gapTicks);
        }
    }

    // The input.

    /** A press that the game sends to the server, made while a stage is open. */
    static void press(StageChecks.Kind kind, String key) {
        if (active) {
            checks.press(kind, key, true);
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
        HitResult target = client.hitResult;
        StageChecks.Kind kind = expectedKind(roleOf(options, name, slot), client.gui.screen() != null,
                target != null && target.getType() != HitResult.Type.MISS,
                !client.player.getMainHandItem().isEmpty() || !client.player.getOffhandItem().isEmpty(),
                mapping.isDown(), slot == client.player.getInventory().getSelectedSlot());
        if (kind != null) {
            press(kind, name);
        }
    }

    /**
     * What the server receives for a press, or null when it receives nothing. With a screen open the press goes to the
     * screen ({@code KeyboardHandler.java:568-570} in 26.3). An attack that targets nothing sends only a punch packet
     * ({@code Minecraft.java:1672-1685}), and a use with no target and empty hands sends nothing
     * ({@code Minecraft.java:1745} uses an item only when the stack is not empty). A key already down changes no
     * input, and the game sends the player's input only when it changes ({@code LocalPlayer.java:265-267}); the
     * selected slot is sent only when it changes ({@code MultiPlayerGameMode.java:310-316}).
     */
    static StageChecks.Kind expectedKind(Role role, boolean screenOpen, boolean targetsSomething,
            boolean holdsAnItem, boolean keyAlreadyDown, boolean slotAlreadySelected) {
        if (screenOpen) {
            return null;
        }
        return switch (role) {
            case ATTACK -> targetsSomething ? StageChecks.Kind.ATTACK : null;
            case USE -> targetsSomething || holdsAnItem ? StageChecks.Kind.USE : null;
            case MOVE -> keyAlreadyDown ? null : StageChecks.Kind.MOVE;
            case HOTBAR -> slotAlreadySelected ? null : StageChecks.Kind.HOTBAR;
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
        return name.equals(options.keyUse.saveString()) ? Role.USE : Role.MOVE;
    }

    /** The mapping of a key the server may answer (attack, use, movement, jump, sneak, sprint, hotbar), or null. */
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
     * {@code ServerGamePacketListenerImplMixin}. Like an attack or use, it is counted on the tick the server is
     * on while it handles packets: they are handled before {@code START_SERVER_TICK} fires
     * ({@code MinecraftServer.java:985-993}).
     */
    public static void inputPacketArrived() {
        if (active) {
            checks.arrival(StageChecks.Kind.MOVE, serverTick);
        }
    }

    /** The server handled a set-carried-item packet on its main thread; see {@link #inputPacketArrived}. */
    public static void carriedItemPacketArrived() {
        if (active) {
            checks.arrival(StageChecks.Kind.HOTBAR, serverTick);
        }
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

    private static InteractionResult arrived(StageChecks.Kind kind, Level level) {
        if (active && !level.isClientSide()) {
            checks.arrival(kind, serverTick);
        }
        return InteractionResult.PASS;
    }
}
