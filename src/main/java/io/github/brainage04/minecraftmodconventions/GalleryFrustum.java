package io.github.brainage04.minecraftmodconventions;

import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;

public final class GalleryFrustum {
    private static final double FULL_CIRCLE_DEGREES = 360.0;
    private static final double HALF_CIRCLE_DEGREES = 180.0;

    private GalleryFrustum() {}

    public static double horizontalFovDegrees(double verticalFovDegrees, int width, int height) {
        double halfVertical = Math.toRadians(verticalFovDegrees) / 2.0;
        return Math.toDegrees(2.0 * Math.atan(Math.tan(halfVertical) * width / height));
    }

    public static List<ChunkPos> chunks(
            double cameraX,
            double cameraZ,
            float yawDegrees,
            double horizontalFovDegrees,
            double marginDegrees,
            int radiusChunks,
            int nearRadiusChunks
    ) {
        int cameraChunkX = SectionPos.blockToSectionCoord((int) Math.floor(cameraX));
        int cameraChunkZ = SectionPos.blockToSectionCoord((int) Math.floor(cameraZ));
        double halfAngle = Math.min(HALF_CIRCLE_DEGREES, horizontalFovDegrees / 2.0 + marginDegrees);
        double yawRadians = Math.toRadians(yawDegrees);
        double lookX = -Math.sin(yawRadians);
        double lookZ = Math.cos(yawRadians);
        double cosHalfAngle = Math.cos(Math.toRadians(halfAngle));
        List<ChunkPos> chunks = new ArrayList<>();
        for (int dx = -radiusChunks; dx <= radiusChunks; dx++) {
            for (int dz = -radiusChunks; dz <= radiusChunks; dz++) {
                double distance = Math.hypot(dx, dz);
                if (distance > radiusChunks) {
                    continue;
                }
                boolean near = distance <= nearRadiusChunks;
                boolean inWedge = halfAngle >= HALF_CIRCLE_DEGREES
                        || (dx * lookX + dz * lookZ) >= distance * cosHalfAngle;
                if (near || inWedge) {
                    chunks.add(new ChunkPos(cameraChunkX + dx, cameraChunkZ + dz));
                }
            }
        }
        return chunks;
    }
}
