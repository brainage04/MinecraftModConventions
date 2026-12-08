package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RecordingFog;
import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.renderer.fog.FogData;
import net.minecraft.client.renderer.fog.FogRenderer;
import net.minecraft.client.renderer.fog.environment.AtmosphericFogEnvironment;
import net.minecraft.client.renderer.fog.environment.FogEnvironment;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Hooks {@code FogRenderer.setupFog} (FogRenderer.java:159-180 in the 26.3 sources): the loop that
 * runs the first applicable {@link FogEnvironment} and then breaks, and the render-distance fog set
 * after it.
 */
@Mixin(FogRenderer.class)
abstract class RecordingFogRendererMixin {
    @Inject(method = "setupFog", at = @At("HEAD"))
    private void recordingForgetEnvironment(
            final Camera camera,
            final int renderDistance,
            final DeltaTracker deltaTracker,
            final float darkenWorldAmount,
            final ClientLevel level,
            final CallbackInfoReturnable<FogData> cir) {
        RecordingFog.environmentRan(false);
    }

    @Redirect(
            method = "setupFog",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/renderer/fog/environment/FogEnvironment;setupFog(Lnet/minecraft/client/renderer/fog/FogData;Lnet/minecraft/client/Camera;Lnet/minecraft/client/multiplayer/ClientLevel;FLnet/minecraft/client/DeltaTracker;)V"))
    private void recordingNoteEnvironment(
            final FogEnvironment environment,
            final FogData fog,
            final Camera camera,
            final ClientLevel level,
            final float renderDistance,
            final DeltaTracker deltaTracker) {
        environment.setupFog(fog, camera, level, renderDistance, deltaTracker);
        RecordingFog.environmentRan(environment instanceof AtmosphericFogEnvironment);
    }

    @Inject(method = "setupFog", at = @At("RETURN"))
    private void recordingRemoveAtmosphericFog(
            final Camera camera,
            final int renderDistance,
            final DeltaTracker deltaTracker,
            final float darkenWorldAmount,
            final ClientLevel level,
            final CallbackInfoReturnable<FogData> cir) {
        RecordingFog.apply(cir.getReturnValue());
    }
}
