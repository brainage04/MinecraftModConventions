package io.github.brainage04.minecraftmodconventions;

import net.minecraft.SharedConstants;
import net.minecraft.world.phys.Vec2;

import java.util.ArrayList;
import java.util.List;

/**
 * One move of the cursor, in GUI pixels: straight from stop to stop, with its corners rounded, and at rest at both ends.
 * It gains speed no faster than the picture does when the camera turns ({@link CameraTurn}), so both look as smooth.
 */
final class CursorPath {
    private static final int FRAMES_PER_TICK = ShowcaseStandard.SHOWCASE_FPS / SharedConstants.TICKS_PER_SECOND;
    /** What a camera turn adds to the picture's speed in a tick, in GUI pixels a tick, at the film's field of view. */
    private static final double GAINED_PER_TICK = CameraTurn.GAINED_DEGREES_PER_TICK
            * ShowcaseStandard.SHOWCASE_HEIGHT / ShowcaseStandard.DEFAULT_FOV / ShowcaseStandard.SHOWCASE_GUI_SCALE;
    /** The most a frame's step may differ from the one before it, in GUI pixels. */
    static final double MOST_CHANGE = GAINED_PER_TICK / (FRAMES_PER_TICK * FRAMES_PER_TICK);
    /** The same as a share of the longest step, a little below R14's limits (scripts/film_checks.py). */
    static final double MOST_SHARE = 0.19D;
    static final double UNSEEN_CHANGE = 1.9D / ShowcaseStandard.SHOWCASE_GUI_SCALE;
    /** A glide also keeps two clicks apart by {@link ClientGameTestPlayerActions#RELEASED_GAP_TICKS}. */
    private static final int FEWEST_TICKS = 3;
    /** Video frames fall anywhere between ticks, and a stop looks hardest when no frame lands on its tick. */
    private static final int FRAME_OFFSETS = 10;
    /** How far from a stop its corner begins: less than half a slot, so a drag turns inside the slot it stops in. */
    private static final float CORNER = 7.0F;
    private static final int CORNER_PIECES = 16;

    private final List<Vec2> points = new ArrayList<>();
    private final float[] reached;
    private final int ticks;

    private CursorPath(List<Vec2> stops) {
        for (int stop = 0; stop < stops.size(); stop++) {
            if (stop == 0 || stop == stops.size() - 1) {
                this.points.add(stops.get(stop));
            } else {
                this.addCorner(stops.get(stop - 1), stops.get(stop), stops.get(stop + 1));
            }
        }
        this.reached = new float[this.points.size()];
        for (int point = 1; point < this.reached.length; point++) {
            this.reached[point] = this.reached[point - 1]
                    + distance(this.points.get(point - 1), this.points.get(point));
        }
        int fewest = FEWEST_TICKS;
        while (!this.isSmooth(fewest)) {
            fewest++;
        }
        this.ticks = fewest;
    }

    /** The move through {@code stops} in the fewest ticks that looks smooth. */
    static CursorPath through(List<Vec2> stops) {
        if (stops.size() < 2) {
            throw new IllegalArgumentException("A cursor move needs two stops: " + stops);
        }
        return new CursorPath(stops);
    }

    int ticks() {
        return this.ticks;
    }

    /** The place after {@code share} of the move's time. */
    Vec2 at(float share) {
        float along = CameraTurn.ease(share) * this.reached[this.reached.length - 1];
        int next = 1;
        while (next < this.reached.length - 1 && this.reached[next] < along) {
            next++;
        }
        float piece = this.reached[next] - this.reached[next - 1];
        return between(this.points.get(next - 1), this.points.get(next),
                piece == 0.0F ? 1.0F : (along - this.reached[next - 1]) / piece);
    }

    private void addCorner(Vec2 before, Vec2 stop, Vec2 after) {
        Vec2 start = between(stop, before, Math.min(0.5F, CORNER / distance(stop, before)));
        Vec2 end = between(stop, after, Math.min(0.5F, CORNER / distance(stop, after)));
        for (int piece = 0; piece <= CORNER_PIECES; piece++) {
            float share = (float) piece / CORNER_PIECES;
            this.points.add(between(between(start, stop, share), between(stop, end, share), share));
        }
    }

    /** Whether no frame's step differs too much from the step before it, in length or direction. */
    private boolean isSmooth(int moveTicks) {
        int frames = moveTicks * FRAMES_PER_TICK;
        for (int offset = 0; offset < FRAME_OFFSETS; offset++) {
            Vec2 last = this.at(0.0F);
            Vec2 lastStep = Vec2.ZERO;
            float longest = 0.0F;
            float change = 0.0F;
            for (int frame = 0; frame <= frames + 1; frame++) {
                Vec2 next = this.at(Math.min(1.0F, (frame + (float) offset / FRAME_OFFSETS) / frames));
                Vec2 step = next.add(last.negated());
                longest = Math.max(longest, step.length());
                change = Math.max(change, distance(lastStep, step));
                last = next;
                lastStep = step;
            }
            if (change > MOST_CHANGE || change > Math.max(UNSEEN_CHANGE, MOST_SHARE * longest)) {
                return false;
            }
        }
        return true;
    }

    private static Vec2 between(Vec2 from, Vec2 to, float share) {
        return from.scale(1.0F - share).add(to.scale(share));
    }

    private static float distance(Vec2 from, Vec2 to) {
        return (float) Math.sqrt(from.distanceToSqr(to));
    }
}
