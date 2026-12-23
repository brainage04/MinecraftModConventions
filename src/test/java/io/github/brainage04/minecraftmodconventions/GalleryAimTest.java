package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;

final class GalleryAimTest {
    private static final Vec3 EYE = new Vec3(0.0D, 1.62D, 0.0D);
    private static final AABB PLAYER_AHEAD = new AABB(-0.3D, 0.0D, 9.7D, 0.3D, 1.8D, 10.3D);

    @Test
    void lookingAtAnyPartOfTheTargetIsLookingAtIt() {
        assertEquals(0.0D, off(new Vec3(0.0D, 0.0D, 1.0D)), 1.0E-3D);
        assertEquals(0.0D, off(new Vec3(0.0D, -1.5D, 10.0D)), 1.0E-3D);
        AABB closeBy = PLAYER_AHEAD.move(0.0D, 0.0D, -9.0D);
        assertEquals(0.0D, GalleryAim.degreesOff(EYE, new Vec3(0.0D, -1.62D, 0.71D), closeBy), 1.0E-3D);
    }

    @Test
    void lookingPastTheTargetIsMeasuredFromItsNearestEdge() {
        double quarterTurn = off(new Vec3(1.0D, 0.0D, 0.0D));
        assertTrue(quarterTurn > 80.0D && quarterTurn < 90.0D, "off by " + quarterTurn);
        assertTrue(off(new Vec3(-0.3D, 0.0D, 1.0D)) > GalleryAim.MOST_DEGREES_OFF);
    }

    @Test
    void lookingTheOtherWayIsFurthestOff() {
        assertEquals(180.0D, GalleryAim.degreesBetween(new Vec3(0.0D, 0.0D, 2.0D), new Vec3(0.0D, 0.0D, -5.0D)), 1.0E-3D);
    }

    private static double off(Vec3 look) {
        return GalleryAim.degreesOff(EYE, look, PLAYER_AHEAD);
    }
}
