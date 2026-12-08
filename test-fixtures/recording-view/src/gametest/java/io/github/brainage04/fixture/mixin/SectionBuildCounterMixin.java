package io.github.brainage04.fixture.mixin;

import io.github.brainage04.fixture.BuildCount;
import net.minecraft.client.renderer.chunk.RenderSectionRegion;
import net.minecraft.client.renderer.chunk.SectionRenderDispatcher;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SectionRenderDispatcher.RenderSection.class)
public abstract class SectionBuildCounterMixin {
    @Shadow
    private volatile long sectionNode;

    @Inject(method = "createCompileTask", at = @At("HEAD"))
    private void count(RenderSectionRegion region, CallbackInfoReturnable<?> cir) {
        BuildCount.created(this.sectionNode);
    }
}
