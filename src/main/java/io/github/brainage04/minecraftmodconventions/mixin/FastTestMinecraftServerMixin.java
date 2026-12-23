package io.github.brainage04.minecraftmodconventions.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import io.github.brainage04.minecraftmodconventions.ClientGameTestSpeed;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(MinecraftServer.class)
abstract class FastTestMinecraftServerMixin {
    @ModifyExpressionValue(
            method = "runServer",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/server/ServerTickRateManager;nanosecondsPerTick()J"))
    private long runServer$nanosecondsPerTick(final long nanos) {
        return ClientGameTestSpeed.serverTickNanos(nanos);
    }
}
