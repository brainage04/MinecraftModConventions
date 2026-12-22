package io.github.brainage04.minecraftmodconventions;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.world.inventory.ContainerInput;

/** R10: finds an item placed by single right clicks in crafting slots that one right-click drag can cover. */
final class CraftingClicks {
    // Menus number the buttons from 0, unlike InputConstants (AbstractContainerMenu.doClick in 26.3).
    private static final int MENU_RIGHT_BUTTON = 1;

    private final Map<Object, Integer> clicked = new HashMap<>();

    /** A click with this item on a grid slot, 1 to 9, that can take one. The mask holds the slots filled before it. */
    String place(ContainerInput input, int button, Object item, int slot, int filled) {
        if (filled == 0) {
            clicked.clear();
        }
        if (input != ContainerInput.PICKUP || button != MENU_RIGHT_BUTTON) {
            return null;
        }
        int others = clicked.getOrDefault(item, 0) & ~CraftingPlan.bit(slot);
        clicked.put(item, others | CraftingPlan.bit(slot));
        return CraftingPlan.canDrag(slot, others, filled)
                ? String.format(Locale.ROOT, "%s is placed by single right clicks in crafting slots that one drag can"
                        + " cover; hold the right button and drag over the slots", item)
                : null;
    }

    void reset() {
        clicked.clear();
    }
}
