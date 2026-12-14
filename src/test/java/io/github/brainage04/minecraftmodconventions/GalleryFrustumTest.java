package io.github.brainage04.minecraftmodconventions;

import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GalleryFrustumTest {
    private static final int RADIUS = GalleryPreset.VISIBLE_DISTANCE_CHUNKS;
    private static final double FULL_CIRCLE = 360.0;
    private static final double QUARTER_CIRCLE = 90.0;
    private static final double DISC_AREA = Math.PI * RADIUS * RADIUS;
    private static final double AREA_TOLERANCE = 0.02;

    @Test
    void theFullCircleIsTheDiscOfTheGalleryDistance() {
        List<ChunkPos> disc = GalleryFrustum.chunks(8.0, 8.0, 0.0F, FULL_CIRCLE, 0.0, RADIUS, 0);

        assertEquals(DISC_AREA, disc.size(), DISC_AREA * AREA_TOLERANCE);
        assertTrue(disc.contains(new ChunkPos(0, 0)));
    }

    @Test
    void aQuarterWedgeHoldsAQuarterOfTheDisc() {
        List<ChunkPos> wedge = GalleryFrustum.chunks(8.0, 8.0, 0.0F, QUARTER_CIRCLE, 0.0, RADIUS, 0);

        assertEquals(DISC_AREA / 4.0, wedge.size(), DISC_AREA / 4.0 * AREA_TOLERANCE);
    }

    @Test
    void theWedgeFollowsTheYawOfTheCamera() {
        assertTrue(GalleryFrustum.chunks(0.0, 0.0, 0.0F, QUARTER_CIRCLE, 0.0, RADIUS, 0).stream().allMatch(chunk -> chunk.z() >= 0));
        assertTrue(GalleryFrustum.chunks(0.0, 0.0, 90.0F, QUARTER_CIRCLE, 0.0, RADIUS, 0).stream().allMatch(chunk -> chunk.x() <= 0));
        assertTrue(GalleryFrustum.chunks(0.0, 0.0, 180.0F, QUARTER_CIRCLE, 0.0, RADIUS, 0).stream().allMatch(chunk -> chunk.z() <= 0));
        assertTrue(GalleryFrustum.chunks(0.0, 0.0, -90.0F, QUARTER_CIRCLE, 0.0, RADIUS, 0).stream().allMatch(chunk -> chunk.x() >= 0));
    }

    @Test
    void theNearDiscKeepsTheChunksBehindTheCameraForShadowsAndTurns() {
        List<ChunkPos> wedge = GalleryFrustum.chunks(0.0, 0.0, 0.0F, QUARTER_CIRCLE, 0.0, RADIUS, 12);

        assertTrue(wedge.contains(new ChunkPos(0, -12)));
        assertTrue(!wedge.contains(new ChunkPos(0, -13)));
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
}
