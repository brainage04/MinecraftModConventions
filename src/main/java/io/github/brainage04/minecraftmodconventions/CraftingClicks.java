package io.github.brainage04.minecraftmodconventions;

import java.util.Locale;
import net.minecraft.world.inventory.ContainerInput;

/** R10: finds an item placed in neighbouring crafting slots by single right clicks, where a player would drag. */
final class CraftingClicks {
    private static final int SLOT_SPACING = 18;
    // Menus number the buttons from 0, unlike InputConstants (AbstractContainerMenu.doClick in 26.3).
    private static final int MENU_RIGHT_BUTTON = 1;

    private Object lastItem;
    private int lastX;
    private int lastY;

    /** The item is null unless the click lands on a crafting grid slot that can take one of the carried items. */
    String click(ContainerInput input, int button, Object item, int x, int y) {
        if (input != ContainerInput.PICKUP || button != MENU_RIGHT_BUTTON || item == null) {
            lastItem = null;
            return null;
        }
        boolean neighbour = item.equals(lastItem)
                && Math.max(Math.abs(x - lastX), Math.abs(y - lastY)) == SLOT_SPACING;
        lastItem = item;
        lastX = x;
        lastY = y;
        return neighbour
                ? String.format(Locale.ROOT, "%s is placed in neighbouring crafting slots by single right clicks;"
                        + " hold the right button and drag over the slots", item)
                : null;
    }

    void reset() {
        lastItem = null;
    }
}
