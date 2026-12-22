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
    void slotsNoDragCanJoinMayBeClicked() {
        for (int slot : new int[] {2, 4, 6, 8}) {
            assertNull(click("blaze_rod", slot), () -> "slot " + slot);
        }
    }

    @Test
    void oppositeCornersNeedADragOnceTheCentreIsFilled() {
        assertNull(click("carpet", 5));
        assertNull(click("blaze_rod", 1));
        assertNotNull(click("blaze_rod", 9));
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
                for (CraftingPlan.Move move : CraftingPlan.of(cells, CraftingPlanTest.TABLE)) {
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
