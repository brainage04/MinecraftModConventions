package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RecordingView;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.SectionPos;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A section wholly below {@link RecordingView#clipBelow} is not compiled: it takes the empty mesh,
 * which tells the occlusion graph the section is compiled and see-through, so the graph walks on
 * through it. Both entry points of {@code LevelRenderer.compileSections} are covered.
 */
@Mixin(SectionRenderDispatcher.RenderSection.class)
abstract class RecordingRenderSectionMixin {
    @Shadow
    private volatile long sectionNode;

    @Shadow
    protected abstract SectionMesh setSectionMesh(SectionMesh mesh);

    @Inject(method = "compileAsync", at = @At("HEAD"), cancellable = true)
    private void recordingSkipAsync(final RenderSectionRegion region, final CallbackInfo ci) {
        this.recordingSkipClipped(ci);
    }

    @Inject(method = "compileSync", at = @At("HEAD"), cancellable = true)
    private void recordingSkipSync(final RenderSectionRegion region, final CallbackInfo ci) {
        this.recordingSkipClipped(ci);
    }

    private void recordingSkipClipped(final CallbackInfo ci) {
        if (RecordingView.clipsSection(SectionPos.y(this.sectionNode))) {
            this.setSectionMesh(CompiledSectionMesh.EMPTY);
            ci.cancel();
        }
    }
}
