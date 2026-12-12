package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RuntimeChecks;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Minecraft.class)
abstract class RuntimeChecksMinecraftMixin {
    @Inject(method = "startUseItem", at = @At("HEAD"))
    private void startUseItem$head(CallbackInfo callback) {
        RuntimeChecks.useClickStarted();
    }

    @Inject(method = "startUseItem", at = @At("RETURN"))
    private void startUseItem$return(CallbackInfo callback) {
        RuntimeChecks.useClickEnded();
    }
}
