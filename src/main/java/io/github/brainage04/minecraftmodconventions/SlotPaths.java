package io.github.brainage04.minecraftmodconventions;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.PriorityQueue;

/**
 * Where a right-click drag can go in a 3 by 3 crafting grid. The cursor moves straight from slot to slot, diagonals
 * included, and may cross a slot that gets the item or already holds another one, but no slot that must stay empty.
 * Slots count from 0 here, and masks have slot 0 lowest.
 */
final class SlotPaths {
    static final int WIDTH = 3;
    static final int SLOTS = WIDTH * WIDTH;
    // Half of a slot's 16 pixels, in units of the 18 from one slot to the next.
    private static final double HALF_SLOT = 8.0D / 18.0D;
    private static final int SAMPLES = 72;
    // Between equally long paths, take the one with a point in every slot it crosses.
    private static final double SHORT_STEPS = 1.0E-3D;
    // And between the two directions, the one that starts at the first slot.
    private static final double FIRST_SLOT = 1.0E-6D;

    private SlotPaths() {
    }

    static int reachable(int start, int open) {
        int reached = 1 << start;
        for (int before = 0; before != reached; ) {
            before = reached;
            for (int from = 0; from < SLOTS; from++) {
                for (int to = 0; to < SLOTS; to++) {
                    if ((reached & 1 << from) != 0 && (open & 1 << to) != 0 && (crossed(from, to) & ~open) == 0) {
                        reached |= 1 << to;
                    }
                }
            }
        }
        return reached;
    }

    /** The shortest path over open slots through every target, from one target to another. */
    static List<Integer> shortest(int targets, int open) {
        record Step(int state, double cost) {
        }
        double[] costs = new double[SLOTS << SLOTS];
        int[] cameFrom = new int[SLOTS << SLOTS];
        Arrays.fill(costs, Double.POSITIVE_INFINITY);
        PriorityQueue<Step> queue = new PriorityQueue<>(Comparator.comparingDouble(Step::cost));
        for (int slot = 0; slot < SLOTS; slot++) {
            if ((targets & 1 << slot) != 0) {
                int state = slot << SLOTS | 1 << slot;
                costs[state] = FIRST_SLOT * slot;
                cameFrom[state] = -1;
                queue.add(new Step(state, costs[state]));
            }
        }
        while (!queue.isEmpty()) {
            Step step = queue.remove();
            if (step.cost() > costs[step.state()]) {
                continue;
            }
            int from = step.state() >> SLOTS;
            int visited = step.state() & (1 << SLOTS) - 1;
            if (visited == targets) {
                List<Integer> path = new ArrayList<>();
                for (int state = step.state(); state >= 0; state = cameFrom[state]) {
                    path.add(state >> SLOTS);
                }
                Collections.reverse(path);
                return path;
            }
            for (int to = 0; to < SLOTS; to++) {
                int between = crossed(from, to) & ~(1 << from | 1 << to);
                if (to == from || (open & 1 << to) == 0 || (between & (targets | ~open)) != 0) {
                    continue;
                }
                double distance = distance(from, to);
                double cost = step.cost() + distance + SHORT_STEPS * distance * distance;
                int state = to << SLOTS | visited | 1 << to & targets;
                if (cost < costs[state]) {
                    costs[state] = cost;
                    cameFrom[state] = step.state();
                    queue.add(new Step(state, cost));
                }
            }
        }
        throw new IllegalStateException("The grid slots do not connect");
    }

    /** The path's length, where the step to the next slot in a row is 1. */
    static double length(List<Integer> path) {
        double length = 0.0D;
        for (int index = 1; index < path.size(); index++) {
            length += distance(path.get(index - 1), path.get(index));
        }
        return length;
    }

    private static double distance(int from, int to) {
        return Math.hypot(to % WIDTH - from % WIDTH, to / WIDTH - from / WIDTH);
    }

    /** The slots a straight move enters, both ends included. */
    private static int crossed(int from, int to) {
        int crossed = 0;
        for (int sample = 0; sample <= SAMPLES; sample++) {
            double share = (double) sample / SAMPLES;
            double column = from % WIDTH + share * (to % WIDTH - from % WIDTH);
            double row = from / WIDTH + share * (to / WIDTH - from / WIDTH);
            int slot = (int) Math.round(row) * WIDTH + (int) Math.round(column);
            if (Math.abs(column - Math.round(column)) < HALF_SLOT && Math.abs(row - Math.round(row)) < HALF_SLOT) {
                crossed |= 1 << slot;
            }
        }
        return crossed;
    }
}
