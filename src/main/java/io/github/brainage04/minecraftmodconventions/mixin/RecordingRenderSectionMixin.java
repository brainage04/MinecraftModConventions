package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RecordingView;
import java.util.concurrent.atomic.AtomicReference;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import net.minecraft.core.SectionPos;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * A section wholly below {@link RecordingView#clipBelow} is not compiled: it takes the empty mesh,
 * which tells the occlusion graph the section is compiled and see-through, so the graph walks on
 * through it. Both entry points of {@code LevelRenderer.compileSections} are covered
 * (SectionRenderDispatcher.java:300-311 in the 26.3 sources). {@code reset()} first cancels a task
 * in flight and releases the old mesh's GPU allocations under the dispatcher's lock
 * (SectionRenderDispatcher.java:240-252), as a normal compile does.
 */
@Mixin(SectionRenderDispatcher.RenderSection.class)
abstract class RecordingRenderSectionMixin {
    @Shadow
    private volatile long sectionNode;

    @Shadow
    @Final
    public AtomicReference<SectionMesh> sectionMesh;

    @Shadow
    public abstract void reset();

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
            if (this.sectionMesh.get() != CompiledSectionMesh.EMPTY) {
                this.reset();
                this.setSectionMesh(CompiledSectionMesh.EMPTY);
            }
            ci.cancel();
        }
    }
}
