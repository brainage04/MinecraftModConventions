package io.github.brainage04.minecraftmodconventions.mixin;

import com.mojang.blaze3d.audio.Channel;
import io.github.brainage04.minecraftmodconventions.GameCaptureAudio;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Channel.class)
public abstract class RecordingSoundChannelMixin {
    @Redirect(method = {"play", "unpause"}, require = 2, at = @At(value = "INVOKE",
            target = "Lorg/lwjgl/openal/AL10;alSourcePlay(I)V"))
    private void recordingPlaySource(int source) {
        GameCaptureAudio.playSource(source);
    }
}
