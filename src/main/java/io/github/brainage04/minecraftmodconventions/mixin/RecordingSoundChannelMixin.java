package io.github.brainage04.minecraftmodconventions.mixin;

import com.mojang.blaze3d.audio.Channel;
import io.github.brainage04.minecraftmodconventions.GameCaptureAudio;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Channel.class)
public abstract class RecordingSoundChannelMixin {
    @Inject(
            method = {
                "pause",
                "unpause",
                "stop",
                "setSelfPosition",
                "setPitch",
                "setLooping",
                "setVolume",
                "disableAttenuation",
                "linearAttenuation",
                "setRelative",
                "attachStaticBuffer",
                "attachBufferStream",
                "updateStream"
            },
            at = @At("HEAD"))
    private void recordingAdvanceBeforeSourceMutation(final CallbackInfo ci) {
        GameCaptureAudio.beforeSourceMutation();
    }

    @Redirect(
            method = {"play", "unpause"},
            require = 2,
            at = @At(value = "INVOKE", target = "Lorg/lwjgl/openal/AL10;alSourcePlay(I)V"))
    private void recordingPlaySource(final int source) {
        GameCaptureAudio.playSource(source);
    }
}
