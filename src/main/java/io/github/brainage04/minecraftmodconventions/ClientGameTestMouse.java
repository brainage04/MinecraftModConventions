package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.Window;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.world.phys.Vec2;

import java.util.List;
import java.util.Objects;

/** Moves and clicks the mouse on an open screen the way a person does. Every point is in GUI pixels. */
public final class ClientGameTestMouse {
    private static final int TICKS_PER_POINT = 2;
    /** The shortest glide also keeps two clicks apart by {@link ClientGameTestPlayerActions#RELEASED_GAP_TICKS}. */
    private static final int FEWEST_GLIDE_TICKS = 3;
    private static final int MOST_GLIDE_TICKS = 6;
    private static final float GLIDE_PER_TICK = 20.0F;

    private ClientGameTestMouse() {
    }

    /** Glides the cursor from where it is to {@code to}, at rest at both ends. */
    public static void glideTo(ClientGameTestContext context, Vec2 to) {
        Objects.requireNonNull(to, "to");
        Vec2 from = context.computeOnClient(client -> new Vec2(
                (float) client.mouseHandler.getScaledXPos(client.getWindow()),
                (float) client.mouseHandler.getScaledYPos(client.getWindow())));
        float distance = (float) Math.sqrt(from.distanceToSqr(to));
        int ticks = Math.clamp((int) Math.ceil(distance / GLIDE_PER_TICK), FEWEST_GLIDE_TICKS, MOST_GLIDE_TICKS);
        follow(context, new CursorPath(List.of(from, to), ticks));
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
            follow(context, CursorPath.smooth(points, TICKS_PER_POINT * points.size()));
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

    private static void follow(ClientGameTestContext context, CursorPath path) {
        double pixelsPerGui = context.computeOnClient(client -> {
            Window window = client.getWindow();
            return (double) window.getScreenWidth() / window.getGuiScaledWidth();
        });
        for (int tick = 1; tick <= path.ticks(); tick++) {
            float share = (float) tick / path.ticks();
            Vec2 gui = path.at(share);
            context.runOnClient(_ -> RecordingCursor.follow(path, share));
            context.getInput().setCursorPos(gui.x * pixelsPerGui, gui.y * pixelsPerGui);
            context.waitTick();
        }
    }
}
