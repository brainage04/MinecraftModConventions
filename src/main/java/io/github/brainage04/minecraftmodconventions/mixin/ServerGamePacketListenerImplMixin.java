package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RuntimeChecks;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells the runtime rules when the server handles the packets Fabric API has no event for: the player's input
 * (movement, jump, sneak, sprint) and the selected slot. Each handler starts with
 * {@code PacketUtils.ensureRunningOnSameThread}, which throws on the network thread and returns on the server's main
 * thread ({@code ServerGamePacketListenerImpl.java:431} and {@code :1545} in 26.3), so injecting after it counts
 * each packet once, when the server acts on it. A client with no film runs the rules' hooks as no-ops.
 */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerImplMixin {
    private static final String ENSURE_ON_SERVER_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread("
                    + "Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;"
                    + "Lnet/minecraft/server/level/ServerLevel;)V";

    @Inject(method = "handlePlayerInput", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void runtimeChecksInputPacket(ServerboundPlayerInputPacket packet, CallbackInfo callback) {
        RuntimeChecks.inputPacketArrived();
    }

    @Inject(method = "handleSetCarriedItem", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void runtimeChecksCarriedItemPacket(ServerboundSetCarriedItemPacket packet, CallbackInfo callback) {
        RuntimeChecks.carriedItemPacketArrived();
    }
}
