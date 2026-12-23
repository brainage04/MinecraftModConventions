package io.github.brainage04.minecraftmodconventions.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import io.github.brainage04.minecraftmodconventions.FilmPace;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Minecraft.class)
abstract class FilmPaceMinecraftMixin {
    @ModifyExpressionValue(
            method = "runTick",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/DeltaTracker$Timer;advanceGameTime(J)I"))
    private int runTick$advanceGameTime(final int ticks) {
        if (ticks > 0) {
            FilmPace.clientTickDue();
        }
        return ticks;
    }

    @WrapWithCondition(
            method = "renderFrame",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/FramerateLimiter;limitDisplayFPS(I)V"))
    private boolean renderFrame$limitDisplayFPS(final int framerateLimit) {
        return !FilmPace.endFrame((Minecraft) (Object) this);
    }
}
