package io.github.brainage04.minecraftmodconventions;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

/**
 * How a person fills a crafting grid: which stack goes in first, and which slots one right-click drag covers. A drag
 * skips a slot that already holds another item, so an ingredient placed early lets a later drag cross it.
 */
final class CraftingPlan {
    static final int WIDTH = 3;
    private static final int CELLS = WIDTH * WIDTH;
    private static final int PRESS_COST = 1000;

    /**
     * One press of the right button with a stack from the inventory on the cursor.
     *
     * @param targets the grid slots, 1 to 9, that get one item
     * @param path the grid slots the cursor crosses, one step at a time, from the first target to the last
     */
    record Move(int stack, List<Integer> targets, List<Integer> path) {
        boolean drag() {
            return this.targets.size() > 1;
        }
    }

    private final int[] stackMasks;
    private final Integer[] costs;
    private final int[] choices;

    private CraftingPlan(int[] stackMasks) {
        this.stackMasks = stackMasks;
        this.costs = new Integer[1 << stackMasks.length];
        this.choices = new int[1 << stackMasks.length];
    }

    /** The moves that fill the grid in the fewest presses. {@code cells} holds each stack's grid slots, 1 to 9. */
    static List<Move> of(List<List<Integer>> cells) {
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
        CraftingPlan plan = new CraftingPlan(masks);
        plan.cost(0);
        List<Move> moves = new ArrayList<>();
        int placed = 0;
        while (placed != (1 << masks.length) - 1) {
            int stack = plan.choices[placed];
            moves.addAll(moves(stack, masks[stack], plan.filled(placed)));
            placed |= 1 << stack;
        }
        return List.copyOf(moves);
    }

    /** Whether a drag of one item can cover this slot and one of the others. Slots 1 to 9, masks with slot 1 lowest. */
    static boolean canDrag(int slot, int others, int filled) {
        return (reachable(Integer.numberOfTrailingZeros(bit(slot)), bit(slot) | others | filled) & others) != 0;
    }

    static int bit(int cell) {
        if (cell < 1 || cell > CELLS) {
            throw new IllegalArgumentException("Grid slot " + cell + " is not between 1 and " + CELLS);
        }
        return 1 << cell - 1;
    }

    private int filled(int placed) {
        int filled = 0;
        for (int stack = 0; stack < this.stackMasks.length; stack++) {
            if ((placed & 1 << stack) != 0) {
                filled |= this.stackMasks[stack];
            }
        }
        return filled;
    }

    private int cost(int placed) {
        if (this.costs[placed] != null) {
            return this.costs[placed];
        }
        int best = placed == (1 << this.stackMasks.length) - 1 ? 0 : Integer.MAX_VALUE;
        for (int stack = 0; stack < this.stackMasks.length; stack++) {
            if ((placed & 1 << stack) != 0) {
                continue;
            }
            int cost = this.cost(placed | 1 << stack);
            for (Move move : moves(stack, this.stackMasks[stack], this.filled(placed))) {
                cost += PRESS_COST + move.path().size();
            }
            if (cost < best) {
                best = cost;
                this.choices[placed] = stack;
            }
        }
        this.costs[placed] = best;
        return best;
    }

    private static List<Move> moves(int stack, int targets, int filled) {
        List<Move> moves = new ArrayList<>();
        int open = targets | filled;
        int left = targets;
        while (left != 0) {
            int reached = reachable(Integer.numberOfTrailingZeros(left), open) & left;
            List<Integer> path = shortestPath(reached, open);
            List<Integer> placed = new ArrayList<>();
            for (int cell : path) {
                if ((reached & 1 << cell) != 0 && !placed.contains(cell + 1)) {
                    placed.add(cell + 1);
                }
            }
            moves.add(new Move(stack, List.copyOf(placed), path.stream().map(cell -> cell + 1).toList()));
            left &= ~reached;
        }
        return moves;
    }

    private static int reachable(int start, int open) {
        int reached = 1 << start;
        for (int before = 0; before != reached; ) {
            before = reached;
            for (int cell = 0; cell < CELLS; cell++) {
                if ((reached & 1 << cell) != 0) {
                    reached |= neighbours(cell) & open;
                }
            }
        }
        return reached;
    }

    private static int neighbours(int cell) {
        int neighbours = 0;
        if (cell % WIDTH > 0) {
            neighbours |= 1 << cell - 1;
        }
        if (cell % WIDTH < WIDTH - 1) {
            neighbours |= 1 << cell + 1;
        }
        if (cell >= WIDTH) {
            neighbours |= 1 << cell - WIDTH;
        }
        if (cell < CELLS - WIDTH) {
            neighbours |= 1 << cell + WIDTH;
        }
        return neighbours;
    }

    /** The shortest walk over {@code open} cells, one neighbour at a time, that visits every target. */
    private static List<Integer> shortestPath(int targets, int open) {
        int[] cameFrom = new int[CELLS << CELLS];
        Arrays.fill(cameFrom, Integer.MIN_VALUE);
        Deque<Integer> queue = new ArrayDeque<>();
        for (int cell = 0; cell < CELLS; cell++) {
            if ((targets & 1 << cell) != 0) {
                int state = cell << CELLS | 1 << cell;
                cameFrom[state] = -1;
                queue.add(state);
            }
        }
        while (!queue.isEmpty()) {
            int state = queue.remove();
            int visited = state & (1 << CELLS) - 1;
            if (visited == targets) {
                List<Integer> path = new ArrayList<>();
                for (int step = state; step >= 0; step = cameFrom[step]) {
                    path.add(step >> CELLS);
                }
                Collections.reverse(path);
                return path;
            }
            int near = neighbours(state >> CELLS) & open;
            for (int cell = 0; cell < CELLS; cell++) {
                if ((near & 1 << cell) != 0) {
                    int next = cell << CELLS | visited | 1 << cell & targets;
                    if (cameFrom[next] == Integer.MIN_VALUE) {
                        cameFrom[next] = state;
                        queue.add(next);
                    }
                }
            }
        }
        throw new IllegalStateException("The grid slots do not connect");
    }
}
