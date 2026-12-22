package io.github.brainage04.minecraftmodconventions;

import net.minecraft.world.phys.Vec2;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.PriorityQueue;

/**
 * How a person fills a crafting grid: which stack goes in first, and which slots one right-click drag covers. It takes
 * the fewest presses, and of those the shortest way for the cursor. A drag goes straight from slot to slot, in any
 * direction, and skips a slot that already holds another item, so an ingredient placed early lets a later drag cross it.
 */
final class CraftingPlan {
    static final int WIDTH = 3;
    private static final int CELLS = WIDTH * WIDTH;
    /** More than any way across the screen, so that a press less always wins. */
    private static final double PRESS_COST = 1.0E6D;
    /** Less than any difference between two ways, so that a stop the line crosses anyway is left out. */
    private static final double STOP_COST = 1.0E-3D;
    private static final Leg[][] LEGS = legs();

    /**
     * Where the cursor starts and stops, in GUI pixels.
     *
     * @param stacks the middle of each stack's slot in the inventory
     * @param grid the middle of the grid slots 1 to 9
     */
    record Layout(Vec2 cursor, List<Vec2> stacks, List<Vec2> grid, Vec2 result) {
        Vec2 cell(int cell) {
            return this.grid.get(cell - 1);
        }
    }

    /**
     * One press of the right button with a stack from the inventory on the cursor.
     *
     * @param targets the grid slots, 1 to 9, that get one item, in the order the cursor enters them
     * @param path the grid slots the cursor goes straight between
     */
    record Move(int stack, List<Integer> targets, List<Integer> path) {
        boolean drag() {
            return this.targets.size() > 1;
        }
    }

    /**
     * A straight line between the middles of two slots.
     *
     * @param covered the slots whose middle it reaches; one whose edge it only clips is not sure to get its item
     * @param needed the slots it may touch, which must not be left empty
     */
    private record Leg(int[] covered, int needed) {
    }

    private record Drag(int filled, List<Integer> path, double length) {
    }

    /** {@code stack} is on the cursor, over {@code cell}. Both are -1 before the first press. */
    private record Stand(int filled, int stack, int cell) {
    }

    private record Step(double cost, Move move, Stand next) {
    }

    private record Place(int cell, int covered, double length, Place before) {
    }

    private final int[] stacks;
    private final int all;
    private final Layout layout;
    private final Map<Integer, List<Drag>> drags = new HashMap<>();
    private final Map<Stand, Step> steps = new HashMap<>();

    private CraftingPlan(int[] stacks, int all, Layout layout) {
        this.stacks = stacks;
        this.all = all;
        this.layout = layout;
    }

    /** The moves that fill the grid. {@code cells} holds each stack's grid slots, 1 to 9. */
    static List<Move> of(List<List<Integer>> cells, Layout layout) {
        int[] masks = new int[cells.size()];
        int all = 0;
        for (int stack = 0; stack < masks.length; stack++) {
            for (int cell : cells.get(stack)) {
                int bit = bit(cell);
                if ((all & bit) != 0) {
                    throw new IllegalArgumentException("Two ingredients share grid slot " + cell);
                }
                all |= bit;
                masks[stack] |= bit;
            }
            if (masks[stack] == 0) {
                throw new IllegalArgumentException("Stack " + stack + " fills no grid slot");
            }
        }
        CraftingPlan plan = new CraftingPlan(masks, all, layout);
        List<Move> moves = new ArrayList<>();
        for (Step step = plan.best(new Stand(0, -1, -1)); step.move() != null; step = plan.best(step.next())) {
            moves.add(step.move());
        }
        return List.copyOf(moves);
    }

    /** Whether a drag of one item can cover this slot and one of the others. Slots 1 to 9, masks with slot 1 lowest. */
    static boolean canDrag(int slot, int others, int filled) {
        return (reachable(slot - 1, bit(slot) | others | filled) & others) != 0;
    }

    static int bit(int cell) {
        if (cell < 1 || cell > CELLS) {
            throw new IllegalArgumentException("Grid slot " + cell + " is not between 1 and " + CELLS);
        }
        return 1 << cell - 1;
    }

    private Step best(Stand at) {
        Step known = this.steps.get(at);
        if (known != null) {
            return known;
        }
        Vec2 cursor = at.cell() < 0 ? this.layout.cursor() : this.layout.cell(at.cell());
        Step best = null;
        if (at.filled() == this.all) {
            best = new Step(distance(cursor, this.layout.result()), null, null);
        } else {
            boolean held = at.stack() >= 0 && (this.stacks[at.stack()] & ~at.filled()) != 0;
            for (int stack = 0; stack < this.stacks.length; stack++) {
                int targets = this.stacks[stack] & ~at.filled();
                if (targets == 0 || held && stack != at.stack()) {
                    continue;
                }
                Vec2 from = held ? cursor : this.layout.stacks().get(stack);
                double before = PRESS_COST + distance(cursor, from);
                for (Drag drag : this.drags(targets, at.filled())) {
                    Stand next = new Stand(at.filled() | drag.filled(), stack, drag.path().getLast());
                    double cost = before + distance(from, this.layout.cell(drag.path().getFirst())) + drag.length()
                            + this.best(next).cost();
                    if (best == null || cost < best.cost()) {
                        best = new Step(cost, move(stack, drag), next);
                    }
                }
            }
        }
        this.steps.put(at, best);
        return best;
    }

