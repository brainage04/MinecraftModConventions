package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.ItemDetours.Change;
import io.github.brainage04.minecraftmodconventions.ItemDetours.Held;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ItemDetoursTest {
    private static final Object BAG = "bag";
    private static final Object GRID = "grid";
    private final ItemDetours detours = new ItemDetours();

    private static Held slot(Object container, int index, String item, int count) {
        return new Held(container, index, item, item, count);
    }

    private static Change change(Object container, int index, String before, int had, String after, int has) {
        return new Change(slot(container, index, before, had), slot(container, index, after, has));
    }

    private static Change taken(Object container, int index, String item, int count) {
        return change(container, index, item, count, null, 0);
    }

    private static Change laid(Object container, int index, String item, int count) {
        return change(container, index, null, 0, item, count);
    }

    private String pick(Object container, int index, String item, int count) {
        return detours.click(List.of(taken(container, index, item, count)), List.of(), false, false, true);
    }

    private String put(Object container, int index, String item, int count, boolean carrying) {
        return detours.click(List.of(), List.of(laid(container, index, item, count)), false, false, carrying);
    }

    private void takeResult(String item) {
        assertNull(detours.click(List.of(taken("result", 0, item, 1)), List.of(), true, false, true));
    }

    @Test
    void aCraftedItemLaidInTheInventoryAndTakenOutAgainFails() {
        takeResult("skate");
        assertNull(put(BAG, 3, "skate", 1, false));
        String fault = pick(BAG, 3, "skate", 1);
        assertTrue(fault.startsWith("skate is laid down and picked up again unchanged"), fault);
    }

    @Test
    void closingTheScreenLaysTheItemDownToo() {
        takeResult("skate");
        detours.closedCarrying(List.of(laid(BAG, 0, "skate", 1)));
        assertTrue(pick(BAG, 0, "skate", 1).startsWith("skate is laid down"));
    }

    @Test
    void theRestOfAStackGoesBackAndMayBeUsedAgain() {
        assertNull(pick(BAG, 0, "leather", 64));
        assertNull(detours.click(
                List.of(), List.of(laid(GRID, 1, "leather", 1), laid(GRID, 2, "leather", 1)), false, false, true));
        assertNull(put(BAG, 0, "leather", 62, false));
        assertNull(pick(BAG, 0, "leather", 62));
    }

    @Test
    void everyPlaceThatAStackIsSplitIntoCounts() {
        pick(BAG, 0, "leather", 64);
        assertNull(put(BAG, 1, "leather", 1, true));
        assertNull(put(BAG, 2, "leather", 1, true));
        assertNull(put(BAG, 0, "leather", 62, false));
        assertTrue(pick(BAG, 2, "leather", 1).startsWith("leather is laid down"));
    }

    @Test
    void aStackPickedUpForNothingFailsAndOneMovedToAnotherSlotPasses() {
        pick(BAG, 0, "leather", 64);
        assertTrue(put(BAG, 0, "leather", 64, false).startsWith("leather is picked up and put back"));
        pick(BAG, 0, "iron", 64);
        assertNull(put(BAG, 5, "iron", 64, false));
    }

    @Test
    void anItemTakenBackOutOfTheGridFailsUnlessItChanged() {
        pick(BAG, 0, "boots", 1);
        assertNull(put(GRID, 1, "boots", 1, false));
        assertNull(pick(GRID, 1, "enchanted boots", 1));
        assertNull(put(BAG, 0, "enchanted boots", 1, false));
        pick(BAG, 1, "stick", 1);
        put(GRID, 1, "stick", 1, false);
        assertTrue(pick(GRID, 1, "stick", 1).startsWith("stick is laid down"));
    }

    @Test
    void aShiftClickOrANumberKeyInOneInventoryIsOneMove() {
        assertNull(detours.click(
                List.of(taken(BAG, 9, "bow", 1)), List.of(laid(BAG, 0, "bow", 1)), false, false, false));
    }

    @Test
    void anAllowedDetourPassesForItsItemOnly() {
        detours.allow("skate");
        put(BAG, 3, "skate", 1, false);
        assertNull(pick(BAG, 3, "skate", 1));
        put(BAG, 4, "stick", 1, false);
        assertTrue(pick(BAG, 4, "stick", 1).startsWith("stick"));
    }

    @Test
    void anotherStackOfTheSameItemIsNotTheOneJustLaidDown() {
        takeResult("stick");
        assertNull(put(BAG, 3, "stick", 4, false));
        assertNull(pick(BAG, 7, "stick", 4));
    }

    @Test
    void onlyTheItemsLaidOnAStackCountWhenPartOfItIsTaken() {
        takeResult("stick");
        assertNull(detours.click(List.of(), List.of(change(BAG, 3, "stick", 10, "stick", 14)), false, false, false));
        assertNull(detours.click(List.of(change(BAG, 3, "stick", 14, "stick", 4)), List.of(), false, false, true));
        detours.click(List.of(), List.of(laid(GRID, 1, "stick", 10)), false, false, false);
        assertTrue(pick(BAG, 3, "stick", 4).startsWith("stick is laid down"));
    }

    @Test
    void aDoubleClickThatJoinsTwoStacksUsesTheFirstOneAndAnEmptyOneDoesNot() {
        assertNull(pick(BAG, 0, "stick", 4));
        assertNull(detours.click(List.of(taken(BAG, 1, "stick", 4)), List.of(), false, true, true));
        assertNull(put(BAG, 0, "stick", 8, false));
        pick(BAG, 5, "iron", 4);
        assertNull(detours.click(List.of(), List.of(), false, true, true));
        assertTrue(put(BAG, 5, "iron", 4, false).startsWith("iron is picked up and put back"));
    }

    @Test
    void aDoubleClickThatGathersALaidStackFails() {
        takeResult("stick");
        assertNull(put(BAG, 3, "stick", 4, false));
        assertNull(pick(BAG, 7, "stick", 4));
        String fault = detours.click(List.of(taken(BAG, 3, "stick", 4)), List.of(), false, true, true);
        assertTrue(fault.startsWith("stick is laid down"), fault);
    }
}
