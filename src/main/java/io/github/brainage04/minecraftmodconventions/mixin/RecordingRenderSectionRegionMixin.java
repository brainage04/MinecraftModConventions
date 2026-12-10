package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RecordingView;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import net.minecraft.world.level.material.Fluids;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The section compiler reads every block, fluid and block entity of a section and its neighbours
 * through this region, so a block below {@link RecordingView#clipBelow} reads as air there: it
 * gets no mesh, no block entity, and the faces next to it are drawn as faces next to air.
 */
@Mixin(RenderSectionRegion.class)
abstract class RecordingRenderSectionRegionMixin {
    @Inject(method = "getBlockState", at = @At("HEAD"), cancellable = true)
    private void recordingClipBlockState(
            final BlockPos pos, final CallbackInfoReturnable<BlockState> cir) {
        if (RecordingView.clips(pos.getY())) {
            cir.setReturnValue(Blocks.AIR.defaultBlockState());
        }
    }

    @Inject(method = "getFluidState", at = @At("HEAD"), cancellable = true)
    private void recordingClipFluidState(
            final BlockPos pos, final CallbackInfoReturnable<FluidState> cir) {
        if (RecordingView.clips(pos.getY())) {
            cir.setReturnValue(Fluids.EMPTY.defaultFluidState());
        }
    }

    @Inject(method = "getBlockEntity", at = @At("HEAD"), cancellable = true)
    private void recordingClipBlockEntity(
            final BlockPos pos, final CallbackInfoReturnable<BlockEntity> cir) {
        if (RecordingView.clips(pos.getY())) {
            cir.setReturnValue(null);
        }
    }
}
