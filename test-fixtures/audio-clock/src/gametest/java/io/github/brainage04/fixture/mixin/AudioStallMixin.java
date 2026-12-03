package io.github.brainage04.fixture.mixin;

import io.github.brainage04.fixture.AudioStall;
import io.github.brainage04.minecraftmodconventions.GameCapture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GameCapture.class, remap = false)
public abstract class AudioStallMixin {
    @Inject(method = "beforePresent", at = @At("HEAD"))
    private static void stallGameRender(CallbackInfo ci) {
        AudioStall.beforeRender();
    }
}
