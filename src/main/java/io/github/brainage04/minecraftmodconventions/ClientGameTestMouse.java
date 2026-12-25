package io.github.brainage04.minecraftmodconventions;

import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.world.phys.Vec2;

import java.util.List;
import java.util.Objects;

/** Moves and clicks the mouse on an open screen the way a person does. Every point is in GUI pixels. */
public final class ClientGameTestMouse {
    private ClientGameTestMouse() {
    }

    /** Glides the cursor from where it is to {@code to}, at rest at both ends. */
    public static void glideTo(ClientGameTestContext context, Vec2 to) {
        Objects.requireNonNull(to, "to");
        Vec2 from = context.computeOnClient(client -> new Vec2(
                (float) client.mouseHandler.getScaledXPos(client.getWindow()),
                (float) client.mouseHandler.getScaledYPos(client.getWindow())));
        follow(context, List.of(from, to));
    }

    /** Glides to {@code at} and clicks there. */
    public static void click(ClientGameTestContext context, Vec2 at, int button) {
        glideTo(context, at);
        press(context, button);
    }

    /** Holds the button down and moves through {@code points}, the first of which is where the cursor already is. */
    public static void drag(ClientGameTestContext context, List<Vec2> points, int button) {
        context.getInput().holdMouse(button);
        try {
            context.waitTick();
            follow(context, points);
            // The game tells the screen of a drag on the next frame, and the button must not be up by then.
            context.waitTick();
        } finally {
            context.getInput().releaseMouse(button);
        }
    }

    /** A click that leaves the hand free to move on: the next glide is the pause before the next press. */
    static void press(ClientGameTestContext context, int button) {
        context.getInput().holdMouse(button);
        try {
            context.waitTicks(ClientGameTestPlayerActions.VISIBLE_PRESS_TICKS);
        } finally {
            context.getInput().releaseMouse(button);
        }
    }

    private static void follow(ClientGameTestContext context, List<Vec2> stops) {
        CursorPath path = CursorPath.through(stops);
        // A glide moves from its first frame, so a cursor that it brings up rests for a tick before.
        if (context.computeOnClient(_ -> InputOverlay.showCursor())) {
            context.waitTick();
        }
        context.runOnClient(_ -> CursorGlide.start(path));
        context.waitTicks(path.ticks());
        context.runOnClient(CursorGlide::finish);
    }
}
