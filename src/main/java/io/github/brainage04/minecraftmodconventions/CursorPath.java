package io.github.brainage04.minecraftmodconventions;

import net.minecraft.world.phys.Vec2;

import java.util.List;

/**
 * One move of the cursor through {@code points}, in GUI pixels, that starts and ends at rest. The mouse follows it once
 * a tick and the drawn arrow on every frame, so both are always on the same curve.
 */
record CursorPath(List<Vec2> points, int ticks) {
    CursorPath {
        if (points.size() < 2 || ticks < 1) {
            throw new IllegalArgumentException("A cursor move needs two points and a tick: " + points + ", " + ticks);
        }
        points = List.copyOf(points);
    }

    /** The place after {@code share} of the move's time, on a Catmull-Rom curve through the points. */
    Vec2 at(float share) {
        float along = CameraTurn.ease(share) * (this.points.size() - 1);
        int from = Math.min((int) along, this.points.size() - 2);
        float t = along - from;
        Vec2 start = this.points.get(from);
        Vec2 end = this.points.get(from + 1);
        Vec2 before = from > 0 ? this.points.get(from - 1) : mirrored(start, end);
        Vec2 after = from + 2 < this.points.size() ? this.points.get(from + 2) : mirrored(end, start);
        return new Vec2(
                curve(before.x, start.x, end.x, after.x, t),
                curve(before.y, start.y, end.y, after.y, t));
    }

    private static Vec2 mirrored(Vec2 centre, Vec2 point) {
        return centre.scale(2.0F).add(point.negated());
    }

    private static float curve(float before, float start, float end, float after, float t) {
        float linear = end - before;
        float square = 2.0F * before - 5.0F * start + 4.0F * end - after;
        float cube = -before + 3.0F * start - 3.0F * end + after;
        return 0.5F * (2.0F * start + t * (linear + t * (square + t * cube)));
    }
}
