package io.github.brainage04.minecraftmodconventions;

import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GalleryFrustumTest {
    private static final int RADIUS = GalleryPreset.VISIBLE_DISTANCE_CHUNKS;
    private static final double FULL_CIRCLE = 360.0;
    private static final double QUARTER_CIRCLE = 90.0;
    private static final double DISC_AREA = Math.PI * RADIUS * RADIUS;
    private static final double DISC_TOLERANCE = 0.02;
    private static final double EDGE_CHUNK_ALLOWANCE = 1.10;
    private static final int AHEAD = 10;

    @Test
    void theFullCircleIsTheDiscOfTheGalleryDistance() {
        List<ChunkPos> disc = GalleryFrustum.chunks(8.0, 8.0, 0.0F, FULL_CIRCLE, 0.0, RADIUS, 0);

        assertEquals(DISC_AREA, disc.size(), DISC_AREA * DISC_TOLERANCE);
        assertTrue(disc.contains(new ChunkPos(0, 0)));
    }

    @Test
    void aQuarterWedgeHoldsAQuarterOfTheDiscPlusTheChunksOnItsTwoEdges() {
        List<ChunkPos> wedge = GalleryFrustum.chunks(8.0, 8.0, 0.0F, QUARTER_CIRCLE, 0.0, RADIUS, 0);

        double quarter = DISC_AREA / 4.0;
        assertTrue(wedge.size() >= quarter * (1.0 - DISC_TOLERANCE), "wedge " + wedge.size());
        assertTrue(wedge.size() <= quarter * EDGE_CHUNK_ALLOWANCE, "wedge " + wedge.size());
    }

    @Test
    void theWedgeFollowsTheYawOfTheCamera() {
        assertAheadNotBehind(0.0F, new ChunkPos(0, AHEAD), new ChunkPos(0, -AHEAD));
        assertAheadNotBehind(90.0F, new ChunkPos(-AHEAD, 0), new ChunkPos(AHEAD, 0));
        assertAheadNotBehind(180.0F, new ChunkPos(0, -AHEAD), new ChunkPos(0, AHEAD));
        assertAheadNotBehind(-90.0F, new ChunkPos(AHEAD, 0), new ChunkPos(-AHEAD, 0));
    }

    @Test
    void aChunkTouchingTheEdgeOfTheViewFromAnOffCentreCameraIsKept() {
        // From (15, 1) the point (32, 25) in chunk (2, 1) is 17 blocks right of and 24 blocks ahead of the camera,
        // inside a 90 degree wedge, though the chunk's centre offset (2, 1) is outside it.
        List<ChunkPos> wedge = GalleryFrustum.chunks(15.0, 1.0, 0.0F, QUARTER_CIRCLE, 0.0, RADIUS, 0);

        assertTrue(wedge.contains(new ChunkPos(2, 1)));
        assertFalse(wedge.contains(new ChunkPos(AHEAD, 1)));
    }

    @Test
    void aChunkBesideTheCameraThatTheEdgeOfTheViewNeverReachesIsLeftOut() {
        List<ChunkPos> wedge = GalleryFrustum.chunks(8.0, 8.0, 0.0F, QUARTER_CIRCLE, 0.0, RADIUS, 0);

        assertFalse(wedge.contains(new ChunkPos(5, 0)));
        assertFalse(wedge.contains(new ChunkPos(-5, 0)));
    }

    @Test
    void theMarginWidensTheWedgeOnBothSides() {
        List<ChunkPos> narrow = GalleryFrustum.chunks(8.0, 8.0, 0.0F, QUARTER_CIRCLE, 0.0, RADIUS, 0);
        List<ChunkPos> wide = GalleryFrustum.chunks(8.0, 8.0, 0.0F, QUARTER_CIRCLE, 10.0, RADIUS, 0);

        assertTrue(wide.containsAll(narrow));
        assertTrue(wide.size() > narrow.size());
        assertTrue(wide.contains(new ChunkPos(AHEAD + 2, AHEAD)));
        assertFalse(narrow.contains(new ChunkPos(AHEAD + 2, AHEAD)));
    }

    @Test
    void theNearDiscKeepsTheChunksBehindTheCameraForShadowsAndTurns() {
        List<ChunkPos> wedge = GalleryFrustum.chunks(0.0, 0.0, 0.0F, QUARTER_CIRCLE, 0.0, RADIUS, 12);

        assertTrue(wedge.contains(new ChunkPos(0, -12)));
        assertFalse(wedge.contains(new ChunkPos(0, -13)));
    }

    @Test
    void theHorizontalFieldOfViewOfASeventyDegreeFilmAtSixteenByNineIsAboutOneHundredAndTwo() {
        assertEquals(102.45, GalleryFrustum.horizontalFovDegrees(GalleryPreset.FOV, 1920, 1080), 0.01);
    }

    @Test
    void aNegativeCameraCoordinateIsInTheChunkBelowZero() {
        List<ChunkPos> chunks = GalleryFrustum.chunks(-0.5, -16.5, 0.0F, FULL_CIRCLE, 0.0, 1, 0);

        assertTrue(chunks.contains(new ChunkPos(-1, -2)));
        assertTrue(chunks.contains(new ChunkPos(-1, -1)));
    }

    private static void assertAheadNotBehind(float yaw, ChunkPos ahead, ChunkPos behind) {
        List<ChunkPos> wedge = GalleryFrustum.chunks(0.5, 0.5, yaw, QUARTER_CIRCLE, 0.0, RADIUS, 0);

        assertTrue(wedge.contains(ahead), "ahead at yaw " + yaw);
        assertFalse(wedge.contains(behind), "behind at yaw " + yaw);
    }
}
