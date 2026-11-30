package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RuntimeChecks;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells the runtime rules when the server handles the packets Fabric API has no event for: the player's input
 * (movement, jump, sneak, sprint) and the selected slot, plus the attack's punch and the drop,
 * swap and stab actions. Each handler starts with {@code PacketUtils.ensureRunningOnSameThread}, which throws on the
 * network thread and returns on the server's main thread ({@code ServerGamePacketListenerImpl.java:431}, {@code :1333},
 * {@code :1545} and {@code :1765} in 26.3), so injecting after it counts each packet once, when the server acts on
 * it. Every hook names the packet's player: only the filming player's packets count. A client with no film runs the rules' hooks as no-ops.
 */
@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerImplMixin {
    @Shadow
    public ServerPlayer player;

    private static final String ENSURE_ON_SERVER_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread("
                    + "Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;"
                    + "Lnet/minecraft/server/level/ServerLevel;)V";

    @Inject(method = "handlePlayerInput", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void runtimeChecksInputPacket(ServerboundPlayerInputPacket packet, CallbackInfo callback) {
        RuntimeChecks.inputPacketArrived(player.getUUID(), RuntimeChecks.inputBitsOf(packet.input()));
    }

    @Inject(method = "handleSetCarriedItem", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void runtimeChecksCarriedItemPacket(ServerboundSetCarriedItemPacket packet, CallbackInfo callback) {
        RuntimeChecks.carriedItemPacketArrived(player.getUUID(), packet.getSlot());
    }

    @Inject(method = "handlePunch", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void runtimeChecksPunchPacket(ServerboundPunchPacket packet, CallbackInfo callback) {
        RuntimeChecks.punchPacketArrived(player.getUUID());
    }

    @Inject(method = "handlePlayerAction", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void runtimeChecksPlayerActionPacket(ServerboundPlayerActionPacket packet, CallbackInfo callback) {
        switch (packet.getAction()) {
            case DROP_ITEM, DROP_ALL_ITEMS -> RuntimeChecks.dropPacketArrived(player.getUUID());
            case SWAP_ITEM_WITH_OFFHAND -> RuntimeChecks.swapPacketArrived(player.getUUID());
            case STAB -> RuntimeChecks.punchPacketArrived(player.getUUID());
            default -> { }
        }
    }
}
