package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.FilmChunks;
import net.minecraft.client.renderer.chunk.CompiledSectionMesh;
import net.minecraft.client.renderer.chunk.SectionMesh;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SectionRenderDispatcher.RenderSection.class)
abstract class FilmSectionMixin {
    @Shadow
    public abstract long getSectionNode();

    @Inject(method = "setSectionMesh", at = @At("RETURN"))
    private void firstBuild(SectionMesh mesh, CallbackInfoReturnable<SectionMesh> result) {
        if (result.getReturnValue() == CompiledSectionMesh.UNCOMPILED && mesh != CompiledSectionMesh.EMPTY) {
            FilmChunks.firstMesh(getSectionNode());
        }
    }
}
