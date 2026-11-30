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
final class RuntimeChecks {
    /** How long a client tick waits for the server to start its tick before the take fails. */
    static final long GUARD_TIMEOUT_NANOS = TimeUnit.SECONDS.toNanos(5);

    private static volatile StageChecks checks = new StageChecks();
    private static volatile boolean active;
    private static volatile int clientTick;
    private static volatile int serverTick = StageChecks.NO_SERVER_TICK;
    private static volatile int clientSeenServerTick = StageChecks.NO_SERVER_TICK;
    private static volatile long guardTimeoutNanos = GUARD_TIMEOUT_NANOS;
    private static volatile boolean checkNextPress;
    private static boolean registered;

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
        checkNextPress = false;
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
        return String.format(Locale.ROOT, "[RUNTIME_CHECKS] stage=%s R1=%s R2=%s R4=%s", id,
                verdict.r1() == null ? "pass" : "FAIL", verdict.r2() == null ? "pass" : "FAIL",
                verdict.r4() == null ? "pass" : "FAIL");
    }

    static void caption(String text) {
        if (!active) {
            return;
        }
        String failure = checks.caption(text, clientTick);
        if (failure != null) {
            throw new AssertionError(failure);
        }
    }

    static void cadence(String key, StageChecks.Kind kind, int gapTicks) {
        if (active) {
            checks.cadence(key, kind, gapTicks);
        }
    }

    // The input.

    /** Runs {@code press}, a click helper's press of an attack or use key, and checks that the server gets it. */
    static void checked(Runnable press) {
        checkNextPress = true;
        try {
            press.run();
        } finally {
            checkNextPress = false;
        }
    }

    /** A key or button the client received, from {@link InputOverlay#onKey}. */
    static void key(String name, int action) {
        if (!active || action != InputConstants.PRESS || !checks.isOpen()) {
            return;
        }
        Minecraft client = Minecraft.getInstance();
        StageChecks.Kind kind = client == null ? null : kindOf(client.options, name);
        if (kind != null) {
            checks.press(kind, name, checkNextPress);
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
