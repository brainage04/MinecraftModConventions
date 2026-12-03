package io.github.brainage04.minecraftmodconventions.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.mojang.blaze3d.audio.SoundBuffer;
import io.github.brainage04.minecraftmodconventions.ClientGameTestRecordingSession;
import io.github.brainage04.minecraftmodconventions.GameCaptureAudio;
import java.util.concurrent.CompletableFuture;
import net.minecraft.client.resources.sounds.SoundInstance;
import net.minecraft.client.sounds.AudioStream;
import net.minecraft.client.sounds.SoundEngine;
import net.minecraft.client.sounds.SoundEngineExecutor;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Notes the sounds a traced recording plays, and keeps a recorded game on its loopback device. The
 * engine reopens its device when the system's device list changes and the current device is not in
 * it ({@code SoundEngine.shouldChangeDevice}, {@code SoundEngine.java:181-213} in the 26.3
 * sources), and a loopback device is not an enumerated output device, so any change (the recorder's
 * own sink appearing, for one) would restart the sound in the middle of a recording.
 */
@Mixin(SoundEngine.class)
public abstract class RecordingSoundEngineMixin {
    @Shadow @Final private SoundEngineExecutor executor;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void recordingSoundExecutor(final CallbackInfo ci) {
        GameCaptureAudio.setExecutor(this.executor);
    }

    @ModifyExpressionValue(
            method = "play",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/sounds/SoundBufferLibrary;getCompleteBuffer(Lnet/minecraft/resources/Identifier;)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<SoundBuffer> recordingLoadStaticSound(
            final CompletableFuture<SoundBuffer> sound) {
        if (GameCaptureAudio.isEnabled()) {
            sound.join();
        }
        return sound;
    }

    @ModifyExpressionValue(
            method = "play",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/sounds/SoundBufferLibrary;getStream(Lnet/minecraft/resources/Identifier;Z)Ljava/util/concurrent/CompletableFuture;"))
    private CompletableFuture<AudioStream> recordingLoadStreamingSound(
            final CompletableFuture<AudioStream> sound) {
        if (GameCaptureAudio.isEnabled()) {
            sound.join();
        }
        return sound;
    }

    @Inject(method = "play", at = @At("HEAD"))
    private void recordingNotePlayedSound(
            final SoundInstance instance,
            final CallbackInfoReturnable<SoundEngine.PlayResult> cir) {
        ClientGameTestRecordingSession.notePlayedSound(instance.getIdentifier().toString());
    }

    @Inject(method = "shouldChangeDevice", at = @At("HEAD"), cancellable = true)
    private void recordingKeepLoopback(final CallbackInfoReturnable<Boolean> cir) {
        if (GameCaptureAudio.isEnabled()) {
            cir.setReturnValue(false);
        }
    }
}
