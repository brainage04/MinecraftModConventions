package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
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
                putBack(context, firstStackSlot + carried);
                carried = move.stack();
                clickSlot(context, firstStackSlot + carried, InputConstants.MOUSE_BUTTON_LEFT);
            }
            if (move.drag()) {
                drag(context, move);
            } else {
                ClientGameTestMouse.glideTo(context, slotCentre(context, move.targets().getFirst()));
                RecordingEvents.craft(move.targets(), false);
                ClientGameTestMouse.press(context, InputConstants.MOUSE_BUTTON_RIGHT);
            }
        }
        putBack(context, firstStackSlot + carried);
    }

    /** Returns what is left of a stack to its slot, because a carried item blocks the next stack and the result. */
    private static void putBack(ClientGameTestContext context, int stackSlot) {
        if (context.computeOnClient(client -> !client.player.containerMenu.getCarried().isEmpty())) {
            clickSlot(context, stackSlot, InputConstants.MOUSE_BUTTON_LEFT);
        }
    }

    /** Takes the crafted item onto the cursor. */
    public static void takeResult(ClientGameTestContext context) {
        clickSlot(context, RESULT_SLOT, InputConstants.MOUSE_BUTTON_LEFT);
    }

    public static void clickSlot(ClientGameTestContext context, int slot, int button) {
        ClientGameTestMouse.click(context, slotCentre(context, slot), button);
    }

    private static void drag(ClientGameTestContext context, CraftingPlan.Move move) {
        List<Vec2> centres = move.path().stream().map(cell -> slotCentre(context, cell)).toList();
        ClientGameTestMouse.glideTo(context, centres.getFirst());
        RecordingEvents.craft(move.targets(), true);
        ClientGameTestMouse.drag(context, centres, InputConstants.MOUSE_BUTTON_RIGHT);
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
