package io.github.brainage04.fixture.mixin;

import io.github.brainage04.fixture.AudioStall;
import io.github.brainage04.minecraftmodconventions.GameCaptureAudio;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GameCaptureAudio.class, remap = false)
public abstract class AudioStallMixin {
    @Inject(method = "render", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/openal/SOFTLoopback;alcRenderSamplesSOFT(JLjava/nio/ByteBuffer;I)V"))
    private static void stallLoopback(CallbackInfo ci) {
        AudioStall.beforeRender();
    }
}
