package io.github.brainage04.fixture.mixin;

import io.github.brainage04.minecraftmodconventions.GameCaptureAudio;
import io.github.brainage04.minecraftmodconventions.PreCaptureAudioProbe;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = GameCaptureAudio.class, remap = false)
public abstract class PreCaptureAudioMixin {
    @Inject(method = "beforeSourceMutation", at = @At("HEAD"))
    private static void measurePreStartCatchupHead(CallbackInfo ci) {
        PreCaptureAudioProbe.beforeSourceMutationHead();
    }

    @Inject(method = "beforeSourceMutation", at = @At("RETURN"))
    private static void measurePreStartCatchupReturn(CallbackInfo ci) {
        PreCaptureAudioProbe.beforeSourceMutationReturn();
    }

    @Inject(method = "deviceOpened", at = @At("RETURN"))
    private static void startFiniteSound(CallbackInfo ci) {
        PreCaptureAudioProbe.opened();
    }

    @Inject(method = "startWriting", at = @At("HEAD"))
    private static void inspectBeforeCapture(CallbackInfo ci) {
        PreCaptureAudioProbe.starting();
    }

    @Inject(method = "startWriting", at = @At("RETURN"))
    private static void inspectCaptureActivation(CallbackInfo ci) {
        PreCaptureAudioProbe.activated();
    }

    @Inject(method = "renderFrame", at = @At("RETURN"))
    private static void inspectFirstCapturedFrame(CallbackInfo ci) {
        PreCaptureAudioProbe.rendered();
    }
}