    private static Move move(int stack, Drag drag) {
        List<Integer> targets = new ArrayList<>();
        int before = drag.path().getFirst();
        targets.add(before);
        for (int cell : drag.path().subList(1, drag.path().size())) {
            for (int covered : LEGS[before - 1][cell - 1].covered()) {
                if ((drag.filled() & 1 << covered) != 0 && !targets.contains(covered + 1)) {
                    targets.add(covered + 1);
                }
            }
            before = cell;
        }
        return new Move(stack, List.copyOf(targets), drag.path());
    }

    /** The drags that can come next: each covers all it can reach, and is the shortest between its two ends. */
    private List<Drag> drags(int targets, int filled) {
        return this.drags.computeIfAbsent(targets << CELLS | filled, _ -> {
            List<Drag> found = new ArrayList<>();
            int open = targets | filled;
            List<Integer> seen = new ArrayList<>();
            for (int cell = 0; cell < CELLS; cell++) {
                if ((targets & 1 << cell) == 0) {
                    continue;
                }
                int reached = reachable(cell, open) & targets;
                if (!seen.contains(reached)) {
                    seen.add(reached);
                    for (int start = 0; start < CELLS; start++) {
                        if ((reached & 1 << start) != 0) {
                            this.shortest(start, reached, open, found);
                        }
                    }
                }
            }
            return found;
        });
    }

    /** Adds the shortest drag from {@code start} over every target to each slot it can end on. */
    private void shortest(int start, int targets, int open, List<Drag> found) {
        PriorityQueue<Place> queue = new PriorityQueue<>(Comparator.comparingDouble(Place::length));
        boolean[] done = new boolean[CELLS << CELLS];
        queue.add(new Place(start, 1 << start, 0.0D, null));
        while (!queue.isEmpty()) {
            Place place = queue.remove();
            int state = place.cell() << CELLS | place.covered();
            if (done[state]) {
                continue;
            }
            done[state] = true;
            if (place.covered() == targets) {
                List<Integer> path = new ArrayList<>();
                for (Place step = place; step != null; step = step.before()) {
                    path.add(step.cell() + 1);
                }
                Collections.reverse(path);
                found.add(new Drag(targets, List.copyOf(path), place.length()));
                continue;
            }
            for (int cell = 0; cell < CELLS; cell++) {
                Leg leg = LEGS[place.cell()][cell];
                if (leg != null && (leg.needed() & ~open) == 0) {
                    int covered = place.covered();
                    for (int middle : leg.covered()) {
                        covered |= 1 << middle & targets;
                    }
                    double length = distance(this.layout.cell(place.cell() + 1), this.layout.cell(cell + 1));
                    queue.add(new Place(cell, covered, place.length() + length + STOP_COST, place));
                }
            }
        }
    }

    /** The open slots that drags from {@code start} cover. */
    private static int reachable(int start, int open) {
        int stops = 1 << start;
        int covered = stops;
        for (int before = 0; before != stops; ) {
            before = stops;
            for (int from = 0; from < CELLS; from++) {
                for (int to = 0; to < CELLS; to++) {
                    Leg leg = LEGS[from][to];
                    if ((stops & 1 << from) != 0 && leg != null && (leg.needed() & ~open) == 0) {
                        stops |= 1 << to;
                        for (int cell : leg.covered()) {
                            covered |= 1 << cell;
                        }
                    }
                }
            }
        }
        return covered;
    }

    private static Leg[][] legs() {
        Leg[][] legs = new Leg[CELLS][CELLS];
        for (int from = 0; from < CELLS; from++) {
            for (int to = 0; to < CELLS; to++) {
                if (from != to) {
                    legs[from][to] = leg(from % WIDTH, from / WIDTH, to % WIDTH, to / WIDTH);
                }
            }
        }
        return legs;
    }

    private static Leg leg(int fromX, int fromY, int toX, int toY) {
        int across = Math.abs(toX - fromX);
        int down = Math.abs(toY - fromY);
        int to = cell(toX, toY);
        if (across % 2 == 0 && down % 2 == 0) {
            int middle = cell((fromX + toX) / 2, (fromY + toY) / 2);
            return new Leg(new int[] {middle, to}, 1 << middle | 1 << to);
        }
        int[] covered = {to};
        if (across == 2) {
            return new Leg(covered, 1 << cell(1, fromY) | 1 << cell(1, toY) | 1 << to);
        }
        if (down == 2) {
            return new Leg(covered, 1 << cell(fromX, 1) | 1 << cell(toX, 1) | 1 << to);
        }
        // A line to the next slot diagonally runs halfway through the corner of the two beside it. A straight line to
        // the next slot has no slot beside it: both cells are its own ends.
        return new Leg(covered, 1 << to | 1 << cell(fromX, toY) | 1 << cell(toX, fromY));
    }

    private static int cell(int x, int y) {
        return y * WIDTH + x;
    }

    private static double distance(Vec2 from, Vec2 to) {
        return Math.sqrt(from.distanceToSqr(to));
    }
}
