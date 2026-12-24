package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.ItemDetours.Held;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.AbstractContainerMenu;
import net.minecraft.world.inventory.ContainerInput;
import net.minecraft.world.inventory.Slot;
import net.minecraft.world.item.ItemStack;

import java.util.ArrayList;
import java.util.List;

/** Tells {@link ItemDetours} what each click in a menu moved. Client thread only. */
public final class ItemWatch {
    private static final ItemDetours DETOURS = new ItemDetours();
    private static List<Held> before = List.of();
    private static ItemStack clicked = ItemStack.EMPTY;
    private static AbstractContainerMenu menu;
    private static Object carried;

    private ItemWatch() {
    }

    static void beginStage() {
        DETOURS.beginStage();
        before = List.of();
        menu = null;
        carried = null;
    }

    static void allow(String item) {
        DETOURS.allow(item);
    }

    public static void beforeClick(Player player, int slotIndex) {
        if (!RuntimeChecks.isStageOpen()) {
            return;
        }
        if (carried != null && menu != player.containerMenu) {
            DETOURS.closedCarrying(player.getInventory(), carried);
        }
        menu = player.containerMenu;
        before = slots(menu);
        clicked = slotIndex >= 0 && slotIndex < before.size() ? menu.getSlot(slotIndex).getItem().copy() : ItemStack.EMPTY;
    }

    public static void afterClick(Player player, int slotIndex, ContainerInput input) {
        if (!RuntimeChecks.isStageOpen() || menu != player.containerMenu || before.size() != menu.slots.size()) {
            return;
        }
        List<Held> after = slots(menu);
        List<Held> grown = new ArrayList<>();
        for (int index = 0; index < after.size(); index++) {
            Held old = before.get(index);
            Held now = after.get(index);
            Slot slot = menu.getSlot(index);
            if (now.kind() != null && (!now.kind().equals(old.kind()) || now.count() > old.count())
                    && slot.mayPlace(slot.getItem())) {
                grown.add(now);
            }
        }
        // A double click gathers a stack from many slots, so it names none.
        boolean named = slotIndex >= 0 && slotIndex < after.size() && input != ContainerInput.PICKUP_ALL;
        carried = menu.getCarried().isEmpty() ? null : kind(menu.getCarried());
        RecordingFaults.note(RecordingFaults.Rule.R21, DETOURS.click(
                named ? before.get(slotIndex) : null, named ? after.get(slotIndex) : null, grown,
                named && !menu.getSlot(slotIndex).mayPlace(clicked), carried != null));
    }

    private static List<Held> slots(AbstractContainerMenu menu) {
        List<Held> held = new ArrayList<>(menu.slots.size());
        for (Slot slot : menu.slots) {
            ItemStack stack = slot.getItem();
            held.add(new Held(slot.container, slot.getContainerSlot(), stack.isEmpty() ? null : kind(stack),
                    BuiltInRegistries.ITEM.getKey(stack.getItem()).toString(), stack.getCount()));
        }
        return held;
    }

    private static Object kind(ItemStack stack) {
        return List.of(stack.getItem(), stack.getComponentsPatch());
    }
}
