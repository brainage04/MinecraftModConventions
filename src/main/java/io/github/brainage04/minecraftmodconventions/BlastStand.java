package io.github.brainage04.minecraftmodconventions;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.level.ServerExplosion;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.Vec3;

/**
 * A player who sets off a blast without a step: one block of obsidian under the feet, which no blast breaks, and one in
 * the way of the blast. Server thread only.
 *
 * <p>The game takes one point from everybody near a blast, also behind full cover
 * (ExplosionDamageCalculator.getEntityDamageAmount in 26.3). Blast Protection armor keeps that from showing.
 */
public record BlastStand(Vec3 position, int hearts) {
    /** Lays both blocks and fails unless the one at {@code shield} covers the whole player from the blast. */
    public static BlastStand behind(ServerPlayer player, BlockPos shield, Vec3 blast) {
        player.level().setBlockAndUpdate(player.blockPosition().below(), Blocks.OBSIDIAN.defaultBlockState());
        player.level().setBlockAndUpdate(shield, Blocks.OBSIDIAN.defaultBlockState());
        float exposed = ServerExplosion.getSeenPercent(blast, player);
        ClientGameTestScenes.require(exposed == 0.0F, "The obsidian at " + shield + " leaves " + exposed
                + " of the player open to a blast at " + blast + ". Move it closer to the blast");
        return new BlastStand(player.position(), shownHealth(player));
    }

    /** Fails unless the player still stands on the same spot with the same hearts on screen. */
    public void requireUnharmed(ServerPlayer player) {
        ClientGameTestScenes.require(player.position().equals(position) && shownHealth(player) == hearts,
                "The blast must neither move nor hurt the player, who stood at " + position + " with " + hearts
                        + " health and is at " + player.position() + " with " + player.getHealth());
    }

    /** As the health bar rounds it (Hud.extractPlayerHealth in 26.3). */
    private static int shownHealth(ServerPlayer player) {
        return Mth.ceil(player.getHealth());
    }
}
