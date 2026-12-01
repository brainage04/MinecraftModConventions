package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RuntimeChecks;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Marks each {@code Minecraft.startUseItem} call, the game's handling of one use click, so the use requests it
 * sends ({@code RuntimeChecksPacketSendMixin}) are counted as one group. A client with no film runs the hooks as
 * no-ops.
 */
@Mixin(Minecraft.class)
abstract class RuntimeChecksMinecraftMixin {
    @Inject(method = "startUseItem", at = @At("HEAD"))
    private void runtimeChecksUseClickStarted(CallbackInfo callback) {
        RuntimeChecks.useClickStarted();
    }

    @Inject(method = "startUseItem", at = @At("RETURN"))
    private void runtimeChecksUseClickEnded(CallbackInfo callback) {
        RuntimeChecks.useClickEnded();
    }
}
