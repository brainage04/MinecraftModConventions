package io.github.brainage04.minecraftmodconventions;

import java.util.Collection;
import java.util.List;
import java.util.Locale;

final class PlayerActionGeometry {
    static final double EPSILON = 1.0e-3D;
    static final double CREATIVE_BLOCK_REACH_BONUS = 0.5D;
    static final double CREATIVE_ENTITY_REACH_BONUS = 2.0D;
    static final List<String> CREATIVE_RANGE_MODIFIER_IDS =
            List.of("minecraft:creative_mode_block_range", "minecraft:creative_mode_entity_range");

    private PlayerActionGeometry() {
    }

    static double yawTo(double dx, double dz) {
        double yaw = Math.toDegrees(Math.atan2(dz, dx)) - 90.0D;
        if (yaw <= -180.0D) {
            return yaw + 360.0D;
        }
        if (yaw > 180.0D) {
            return yaw - 360.0D;
        }
        return yaw;
    }

    static double pitchTo(double dy, double dx, double dz) {
        return -Math.toDegrees(Math.atan2(dy, Math.sqrt(horizontalDistanceSqr(dx, dz))));
    }

    static double horizontalDistanceSqr(double dx, double dz) {
        return dx * dx + dz * dz;
    }

    static boolean withinReach(double distance, double reach) {
        return distance <= reach + EPSILON;
    }

    static String interactionRangeViolation(
            double blockReach,
            Collection<String> blockModifierIds,
            double entityReach,
            Collection<String> entityModifierIds,
            double vanillaBlockReach,
            double vanillaEntityReach,
            boolean creative
    ) {
        double expectedBlockReach = vanillaReach(vanillaBlockReach, CREATIVE_BLOCK_REACH_BONUS, creative);
        double expectedEntityReach = vanillaReach(vanillaEntityReach, CREATIVE_ENTITY_REACH_BONUS, creative);
        if (hasTestModifier(blockModifierIds, creative)) {
            return "The player's BLOCK_INTERACTION_RANGE attribute has a modifier, so the test changed it; "
                    + "client GameTests use vanilla reach (" + format(expectedBlockReach) + " blocks)";
        }
        if (blockReach > expectedBlockReach + EPSILON) {
            return "The player's BLOCK_INTERACTION_RANGE is " + format(blockReach) + " blocks, above vanilla's "
                    + format(expectedBlockReach) + "; a client GameTest may not reach further than a player";
        }
        if (hasTestModifier(entityModifierIds, creative)) {
            return "The player's ENTITY_INTERACTION_RANGE attribute has a modifier, so the test changed it; "
                    + "client GameTests use vanilla reach (" + format(expectedEntityReach) + " blocks)";
        }
        if (entityReach > expectedEntityReach + EPSILON) {
            return "The player's ENTITY_INTERACTION_RANGE is " + format(entityReach) + " blocks, above vanilla's "
                    + format(expectedEntityReach) + "; a client GameTest may not reach further than a player";
        }
        return null;
    }

    static double vanillaReach(double base, double creativeBonus, boolean creative) {
        return creative ? base + creativeBonus : base;
    }

    static boolean hasTestModifier(Collection<String> modifierIds, boolean creative) {
        return modifierIds.stream().anyMatch(id -> !creative || !CREATIVE_RANGE_MODIFIER_IDS.contains(id));
    }

    private static String format(double value) {
        return String.format(Locale.ROOT, "%.3f", value);
    }
}
