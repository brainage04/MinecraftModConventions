package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.inventory.ContainerInput;
import org.junit.jupiter.api.Test;

final class CraftingClicksTest {
    private static final int LEFT = 0;
    private static final int RIGHT = 1;

    private final CraftingClicks clicks = new CraftingClicks();

    @Test
    void rightClickingAnItemIntoNeighbouringSlotsNamesTheItem() {
        assertNull(place("wool", 0, 0));
        String fault = place("wool", 1, 0);
        assertNotNull(fault);
        assertTrue(fault.contains("wool"), fault);
        clicks.reset();
        assertNull(place("wool", 0, 0));
        assertNotNull(place("wool", 1, 1), "a diagonal neighbour can be dragged over too");
    }

    @Test
    void slotsThatDoNotTouchMayBeClicked() {
        assertNull(place("blaze_rod", 0, 0));
        assertNull(place("blaze_rod", 2, 0));
        assertNull(place("blaze_rod", 0, 2));
    }

    @Test
    void aDragPasses() {
        for (int column = 0; column < 3; column++) {
            assertNull(clicks.click(ContainerInput.QUICK_CRAFT, RIGHT, "wool", column * 18, 0));
        }
    }

    @Test
    void anotherItemOrAClickElsewhereBreaksTheRun() {
        assertNull(place("wool", 0, 0));
        assertNull(place("membrane", 1, 0));
        assertNull(clicks.click(ContainerInput.PICKUP, LEFT, null, 0, 0));
        assertNull(place("membrane", 2, 0));
    }

    private String place(String item, int column, int row) {
        return clicks.click(ContainerInput.PICKUP, RIGHT, item, column * 18, row * 18);
    }
}
