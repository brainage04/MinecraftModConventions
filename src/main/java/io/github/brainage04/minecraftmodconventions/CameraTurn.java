package io.github.brainage04.minecraftmodconventions;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.util.Mth;

/**
 * Turns the player's view with an ease in and out. A test thread sets a rotation before the tick, and the tick then
 * copies it into the previous rotation (Entity.setOldPosAndRot), so nothing is left to blend and the view steps 20
 * times a second. This sets it after the entities tick, so every frame blends from the last tick's rotation.
 */
final class CameraTurn {
    // The second derivative of ease() at its start, where a turn gains speed fastest.
    private static final double EASE_START = 6.0D;
    static final double GAINED_DEGREES_PER_TICK = 2.5D;

    private static boolean registered;
    private static float fromYaw;
    private static float fromPitch;
    private static float toYaw;
    private static float toPitch;
    private static int tick;
    private static int ticks;

    private CameraTurn() {
    }

    /** The ticks a turn to this view takes, so that a wide turn is no more abrupt than a small one. */
    static int length(LocalPlayer player, float yaw, float pitch) {
        return length(Math.hypot(Mth.wrapDegrees(yaw - player.getYRot()), pitch - player.getXRot()));
    }

    static int length(double degrees) {
        return Math.max(1, Mth.ceil(Math.sqrt(EASE_START * degrees / GAINED_DEGREES_PER_TICK)));
    }

    static void start(Minecraft client, float yaw, float pitch, int length) {
        if (length < 1) {
            throw new IllegalArgumentException("A turn needs at least one tick: " + length);
        }
        if (!registered) {
            ClientTickEvents.END_CLIENT_TICK.register(CameraTurn::advance);
            registered = true;
        }
        fromYaw = client.player.getYRot();
        fromPitch = client.player.getXRot();
        toYaw = yaw;
        toPitch = pitch;
        tick = 0;
        ticks = length;
        ClosingTurn.turned(Math.hypot(Mth.wrapDegrees(yaw - fromYaw), pitch - fromPitch));
    }

    private static void advance(Minecraft client) {
        if (tick >= ticks || client.player == null) {
            return;
        }
        tick++;
        float share = ease((float) tick / ticks);
        client.player.setYRot(fromYaw + Mth.wrapDegrees(toYaw - fromYaw) * share);
        client.player.setXRot(Mth.lerp(share, fromPitch, toPitch));
    }

    static float ease(float share) {
        return share * share * (3.0F - 2.0F * share);
    }
}
