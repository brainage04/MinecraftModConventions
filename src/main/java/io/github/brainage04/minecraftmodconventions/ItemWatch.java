package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.ItemDetours.Change;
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
        menu = player.containerMenu;
        List<Held> now = slots(menu);
        if (carried != null && menu.getCarried().isEmpty()) {
            DETOURS.closedCarrying(returned(player.getInventory(), now));
        }
        before = now;
        clicked = slotIndex >= 0 && slotIndex < before.size() ? menu.getSlot(slotIndex).getItem().copy() : ItemStack.EMPTY;
    }

    /** The inventory slots that got the carried item since the last click. */
    private static List<Change> returned(Object inventory, List<Held> now) {
        List<Change> returned = new ArrayList<>();
        for (Held slot : now) {
            for (Held old : before) {
                Change change = new Change(old, slot);
                if (slot.container() == inventory && old.sameSlot(slot) && carried.equals(slot.kind()) && change.laid() > 0) {
                    returned.add(change);
                }
            }
        }
        return returned;
    }

    public static void afterClick(Player player, int slotIndex, ContainerInput input) {
        if (!RuntimeChecks.isStageOpen() || menu != player.containerMenu || before.size() != menu.slots.size()) {
            return;
        }
        List<Held> after = slots(menu);
        boolean named = slotIndex >= 0 && slotIndex < after.size();
        boolean result = named && !clicked.isEmpty() && !menu.getSlot(slotIndex).mayPlace(clicked);
        List<Change> taken = new ArrayList<>();
        List<Change> grown = new ArrayList<>();
        for (int index = 0; index < after.size(); index++) {
            Change change = new Change(before.get(index), after.get(index));
            Slot slot = menu.getSlot(index);
            // Taking a result uses up the ingredients, which moves none of them.
            if (change.taken() > 0 && (index == slotIndex || !result && slot.mayPlace(slot.getItem()))) {
                taken.add(index == slotIndex ? 0 : taken.size(), change);
            }
            if (change.laid() > 0 && slot.mayPlace(slot.getItem())) {
                grown.add(change);
            }
        }
        before = after;
        carried = menu.getCarried().isEmpty() ? null : kind(menu.getCarried());
        RecordingFaults.note(RecordingFaults.Rule.R21,
                DETOURS.click(taken, grown, result, input == ContainerInput.PICKUP_ALL, carried != null));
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
