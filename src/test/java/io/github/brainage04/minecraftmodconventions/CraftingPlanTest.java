package io.github.brainage04.minecraftmodconventions;

import net.minecraft.world.phys.Vec2;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;
import java.util.stream.IntStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CraftingPlanTest {
    /** The crafting table's own slots (CraftingMenu, 26.3), and stacks from the first inventory slot on. */
    static final CraftingPlan.Layout TABLE = new CraftingPlan.Layout(
            new Vec2(88, 83),
            IntStream.range(0, 9).mapToObj(stack -> new Vec2(16 + 18 * stack, 92)).toList(),
            IntStream.range(0, 9).mapToObj(cell -> new Vec2(38 + 18 * (cell % 3), 25 + 18 * (cell / 3))).toList(),
            new Vec2(132, 43));

    @Test
    void rodsInOppositeCornersAreDraggedStraightAcrossTheCentreItem() {
        List<List<Integer>> cells = List.of(List.of(1, 9), List.of(2, 4, 6, 8), List.of(3, 7), List.of(5));
        List<CraftingPlan.Move> moves = CraftingPlan.of(cells, TABLE);
        assertEquals(3, moves.getFirst().stack());
        for (CraftingPlan.Move move : moves) {
            if (move.stack() == 0 || move.stack() == 2) {
                assertEquals(2, move.path().size(), move.toString());
            }
        }
        CraftingPlan.Move gold = moves.stream().filter(move -> move.stack() == 1).findFirst().orElseThrow();
        assertEquals(4, gold.path().size(), gold.toString());
    }

    @Test
    void twoRowsOfOneItemAreOneDragAcrossTheMiddleRowPlacedFirst() {
        List<List<Integer>> cells = List.of(List.of(1, 2, 3, 7, 8, 9), List.of(4, 5, 6));
        List<CraftingPlan.Move> moves = CraftingPlan.of(cells, TABLE);
        assertEquals(List.of(1, 0), moves.stream().map(CraftingPlan.Move::stack).toList());
        assertTrue(moves.stream().allMatch(CraftingPlan.Move::drag));
        assertFills(cells, moves);
    }

    @Test
    void cornersAndEdgesAroundACentreItemAreDragsOverWhatIsAlreadyPlaced() {
        List<List<Integer>> cells = List.of(List.of(1, 9), List.of(2, 4, 6, 8), List.of(3, 7), List.of(5));
        List<CraftingPlan.Move> moves = CraftingPlan.of(cells, TABLE);
        assertEquals(4, moves.size());
        assertFalse(moves.getFirst().drag());
        assertFills(cells, moves);
    }

    @Test
    void aStackWithNoWayBetweenItsSlotsIsClickedInEach() {
        List<List<Integer>> cells = List.of(List.of(1, 9));
        List<CraftingPlan.Move> moves = CraftingPlan.of(cells, TABLE);
        assertEquals(2, moves.size());
        assertFills(cells, moves);
    }

    @Test
    void aSlotOutsideTheGridOrSharedByTwoItemsIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> CraftingPlan.of(List.of(List.of(0)), TABLE));
        assertThrows(IllegalArgumentException.class, () -> CraftingPlan.of(List.of(List.of(10)), TABLE));
        assertThrows(IllegalArgumentException.class, () -> CraftingPlan.of(List.of(List.of(1), List.of(1)), TABLE));
    }

    /** Plays the moves: the cursor never stops on an empty slot that another item needs. */
    private static void assertFills(List<List<Integer>> cells, List<CraftingPlan.Move> moves) {
        Set<Integer> filled = new TreeSet<>();
        for (CraftingPlan.Move move : moves) {
            List<Integer> path = move.path();
            for (int cell : path) {
                assertTrue(filled.contains(cell) || cells.get(move.stack()).contains(cell),
                        "the cursor crosses empty slot " + cell);
            }
            assertTrue(cells.get(move.stack()).containsAll(move.targets()));
            for (int target : move.targets()) {
                assertTrue(filled.add(target), "slot " + target + " is filled twice");
            }
        }
        assertEquals(cells.stream().mapToInt(List::size).sum(), filled.size());
    }
}
