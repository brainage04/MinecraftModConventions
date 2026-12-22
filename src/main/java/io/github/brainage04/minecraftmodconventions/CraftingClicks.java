package io.github.brainage04.minecraftmodconventions;

import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import net.minecraft.world.inventory.ContainerInput;

/**
 * R10: finds an item placed by single right clicks in crafting slots that one right-click drag can cover, and a drag that
 * goes a longer way than it has to.
 */
final class CraftingClicks {
    // Menus number the buttons from 0, unlike InputConstants (AbstractContainerMenu.doClick in 26.3).
    private static final int MENU_RIGHT_BUTTON = 1;

    // The hand presses a little beside the first slot's centre and rounds its corners.
    private static final double SPARE_SLOTS = 0.5D;
    private static final double SPARE_SHARE = 1.05D;
    private static final double PIXELS_PER_SLOT = 18.0D;

    private double dragged;
    private double lastX = Double.NaN;
    private double lastY;
    private int targets;

    private final Map<Object, Integer> clicked = new HashMap<>();

    /** A click with this item on a grid slot, 1 to 9, that can take one. The mask holds the slots filled before it. */
    String place(ContainerInput input, int button, Object item, int slot, int filled) {
        // An item taken out again, or replaced by another, leaves no slot for the drag to cover.
        clicked.replaceAll((other, slots) -> slots & filled & ~CraftingPlan.bit(slot));
        if (input != ContainerInput.PICKUP || button != MENU_RIGHT_BUTTON) {
            return null;
        }
        int others = clicked.getOrDefault(item, 0);
        clicked.put(item, others | CraftingPlan.bit(slot));
        return CraftingPlan.canDrag(slot, others, filled)
                ? String.format(Locale.ROOT, "%s is placed by single right clicks in crafting slots that one drag can"
                        + " cover; hold the right button and drag over the slots", item)
                : null;
    }

    /** A click that swaps the item of a grid slot, 1 to 9, for the carried one. */
    void swapped(int slot) {
        clicked.replaceAll((item, slots) -> slots & ~CraftingPlan.bit(slot));
    }

    /** Follows the cursor, in GUI pixels, while the right button is down in a menu. */
    void moved(boolean pressed, double x, double y) {
        if (!pressed) {
            lastX = Double.NaN;
            return;
        }
        dragged = Double.isNaN(lastX) ? 0.0D : dragged + Math.hypot(x - lastX, y - lastY);
        lastX = x;
        lastY = y;
    }

    /** A grid slot, 1 to 9, that the drag which just ended filled. The menu names them all before the drag's end. */
    void draggedOver(int slot) {
        targets |= CraftingPlan.bit(slot);
    }

    String dragEnded(int filled) {
        int covered = targets;
        targets = 0;
        int first = Integer.numberOfTrailingZeros(covered);
        int open = covered | filled;
        if (Integer.bitCount(covered) < 2 || (covered & ~SlotPaths.reachable(first, open)) != 0) {
            return null;
        }
        double shortest = SlotPaths.length(SlotPaths.shortest(covered, open));
        double went = dragged / PIXELS_PER_SLOT;
        return went > SPARE_SHARE * shortest + SPARE_SLOTS
                ? String.format(Locale.ROOT, "a drag over %d crafting slots went %.1f slots far, and the shortest way is"
                        + " %.1f", Integer.bitCount(covered), went, shortest)
                : null;
    }

    void reset() {
        clicked.clear();
        targets = 0;
    }
}
