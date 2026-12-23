package io.github.brainage04.minecraftmodconventions.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.brainage04.minecraftmodconventions.ClientGameTestSpeed;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(Minecraft.class)
abstract class FastTestMinecraftMixin {
    @ModifyArg(
            method = "runTick",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/DeltaTracker$Timer;advanceGameTime(J)I"),
            index = 0)
    private long runTick$advanceGameTime(final long realMillis) {
        return ClientGameTestSpeed.startFrame(realMillis);
    }

    @ModifyExpressionValue(
            method = "renderFrame",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lcom/mojang/blaze3d/platform/FramerateLimitTracker;getFramerateLimit()I"))
    private int renderFrame$getFramerateLimit(final int limit) {
        return ClientGameTestSpeed.framerateLimit(limit);
    }

    @WrapOperation(
            method = "renderFrame",
            at =
                    @At(
                            value = "INVOKE",
                            target = "Lnet/minecraft/client/renderer/GameRenderer;render()V"))
    private void renderFrame$render(final GameRenderer renderer, final Operation<Void> render) {
        ClientGameTestSpeed.gameLoopFrame(true);
        try {
            render.call(renderer);
        } finally {
            ClientGameTestSpeed.gameLoopFrame(false);
        }
    }
}
