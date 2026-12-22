package io.github.brainage04.minecraftmodconventions;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.brainage04.minecraftmodconventions.mixin.ContainerScreenAccessor;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.phys.Vec2;

import java.util.List;
import java.util.Objects;
import java.util.stream.IntStream;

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
        CraftingPlan.Layout layout = layout(context, cells.size(), firstStackSlot);
        int carried = -1;
        for (CraftingPlan.Move move : CraftingPlan.of(cells, layout)) {
            if (move.stack() != carried) {
                carried = move.stack();
                clickSlot(context, firstStackSlot + carried, InputConstants.MOUSE_BUTTON_LEFT);
            }
            if (move.drag()) {
                drag(context, move, layout);
            } else {
                ClientGameTestMouse.glideTo(context, layout.cell(move.targets().getFirst()));
                RecordingEvents.craft(move.targets(), false);
                ClientGameTestMouse.press(context, InputConstants.MOUSE_BUTTON_RIGHT);
            }
        }
    }

    /** Takes the crafted item onto the cursor. */
    public static void takeResult(ClientGameTestContext context) {
        clickSlot(context, RESULT_SLOT, InputConstants.MOUSE_BUTTON_LEFT);
    }

    public static void clickSlot(ClientGameTestContext context, int slot, int button) {
        ClientGameTestMouse.click(context, context.computeOnClient(client -> slotCentre(client, slot)), button);
    }

    private static void drag(ClientGameTestContext context, CraftingPlan.Move move, CraftingPlan.Layout layout) {
        List<Vec2> centres = move.path().stream().map(layout::cell).toList();
        ClientGameTestMouse.glideTo(context, centres.getFirst());
        RecordingEvents.craft(move.targets(), true);
        ClientGameTestMouse.drag(context, centres, InputConstants.MOUSE_BUTTON_RIGHT);
    }

    private static CraftingPlan.Layout layout(ClientGameTestContext context, int stacks, int firstStackSlot) {
        return context.computeOnClient(client -> new CraftingPlan.Layout(
                new Vec2(
                        (float) client.mouseHandler.getScaledXPos(client.getWindow()),
                        (float) client.mouseHandler.getScaledYPos(client.getWindow())),
                IntStream.range(0, stacks).mapToObj(stack -> slotCentre(client, firstStackSlot + stack)).toList(),
                IntStream.rangeClosed(1, CraftingPlan.WIDTH * CraftingPlan.WIDTH)
                        .mapToObj(cell -> slotCentre(client, cell)).toList(),
                slotCentre(client, RESULT_SLOT)));
    }

    private static Vec2 slotCentre(Minecraft client, int index) {
        if (!(client.gui.screen() instanceof AbstractContainerScreen<?> screen)) {
            throw new AssertionError("Crafting needs an open container screen, not " + client.gui.screen());
        }
        Slot slot = screen.getMenu().getSlot(index);
        ContainerScreenAccessor corner = (ContainerScreenAccessor) screen;
        return new Vec2(
                corner.minecraftmodconventions$leftPos() + slot.x + SLOT_CENTRE,
                corner.minecraftmodconventions$topPos() + slot.y + SLOT_CENTRE);
    }
}
