package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class GalleryViewTest {
    private static final double TOLERANCE = 1.0E-4D;
    // Mth.sin reads a table with 65536 steps to a turn.
    private static final double SINE_STEP_DEGREES = 360.0D / 65536.0D;

    @Test
    void offsetsFollowTheWayTheViewFaces() {
        assertPoint(new Vec3(-2.0D, 67.0D, 5.0D), new GalleryView(0.0D, 64.0D, 0.0D, 0.0F, 30.0F).at(5.0D, 2.0D, 3.0D));
        assertPoint(new Vec3(5.0D, 67.0D, 2.0D), new GalleryView(0.0D, 64.0D, 0.0D, -90.0F, 0.0F).at(5.0D, 2.0D, 3.0D));
    }

    @Test
    void turningTowardsAPointAheadOfAViewGivesItsYaw() {
        for (float yaw : new float[] {-90.0F, -45.0F, 0.0F, 45.0F, 90.0F}) {
            GalleryView view = new GalleryView(12.5D, 70.0D, -8.5D, yaw, 0.0F);
            assertEquals(yaw, GalleryView.yawTowards(view.position(), view.at(10.0D, 0.0D, 0.0D)), SINE_STEP_DEGREES);
        }
    }

    @Test
    void lookingDownIsAPositivePitch() {
        assertEquals(45.0F, GalleryView.pitchTowards(new Vec3(0.0D, 10.0D, 0.0D), new Vec3(10.0D, 0.0D, 0.0D)), TOLERANCE);
        assertEquals(-45.0F, GalleryView.pitchTowards(Vec3.ZERO, new Vec3(0.0D, 10.0D, 10.0D)), TOLERANCE);
    }

    private static void assertPoint(Vec3 expected, Vec3 actual) {
        assertEquals(0.0D, expected.distanceTo(actual), TOLERANCE, () -> expected + " but was " + actual);
    }
}
