package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.stream.IntStream;
import net.minecraft.world.inventory.ContainerInput;
import org.junit.jupiter.api.Test;

final class CraftingClicksTest {
    private static final int RIGHT = 1;

    private final CraftingClicks clicks = new CraftingClicks();
    private int filled;

    @Test
    void singleClicksInNeighbouringSlotsNameTheItem() {
        assertNull(click("wool", 1));
        String fault = click("wool", 2);
        assertNotNull(fault);
        assertTrue(fault.contains("wool"), fault);
    }

    @Test
    void aSlotFilledBetweenTwoClicksLetsADragCrossIt() {
        assertNull(click("gold", 1));
        assertNull(click("carpet", 2));
        assertNotNull(click("gold", 3));
    }

    @Test
    void aDiagonalNeighbourNeedsADrag() {
        assertNull(click("blaze_rod", 1));
        assertNotNull(click("blaze_rod", 5));
    }

    @Test
    void slotsNoDragCanJoinMayBeClicked() {
        assertNull(click("blaze_rod", 1));
        assertNull(click("blaze_rod", 3));
        assertNull(click("breeze_rod", 9));
    }

    @Test
    void theShortestWayPassesAndADetourFails() {
        assertNull(drag(0b000010000, new int[] {1, 9}, 1, 5, 9), "straight over the filled middle");
        assertNotNull(drag(0b111111110, new int[] {1, 9}, 1, 2, 3, 6, 9), "around the edge");
        assertNull(drag(0, new int[] {2, 4, 6, 8}, 2, 4, 8, 6), "gold from edge to edge");
        assertNotNull(drag(0b000010000, new int[] {4, 6}, 4, 1, 2, 3, 6), "around a filled slot");
    }

    private String drag(int filledBefore, int[] targets, int... way) {
        clicks.moved(false, 0.0D, 0.0D);
        for (int slot : way) {
            clicks.moved(true, 18.0D * ((slot - 1) % 3), 18.0D * ((slot - 1) / 3));
        }
        for (int target : targets) {
            clicks.draggedOver(target);
        }
        return clicks.dragEnded(filledBefore);
    }

    @Test
    void severalItemsInOneSlotNeedNoDrag() {
        assertNull(click("wool", 5));
        assertNull(click("wool", 5));
        assertNotNull(click("wool", 6));
    }

    @Test
    void anEmptiedGridStartsAgain() {
        assertNull(click("wool", 1));
        filled = 0;
        assertNull(click("wool", 2));
    }

    @Test
    void whatThePlannerPressesAlwaysPasses() {
        for (int first = 1; first < 1 << 9; first++) {
            int rest = ~first & (1 << 9) - 1;
            for (int second : new int[] {0, rest, rest & 0b010101010, rest & 0b101010101}) {
                List<List<Integer>> cells = second == 0 ? List.of(slots(first)) : List.of(slots(first), slots(second));
                filled = 0;
                clicks.reset();
                for (CraftingPlan.Move move : CraftingPlan.of(cells)) {
                    for (int slot : move.targets()) {
                        ContainerInput input = move.drag() ? ContainerInput.QUICK_CRAFT : ContainerInput.PICKUP;
                        assertNull(clicks.place(input, RIGHT, move.stack(), slot, filled), () -> cells + ": " + move);
                        filled |= CraftingPlan.bit(slot);
                    }
                }
                assertEquals(first | second, filled);
            }
        }
    }

    @Test
    void anItemTakenOutOfItsSlotIsNoLongerPartOfTheDrag() {
        assertNull(click("wool", 1));
        assertNull(click("carpet", 9));
        filled &= ~CraftingPlan.bit(1);
        assertNull(click("wool", 2));
    }

    @Test
    void anItemReplacedByAnotherIsNoLongerPartOfTheDrag() {
        assertNull(click("wool", 1));
        filled &= ~CraftingPlan.bit(1);
        assertNull(click("carpet", 1));
        assertNull(click("wool", 2));
    }

    @Test
    void anItemReplacedWithALeftClickOrASwapIsNoLongerPartOfTheDrag() {
        assertNull(click("wool", 1));
        assertNull(clicks.place(ContainerInput.PICKUP, 0, "carpet", 1, 0));
        assertNull(click("wool", 2));
        clicks.swapped(2);
        assertNull(click("wool", 3));
    }

    private String click(String item, int slot) {
        String fault = clicks.place(ContainerInput.PICKUP, RIGHT, item, slot, filled);
        filled |= CraftingPlan.bit(slot);
        return fault;
    }

    private static List<Integer> slots(int mask) {
        return IntStream.rangeClosed(1, 9)
                .filter(slot -> (mask & CraftingPlan.bit(slot)) != 0).boxed().toList();
    }
}
