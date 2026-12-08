package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RecordingView;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.chunk.RenderRegionCache;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.core.SectionPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * The region of a section wholly below the clip is only read by the compile that {@link
 * RecordingRenderSectionMixin} skips, so the copy of its 27 sections is skipped too.
 */
@Mixin(RenderRegionCache.class)
abstract class RecordingRenderRegionCacheMixin {
    @Inject(method = "createRegion", at = @At("HEAD"), cancellable = true)
    private void recordingSkipClippedRegion(
            final ClientLevel level,
            final long sectionNode,
            final CallbackInfoReturnable<RenderSectionRegion> cir) {
        if (RecordingView.clipsSection(SectionPos.y(sectionNode))) {
            cir.setReturnValue(null);
        }
    }
}
