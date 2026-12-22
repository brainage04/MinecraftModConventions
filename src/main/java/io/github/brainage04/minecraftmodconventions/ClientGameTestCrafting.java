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
    private static final int FEWEST_GLIDE_TICKS = 2;
    private static final int MOST_GLIDE_TICKS = 3;
    private static final float GLIDE_PER_TICK = 36.0F;
    /** Where a drag presses, off the slot's centre, so the first move stays in that slot and counts it. */
    private static final int DRAG_START_OFFSET = 4;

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
                ClientGameTestPlayerActions.clickMouse(context, InputConstants.MOUSE_BUTTON_RIGHT);
            }
        }
    }

    /** Takes the crafted item onto the cursor. */
    public static void takeResult(ClientGameTestContext context) {
        clickSlot(context, RESULT_SLOT, InputConstants.MOUSE_BUTTON_LEFT);
    }

    public static void clickSlot(ClientGameTestContext context, int slot, int button) {
        glideTo(context, slotCentre(context, slot));
        ClientGameTestPlayerActions.clickMouse(context, button);
    }

    private static void drag(ClientGameTestContext context, CraftingPlan.Move move) {
        List<Integer> path = move.path();
        Vec2 from = slotCentre(context, path.getFirst());
        glideTo(context, from.add(new Vec2(-DRAG_START_OFFSET, 0.0F)));
        RecordingEvents.craft(move.targets(), true);
        context.getInput().holdMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        try {
            context.waitTick();
            moveTo(context, from);
            for (int cell : path.subList(1, path.size())) {
                Vec2 to = slotCentre(context, cell);
                for (int tick = 1; tick <= TICKS_PER_CELL; tick++) {
                    moveTo(context, between(from, to, (float) tick / TICKS_PER_CELL));
                }
                from = to;
            }
        } finally {
            context.getInput().releaseMouse(InputConstants.MOUSE_BUTTON_RIGHT);
        }
        context.waitTicks(ClientGameTestPlayerActions.RELEASED_GAP_TICKS);
    }

    private static void glideTo(ClientGameTestContext context, Vec2 to) {
        Vec2 from = context.computeOnClient(client -> new Vec2(
                (float) client.mouseHandler.getScaledXPos(client.getWindow()),
                (float) client.mouseHandler.getScaledYPos(client.getWindow())));
        float distance = (float) Math.sqrt(from.distanceToSqr(to));
        int ticks = Math.clamp((int) Math.ceil(distance / GLIDE_PER_TICK), FEWEST_GLIDE_TICKS, MOST_GLIDE_TICKS);
        for (int tick = 1; tick <= ticks; tick++) {
            moveTo(context, between(from, to, CameraTurn.ease((float) tick / ticks)));
        }
    }

    private static Vec2 between(Vec2 from, Vec2 to, float share) {
        return from.add(to.add(from.negated()).scale(share));
    }

    private static void moveTo(ClientGameTestContext context, Vec2 gui) {
        double pixelsPerGui = context.computeOnClient(client -> {
            Window window = client.getWindow();
            return (double) window.getScreenWidth() / window.getGuiScaledWidth();
        });
        context.getInput().setCursorPos(gui.x * pixelsPerGui, gui.y * pixelsPerGui);
        context.waitTick();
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
