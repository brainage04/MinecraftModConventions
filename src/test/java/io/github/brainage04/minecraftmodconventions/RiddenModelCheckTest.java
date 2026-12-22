package io.github.brainage04.minecraftmodconventions;

import static org.junit.jupiter.api.Assertions.assertEquals;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

final class RiddenModelCheckTest {
    private static final double TOLERANCE = 1.0E-6D;
    private static final Vec3 ON_THE_GROUND = new Vec3(0.5D, 64.0D, 0.5D);

    private final RiddenModelCheck check = new RiddenModelCheck();

    @BeforeAll
    static void bootstrap() {
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void theDeepestVertexUnderTheGroundCounts() {
        check.begin(new SandWithAWall(), ON_THE_GROUND);
        check.addVertex(0.0F, 0.5F, 0.0F);
        assertEquals(0.0D, check.deepest(), TOLERANCE);
        check.addVertex(0.0F, -0.25F, 0.0F);
        check.addVertex(0.0F, -0.125F, 0.0F);
        assertEquals(0.25D, check.deepest(), TOLERANCE);
    }

    @Test
    void anEntityThatSankItselfStillShowsTheGround() {
        check.begin(new SandWithAWall(), new Vec3(0.5D, 63.75D, 0.5D));
        check.addVertex(0.0F, 0.0F, 0.0F);
        assertEquals(0.25D, check.deepest(), TOLERANCE);
    }

    @Test
    void aWallBesideTheEntityIsNotGround() {
        check.begin(new SandWithAWall(), ON_THE_GROUND);
        check.addVertex(1.0F, 0.5F, 0.0F);
        assertEquals(0.0D, check.deepest(), TOLERANCE);
    }

    /** Sand below y 64 and a stone wall from x 1. */
    private static final class SandWithAWall implements BlockGetter {
        @Override
        public BlockState getBlockState(BlockPos pos) {
            if (pos.getY() < 64) {
                return Blocks.SAND.defaultBlockState();
            }
            return (pos.getX() >= 1 ? Blocks.STONE : Blocks.AIR).defaultBlockState();
        }

        @Override
        public FluidState getFluidState(BlockPos pos) {
            return getBlockState(pos).getFluidState();
        }

        @Override
        public BlockEntity getBlockEntity(BlockPos pos) {
            return null;
        }

        @Override
        public int getHeight() {
            return 384;
        }

        @Override
        public int getMinY() {
            return -64;
        }
    }
}
