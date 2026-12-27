package io.github.brainage04.minecraftmodconventions;

import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CraftingPlanTest {
    @Test
    void twoRowsOfOneItemAreOneDragAcrossTheMiddleRowPlacedFirst() {
        List<List<Integer>> cells = List.of(List.of(1, 2, 3, 7, 8, 9), List.of(4, 5, 6));
        List<CraftingPlan.Move> moves = CraftingPlan.of(cells);
        assertEquals(List.of(1, 0), moves.stream().map(CraftingPlan.Move::stack).toList());
        assertTrue(moves.stream().allMatch(CraftingPlan.Move::drag));
        assertFills(cells, moves);
    }

    @Test
    void cornersAndEdgesAroundACentreItemAreDragsOverWhatIsAlreadyPlaced() {
        List<List<Integer>> cells = List.of(List.of(1, 9), List.of(2, 4, 6, 8), List.of(3, 7), List.of(5));
        List<CraftingPlan.Move> moves = CraftingPlan.of(cells);
        assertEquals(4, moves.size());
        assertTrue(moves.stream().map(CraftingPlan.Move::path).toList().containsAll(
                List.of(List.of(1, 5, 9), List.of(3, 5, 7))), "straight over the center: " + moves);
        CraftingPlan.Move edges = moves.stream().filter(move -> move.stack() == 1).findFirst().orElseThrow();
        assertEquals(3 * Math.sqrt(2.0D), edges.length(), 1.0E-9D, "diagonally from edge to edge");
        assertFills(cells, moves);
    }

    @Test
    void aStackWithNoWayBetweenItsSlotsIsClickedInEach() {
        List<List<Integer>> cells = List.of(List.of(1, 9));
        List<CraftingPlan.Move> moves = CraftingPlan.of(cells);
        assertEquals(2, moves.size());
        assertFills(cells, moves);
    }

    @Test
    void aSlotOutsideTheGridOrSharedByTwoItemsIsRefused() {
        assertThrows(IllegalArgumentException.class, () -> CraftingPlan.of(List.of(List.of(0))));
        assertThrows(IllegalArgumentException.class, () -> CraftingPlan.of(List.of(List.of(10))));
        assertThrows(IllegalArgumentException.class, () -> CraftingPlan.of(List.of(List.of(1), List.of(1))));
    }

    /** Plays the moves: the cursor goes only to neighbours, diagonals included, and never an empty slot that another item needs. */
    private static void assertFills(List<List<Integer>> cells, List<CraftingPlan.Move> moves) {
        Set<Integer> filled = new TreeSet<>();
        for (CraftingPlan.Move move : moves) {
            List<Integer> path = move.path();
            for (int step = 0; step < path.size(); step++) {
                int cell = path.get(step);
                assertTrue(filled.contains(cell) || cells.get(move.stack()).contains(cell),
                        "the cursor crosses empty slot " + cell);
                if (step > 0) {
                    int before = path.get(step - 1);
                    int rows = Math.abs((cell - 1) / 3 - (before - 1) / 3);
                    int columns = Math.abs((cell - 1) % 3 - (before - 1) % 3);
                    assertEquals(1, Math.max(rows, columns), before + " and " + cell + " do not touch");
                }
            }
            assertTrue(path.containsAll(move.targets()));
            assertTrue(cells.get(move.stack()).containsAll(move.targets()));
            for (int target : move.targets()) {
                assertTrue(filled.add(target), "slot " + target + " is filled twice");
            }
        }
        assertEquals(cells.stream().mapToInt(List::size).sum(), filled.size());
    }
}
