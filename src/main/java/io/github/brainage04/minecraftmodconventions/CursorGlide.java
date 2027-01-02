package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.Window;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.world.phys.Vec2;

/**
 * Moves the mouse along a {@link CursorPath} on every frame, as a hand does. Test input moves it once a tick, and the
 * carried item, the lit slot and the tooltip are drawn at the mouse, so they would step 20 times a second.
 */
public final class CursorGlide {
    private static boolean registered;
    private static CursorPath path;
    private static int tick;

    private CursorGlide() {
    }

    static void start(CursorPath next) {
        if (!registered) {
            ClientTickEvents.END_CLIENT_TICK.register(_ -> tick++);
            registered = true;
        }
        path = next;
        tick = 0;
        KeyboardPlace.makeRoom(Minecraft.getInstance(), next.at(1.0F));
    }

    static boolean isMoving() {
        return path != null;
    }

    /** Puts the mouse on the path's end. A test step runs before its tick, after the frames of the tick before. */
    static void finish(Minecraft client) {
        move(client, 1.0F);
        Vec2 stop = path.at(1.0F);
        KeyboardPlace.checkSeen(client, stop.x, stop.y);
        path = null;
    }

    /** Runs before the game handles the frame's mouse movement and draws the screen. */
    public static void onFrame(Minecraft client) {
        if (path != null && tick > 0) {
            float partialTick = client.getDeltaTracker().getGameTimeDeltaPartialTick(false);
            move(client, Math.min(1.0F, (tick - 1 + partialTick) / path.ticks()));
        }
    }

    private static void move(Minecraft client, float share) {
        Vec2 to = path.at(share);
        Window window = client.getWindow();
        double x = (double) to.x * window.getScreenWidth() / window.getGuiScaledWidth();
        double y = (double) to.y * window.getScreenHeight() / window.getGuiScaledHeight();
        client.mouseHandler.onMove(
                window.handle(), x, y, x - MouseCursor.rawX(client, window), y - MouseCursor.rawY(client, window));
    }
}
