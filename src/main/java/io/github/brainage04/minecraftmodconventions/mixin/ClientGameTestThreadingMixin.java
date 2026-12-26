package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.ClientGameTestPackets;
import net.fabricmc.fabric.impl.client.gametest.threading.ThreadingImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ThreadingImpl.class)
abstract class ClientGameTestThreadingMixin {
    @Inject(method = "runTick", at = @At("HEAD"))
    private static void runTick$packetsArrived(final CallbackInfo callback) {
        ClientGameTestPackets.awaitArrival(ThreadingImpl.unsafeClientInstance);
    }
}
