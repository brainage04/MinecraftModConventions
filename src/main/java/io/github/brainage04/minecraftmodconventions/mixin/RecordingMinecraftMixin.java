package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.ClientGameTestRecordingSession;
import io.github.brainage04.minecraftmodconventions.ClientGameTestSpeed;
import io.github.brainage04.minecraftmodconventions.GameCapture;
import io.github.brainage04.minecraftmodconventions.RecordingEvents;
import io.github.brainage04.minecraftmodconventions.RecordingHooks;
import io.github.brainage04.minecraftmodconventions.RecordingPerformance;
import io.github.brainage04.minecraftmodconventions.RecordingView;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
public abstract class RecordingMinecraftMixin {
    @ModifyArg(
            method = "runTick",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/DeltaTracker$Timer;advanceGameTime(J)I"),
            index = 0)
    private long recordingGameTime(final long realMillis) {
        ClientGameTestSpeed.startFrame(realMillis);
        return GameCapture.advanceGameTime(realMillis);
    }

    @ModifyArg(
            method = "renderFrame",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/DeltaTracker$Timer;advanceRealTime(J)V"),
            index = 0)
    private long recordingAnimationTime(final long realMillis) {
        return GameCapture.gameTimeMillis(realMillis);
    }

    @Inject(
            method = "tick",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/multiplayer/ClientLevel;tick(Ljava/util/function/BooleanSupplier;)V"))
    private void recordingBeforeWorldTick(final CallbackInfo ci) {
        ClientGameTestRecordingSession.beforeWorldTick();
    }

    @Inject(method = "tick", at = @At("RETURN"))
    private void recordingClientTick(final CallbackInfo ci) {
        RecordingEvents.tick((Minecraft) (Object) this);
        RecordingView.tick((Minecraft) (Object) this);
    }

    @Inject(
            method = "tick",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/multiplayer/ClientLevel;tick(Ljava/util/function/BooleanSupplier;)V",
                            shift = At.Shift.AFTER))
    private void recordingAfterWorldTick(final CallbackInfo ci) {
        ClientGameTestRecordingSession.afterWorldTick();
    }

    @Inject(
            method = "renderFrame",
            at =
                    @At(
                            value = "INVOKE",
                            target = "Lcom/mojang/renderpearl/api/device/GpuSurface;present()V"))
    private void recordingBeforePresent(final CallbackInfo ci) {
        final Minecraft minecraft = (Minecraft) (Object) this;
        RecordingEvents.view(minecraft);
        GameCapture.beforePresent(minecraft.gameRenderer.mainRenderTarget());
        ClientGameTestRecordingSession.beforePresent(minecraft.level != null);
    }

    @Inject(
            method = "renderFrame",
            at =
                    @At(
                            value = "INVOKE",
                            target = "Lcom/mojang/renderpearl/api/device/GpuSurface;present()V",
                            shift = At.Shift.AFTER))
    private void recordingAfterPresent(final CallbackInfo ci) {
        ClientGameTestRecordingSession.afterPresent(((Minecraft) (Object) this).level != null);
    }

    @Inject(
            method = {
                "clearClientLevel",
                "disconnect(Lnet/minecraft/client/gui/screens/Screen;ZZ)V"
            },
            at =
                    @At(
                            value = "FIELD",
                            target =
                                    "Lnet/minecraft/client/Minecraft;level:Lnet/minecraft/client/multiplayer/ClientLevel;",
                            opcode = 181,
                            shift = At.Shift.AFTER))
    private void recordingWorldCleared(final CallbackInfo ci) {
        if (((Minecraft) (Object) this).level == null) {
            ClientGameTestRecordingSession.worldCleared();
            RecordingView.clearClip();
            RecordingHooks.worldCleared();
            RecordingPerformance.forgetServer();
        }
    }
}
