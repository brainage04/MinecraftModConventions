package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.ClientGameTestRecordingSession;
import io.github.brainage04.minecraftmodconventions.GameCaptureAudio;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.SoundEngine;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(SoundEngine.class)
public abstract class RecordingSoundEngineMixin {
    @Inject(method = "play", at = @At("HEAD"))
    private void recordingNotePlayedSound(SoundInstance instance, CallbackInfoReturnable<SoundEngine.PlayResult> cir) {
        ClientGameTestRecordingSession.notePlayedSound(instance.getIdentifier().toString());
    }

    // Loopback devices are not enumerated, so shouldChangeDevice (SoundEngine.java:181-214) would reopen mid-take.
    @Inject(method = "shouldChangeDevice", at = @At("HEAD"), cancellable = true)
    private void recordingKeepLoopback(CallbackInfoReturnable<Boolean> cir) {
        if (GameCaptureAudio.isEnabled()) {
            cir.setReturnValue(false);
        }
    }
}
