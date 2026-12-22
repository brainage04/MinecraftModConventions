package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import com.mojang.blaze3d.platform.Window;
import io.github.brainage04.minecraftmodconventions.mixin.ContainerScreenAccessor;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.phys.Vec2;

import java.util.List;
import java.util.Objects;

/** Fills an open crafting table with the mouse, the way a person does. */
public final class ClientGameTestCrafting {
    private static final int RESULT_SLOT = 0;
    private static final int SLOT_CENTRE = 8;
    private static final int TICKS_PER_CELL = 2;
    /** The shortest glide also keeps two clicks apart by {@link ClientGameTestPlayerActions#RELEASED_GAP_TICKS}. */
    private static final int FEWEST_GLIDE_TICKS = 3;
    private static final int MOST_GLIDE_TICKS = 6;
    private static final float GLIDE_PER_TICK = 20.0F;

    private ClientGameTestCrafting() {
    }

    /**
     * Places one item of each stack in each of its grid slots, with a right-click drag wherever the recipe allows one.
     *
     * @param cells for each stack, the crafting menu's grid slots it fills, 1 to 9
     * @param firstStackSlot the menu slot of the first stack; the others follow it in order
     */
    public static void fillGrid(ClientGameTestContext context, List<List<Integer>> cells, int firstStackSlot) {
        Objects.requireNonNull(context, "context");
        int carried = -1;
        for (CraftingPlan.Move move : CraftingPlan.of(cells)) {
            if (move.stack() != carried) {
                carried = move.stack();
                clickSlot(context, firstStackSlot + carried, InputConstants.MOUSE_BUTTON_LEFT);
            }
            if (move.drag()) {
                drag(context, move);
            } else {
                glideTo(context, slotCentre(context, move.targets().getFirst()));
                RecordingEvents.craft(move.targets(), false);
                press(context, InputConstants.MOUSE_BUTTON_RIGHT);
            }
        }
    }

    /** Takes the crafted item onto the cursor. */
    public static void takeResult(ClientGameTestContext context) {
        clickSlot(context, RESULT_SLOT, InputConstants.MOUSE_BUTTON_LEFT);
    }

    public static void clickSlot(ClientGameTestContext context, int slot, int button) {
        glideTo(context, slotCentre(context, slot));
        press(context, button);
    }

    /** A click that leaves the hand free to move on: the next glide is the pause before the next press. */
    private static void press(ClientGameTestContext context, int button) {
        context.getInput().holdMouse(button);
        try {
            context.waitTicks(ClientGameTestPlayerActions.VISIBLE_PRESS_TICKS);
        } finally {
            context.getInput().releaseMouse(button);
        }
    }

    private static void drag(ClientGameTestContext context, CraftingPlan.Move move) {
        List<Vec2> centres = move.path().stream().map(cell -> slotCentre(context, cell)).toList();
        glideTo(context, centres.getFirst());
        RecordingEvents.craft(move.targets(), true);
        context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        try {
            context.waitTick();
            follow(context, CursorPath.smooth(centres, TICKS_PER_CELL * centres.size()));
        } finally {
            context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        }
    }

    private static void glideTo(ClientGameTestContext context, Vec2 to) {
        Vec2 from = context.computeOnClient(client -> new Vec2(
                (float) client.mouseHandler.getScaledXPos(client.getWindow()),
                (float) client.mouseHandler.getScaledYPos(client.getWindow())));
        float distance = (float) Math.sqrt(from.distanceToSqr(to));
        int ticks = Math.clamp((int) Math.ceil(distance / GLIDE_PER_TICK), FEWEST_GLIDE_TICKS, MOST_GLIDE_TICKS);
        follow(context, new CursorPath(List.of(from, to), ticks));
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

    private static Vec2 slotCentre(ClientGameTestContext context, int index) {
        return context.computeOnClient(client -> {
            if (!(client.gui.screen() instanceof AbstractContainerScreen<?> screen)) {
                throw new AssertionError("Crafting needs an open container screen, not " + client.gui.screen());
            }
            Slot slot = screen.getMenu().getSlot(index);
            ContainerScreenAccessor corner = (ContainerScreenAccessor) screen;
            return new Vec2(
                    corner.minecraftmodconventions$leftPos() + slot.x + SLOT_CENTRE,
                    corner.minecraftmodconventions$topPos() + slot.y + SLOT_CENTRE);
        });
    }
}
