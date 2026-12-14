package io.github.brainage04.minecraftmodconventions;

import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayList;
import java.util.List;

public final class GalleryFrustum {
    private static final double HALF_CIRCLE_DEGREES = 180.0;
    private static final double FULL_CIRCLE_RADIANS = 2.0 * Math.PI;
    private static final int CHUNK_BLOCKS = SectionPos.SECTION_SIZE;

    private GalleryFrustum() {}

    public static double horizontalFovDegrees(double verticalFovDegrees, int width, int height) {
        double halfVertical = Math.toRadians(verticalFovDegrees) / 2.0;
        return Math.toDegrees(2.0 * Math.atan(Math.tan(halfVertical) * width / height));
    }

    /**
     * The chunks within radiusChunks of the camera's chunk whose footprint touches the wedge of horizontalFovDegrees
     * plus marginDegrees on each side, measured from the camera's exact position, and every chunk within
     * nearRadiusChunks.
     */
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
        double halfAngleRadians = Math.toRadians(halfAngle);
        double yawRadians = Math.toRadians(yawDegrees);
        double lookX = -Math.sin(yawRadians);
        double lookZ = Math.cos(yawRadians);
        List<ChunkPos> chunks = new ArrayList<>();
        for (int dx = -radiusChunks; dx <= radiusChunks; dx++) {
            for (int dz = -radiusChunks; dz <= radiusChunks; dz++) {
                double distance = Math.hypot(dx, dz);
                if (distance > radiusChunks) {
                    continue;
                }
                boolean near = distance <= nearRadiusChunks;
                if (near || halfAngle >= HALF_CIRCLE_DEGREES
                        || touchesWedge(cameraX, cameraZ, lookX, lookZ, halfAngleRadians,
                                (cameraChunkX + dx) * CHUNK_BLOCKS, (cameraChunkZ + dz) * CHUNK_BLOCKS)) {
                    chunks.add(new ChunkPos(cameraChunkX + dx, cameraChunkZ + dz));
                }
            }
        }
        return chunks;
    }

    private static boolean touchesWedge(
            double cameraX, double cameraZ, double lookX, double lookZ, double halfAngleRadians,
            int minX, int minZ
    ) {
        int maxX = minX + CHUNK_BLOCKS;
        int maxZ = minZ + CHUNK_BLOCKS;
        if (cameraX >= minX && cameraX <= maxX && cameraZ >= minZ && cameraZ <= maxZ) {
            return true;
        }
        double centreAngle = angleFromLook(
                lookX, lookZ, (minX + maxX) / 2.0 - cameraX, (minZ + maxZ) / 2.0 - cameraZ);
        double lowest = 0.0;
        double highest = 0.0;
        for (int corner = 0; corner < 4; corner++) {
            double cornerAngle = angleFromLook(
                    lookX, lookZ, (corner % 2 == 0 ? minX : maxX) - cameraX, (corner < 2 ? minZ : maxZ) - cameraZ);
            double offset = Math.IEEEremainder(cornerAngle - centreAngle, FULL_CIRCLE_RADIANS);
            lowest = Math.min(lowest, offset);
            highest = Math.max(highest, offset);
        }
        lowest += centreAngle;
        highest += centreAngle;
        for (int turn = -1; turn <= 1; turn++) {
            double shift = turn * FULL_CIRCLE_RADIANS;
            if (highest >= shift - halfAngleRadians && lowest <= shift + halfAngleRadians) {
                return true;
            }
        }
        return false;
    }

    private static double angleFromLook(double lookX, double lookZ, double offsetX, double offsetZ) {
        return Math.atan2(lookX * offsetZ - lookZ * offsetX, lookX * offsetX + lookZ * offsetZ);
    }
}
