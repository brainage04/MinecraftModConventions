package io.github.brainage04.minecraftmodconventions;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.DyeColor;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.ChestBlock;
import net.minecraft.world.level.block.FurnaceBlock;
import net.minecraft.world.level.block.LanternBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BedPart;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;

/** A small camp in front of a player, for a picture of a bed, a home or a base. */
public final class GalleryCamp {
    private static final int FLOOR_RADIUS = 4;
    private static final int HEADROOM = 4;

    private GalleryCamp() {
    }

    /**
     * Builds the camp where the view stands and returns the pillow. The bed lies across the view, so a player who
     * respawns at it stands at the view and looks the way it looks (AbstractBedBlock.findStandUpPosition).
     */
    public static BlockPos build(ServerLevel level, GalleryView view, DyeColor bed) {
        BlockPos feet = BlockPos.containing(view.position());
        Direction ahead = Direction.fromYRot(view.yaw());
        Direction right = ahead.getClockWise();
        BlockPos pillow = feet.relative(ahead);
        level.getChunkAt(feet);
        levelGround(level, pillow.relative(ahead), level.getBlockState(feet.below()));

        Direction towardsPillow = ahead.getOpposite().getCounterClockWise();
        BlockState bedState = Blocks.BED.pick(bed).defaultBlockState().setValue(BedBlock.FACING, towardsPillow);
        set(level, pillow.relative(towardsPillow.getOpposite()), bedState.setValue(BedBlock.PART, BedPart.FOOT));
        set(level, pillow, bedState.setValue(BedBlock.PART, BedPart.HEAD));

        BlockPos back = pillow.relative(ahead, 3);
        set(level, back.relative(right, -2), Blocks.CHEST.defaultBlockState()
                .setValue(ChestBlock.FACING, ahead.getOpposite()));
        set(level, back.relative(right, -1), Blocks.CRAFTING_TABLE.defaultBlockState());
        set(level, back.relative(right, -1).above(), Blocks.LANTERN.defaultBlockState()
                .setValue(LanternBlock.HANGING, false));
        set(level, back, Blocks.FURNACE.defaultBlockState()
                .setValue(FurnaceBlock.FACING, ahead.getOpposite())
                .setValue(FurnaceBlock.LIT, true));
        set(level, pillow.relative(ahead, 2).relative(right, 3), Blocks.CAMPFIRE.defaultBlockState());
        return pillow;
    }

    /** Replaces the ground and clears the air of a square around the middle, up to 4 blocks away. */
    public static void levelGround(ServerLevel level, BlockPos middle, BlockState ground) {
        boolean snowy = ground.getValueOrElse(BlockStateProperties.SNOWY, false);
        BlockState floor = snowy ? Blocks.SNOW_BLOCK.defaultBlockState() : ground;
        for (BlockPos pos : BlockPos.betweenClosed(
                middle.offset(-FLOOR_RADIUS, -1, -FLOOR_RADIUS),
                middle.offset(FLOOR_RADIUS, HEADROOM, FLOOR_RADIUS))) {
            if (pos.getY() < middle.getY()) {
                set(level, pos, floor);
            } else {
                set(level, pos, Blocks.AIR.defaultBlockState());
            }
        }
    }

    private static void set(ServerLevel level, BlockPos pos, BlockState state) {
        level.setBlock(pos, state, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
    }
}
