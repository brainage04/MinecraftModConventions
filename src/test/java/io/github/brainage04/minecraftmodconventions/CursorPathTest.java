package io.github.brainage04.minecraftmodconventions;

import net.minecraft.world.phys.Vec2;
import org.junit.jupiter.api.Test;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CursorPathTest {
    private static final int SLOT = 18;
    private static final int TICKS_PER_CELL = 2;

    @Test
    void aGlideIsAStraightLineThatStartsAndEndsAtRest() {
        CursorPath glide = new CursorPath(List.of(new Vec2(0, 0), new Vec2(90, 30)), 5);
        assertEquals(new Vec2(0, 0), glide.at(0.0F));
        assertEquals(90.0F, glide.at(1.0F).x, 1.0E-3F);
        assertEquals(45.0F, glide.at(0.5F).x, 1.0E-3F);
        assertEquals(glide.at(0.3F).x / 3.0F, glide.at(0.3F).y, 1.0E-3F);
        float first = glide.at(0.05F).x;
        float middle = glide.at(0.5F).x - glide.at(0.45F).x;
        assertTrue(first < middle / 4.0F, first + " and " + middle);
    }

    @Test
    void everyDragEntersEachOfItsSlotsOnSomeTick() {
        List<List<List<Integer>>> recipes = List.of(
                List.of(List.of(1, 2, 3, 7, 8, 9), List.of(4, 5, 6)),
                List.of(List.of(1, 9), List.of(2, 4, 6, 8), List.of(3, 7), List.of(5)),
                List.of(List.of(1, 3), List.of(2), List.of(4, 6), List.of(5), List.of(7, 8, 9)),
                List.of(List.of(1, 2, 3, 4, 5, 6, 7, 8, 9)));
        for (List<List<Integer>> recipe : recipes) {
            Set<Integer> filled = new HashSet<>();
            for (CraftingPlan.Move move : CraftingPlan.of(recipe)) {
                if (move.drag()) {
                    CursorPath drag = CursorPath.smooth(
                            move.path().stream().map(CursorPathTest::centre).toList(),
                            TICKS_PER_CELL * move.path().size());
                    Set<Integer> entered = new HashSet<>();
                    for (int tick = 1; tick <= drag.ticks(); tick++) {
                        entered.add(slotAt(drag.at((float) tick / drag.ticks())));
                    }
                    assertTrue(entered.containsAll(move.targets()), move + " only enters " + entered);
                    for (int slot : entered) {
                        assertTrue(filled.contains(slot) || recipe.get(move.stack()).contains(slot),
                                move + " also fills slot " + slot);
                    }
                }
                filled.addAll(move.targets());
            }
        }
    }

    @Test
    void aDragThatTurnsBackOverTheCentreGetsMoreTicksAndAStraightOneDoesNot() {
        List<Vec2> turning = List.of(2, 5, 4, 5, 8, 5, 6).stream().map(CursorPathTest::centre).toList();
        assertEquals(15, CursorPath.smooth(turning, 14).ticks());
        List<Vec2> straight = List.of(1, 2, 3).stream().map(CursorPathTest::centre).toList();
        assertEquals(6, CursorPath.smooth(straight, 6).ticks());
    }

    private static Vec2 centre(int cell) {
        return new Vec2(((cell - 1) % 3 + 0.5F) * SLOT, ((cell - 1) / 3 + 0.5F) * SLOT);
    }

    private static int slotAt(Vec2 place) {
        return (int) Math.floor(place.y / SLOT) * 3 + (int) Math.floor(place.x / SLOT) + 1;
    }
}
