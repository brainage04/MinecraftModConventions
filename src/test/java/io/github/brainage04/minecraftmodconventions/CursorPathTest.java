package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.stream.IntStream;
import net.minecraft.world.phys.Vec2;
import org.junit.jupiter.api.Test;

class CursorPathTest {
    private static final int SLOT = 18;
    private static final int FRAMES_PER_TICK = 3;
    /** R14's limits, CURSOR_JERK and CURSOR_JERK_PIXELS in scripts/film_checks.py, the second in GUI pixels. */
    private static final float R14_SHARE = 0.2F;
    private static final float R14_UNSEEN = 2.0F / 3.0F;

    @Test
    void aGlideIsAStraightLineThatStartsAndEndsAtRest() {
        CursorPath glide = CursorPath.through(List.of(new Vec2(0, 0), new Vec2(90, 30)));
        assertEquals(new Vec2(0, 0), glide.at(0.0F));
        assertEquals(90.0F, glide.at(1.0F).x, 1.0E-3F);
        assertEquals(45.0F, glide.at(0.5F).x, 1.0E-3F);
        assertEquals(glide.at(0.3F).x / 3.0F, glide.at(0.3F).y, 1.0E-3F);
        float first = glide.at(0.05F).x;
        float middle = glide.at(0.5F).x - glide.at(0.45F).x;
        assertTrue(first < middle / 4.0F, first + " and " + middle);
    }

    @Test
    void aGlideGainsSpeedNoFasterThanACameraTurnWhereverTheVideoFramesFall() {
        for (int length = 1; length <= 300; length++) {
            assertSmooth(CursorPath.through(List.of(new Vec2(0, 0), new Vec2(length, 0))), length + " pixels");
        }
    }

    /** Every way to have some slots to fill, some filled with something else and some empty. */
    @Test
    void everyFirstDragEntersItsSlotsAndNoEmptyOne() {
        Set<List<Integer>> tried = new HashSet<>();
        for (int targets = 1; targets < 1 << 9; targets++) {
            int rest = ~targets & (1 << 9) - 1;
            for (int filled = rest; ; filled = filled - 1 & rest) {
                List<List<Integer>> cells =
                        filled == 0 ? List.of(slots(targets)) : List.of(slots(targets), slots(filled));
                int open = 0;
                for (CraftingPlan.Move move : CraftingPlan.of(cells)) {
                    List<Integer> own = cells.get(move.stack());
                    if (move.drag() && tried.add(List.of(open, move.hashCode()))) {
                        assertEnters(move, own, open);
                    }
                    for (int target : move.targets()) {
                        open |= CraftingPlan.bit(target);
                    }
                }
                if (filled == 0) {
                    break;
                }
            }
        }
    }

    private static void assertEnters(CraftingPlan.Move move, List<Integer> own, int filled) {
        CursorPath drag = CursorPath.through(move.path().stream().map(CursorPathTest::centre).toList());
        assertSmooth(drag, move.toString());
        Set<Integer> entered = new HashSet<>();
        for (int tick = 0; tick <= drag.ticks(); tick++) {
            entered.add(slotAt(drag.at((float) tick / drag.ticks())));
        }
        assertTrue(entered.containsAll(move.targets()), move + " enters only " + entered + " on a tick");
        int frames = drag.ticks() * FRAMES_PER_TICK;
        for (int frame = 0; frame <= frames; frame++) {
            int slot = slotAt(drag.at((float) frame / frames));
            assertTrue(own.contains(slot) || (filled & CraftingPlan.bit(slot)) != 0, move + " also fills slot " + slot);
        }
    }

    private static void assertSmooth(CursorPath path, String name) {
        int frames = path.ticks() * FRAMES_PER_TICK;
        for (int tenth = 0; tenth < 10; tenth++) {
            float most = 0.0F;
            float fastest = 0.0F;
            Vec2 last = path.at(0.0F);
            Vec2 lastStep = Vec2.ZERO;
            for (int frame = 0; frame <= frames + 1; frame++) {
                Vec2 next = path.at(Math.min(1.0F, (frame + tenth / 10.0F) / frames));
                Vec2 step = next.add(last.negated());
                most = Math.max(most, step.add(lastStep.negated()).length());
                fastest = Math.max(fastest, step.length());
                last = next;
                lastStep = step;
            }
            assertTrue(most <= 1.05D * CursorPath.MOST_CHANGE, name + " gains " + most);
            assertTrue(most <= Math.max(R14_UNSEEN, R14_SHARE * fastest), name + ": " + most + " of " + fastest);
        }
    }

    private static Vec2 centre(int cell) {
        return new Vec2(((cell - 1) % 3 + 0.5F) * SLOT, ((cell - 1) / 3 + 0.5F) * SLOT);
    }

    private static int slotAt(Vec2 place) {
        return (int) Math.floor(place.y / SLOT) * 3 + (int) Math.floor(place.x / SLOT) + 1;
    }

    private static List<Integer> slots(int mask) {
        return IntStream.rangeClosed(1, 9).filter(slot -> (mask & CraftingPlan.bit(slot)) != 0).boxed().toList();
    }
}
