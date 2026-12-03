package io.github.brainage04.fixture.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.brainage04.minecraftmodconventions.AudioExecutorFailureProbe;
import io.github.brainage04.minecraftmodconventions.GameCaptureAudio;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import java.nio.ByteBuffer;

@Mixin(value = GameCaptureAudio.class, remap = false)
public abstract class NativeRenderFailureMixin {
    @WrapOperation(method = "render", at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/openal/SOFTLoopback;alcRenderSamplesSOFT(JLjava/nio/ByteBuffer;I)V"))
    private static void render$failExternalNativeCall(final long device, final ByteBuffer buffer,
            final int samples, final Operation<Void> original) {
        AudioExecutorFailureProbe.beforeNativeRender();
        original.call(device, buffer, samples);
        AudioExecutorFailureProbe.afterNativeRender();
    }
}
