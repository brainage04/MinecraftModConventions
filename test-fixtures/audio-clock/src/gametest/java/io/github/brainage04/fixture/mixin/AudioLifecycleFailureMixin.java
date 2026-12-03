package io.github.brainage04.fixture.mixin;

import io.github.brainage04.minecraftmodconventions.AudioLifecycleFailureProbe;
import io.github.brainage04.minecraftmodconventions.GameCapture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GameCapture.class, remap = false)
public abstract class AudioLifecycleFailureMixin {
    @Inject(method = "beforePresent", at = @At("HEAD"))
    private static void beforePresent$failSoundLifecycle(final CallbackInfo ci) {
        AudioLifecycleFailureProbe.beforePresent();
    }
}
