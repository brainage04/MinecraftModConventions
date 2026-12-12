package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RuntimeChecks;
import net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromEntityPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerInputPacket;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ServerGamePacketListenerImpl.class)
abstract class ServerGamePacketListenerImplMixin {
    @Shadow
    public ServerPlayer player;

    private static final String ENSURE_ON_SERVER_THREAD =
            "Lnet/minecraft/network/protocol/PacketUtils;ensureRunningOnSameThread("
                    + "Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;"
                    + "Lnet/minecraft/server/level/ServerLevel;)V";

    @Inject(method = "handlePlayerInput", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void handlePlayerInput$record(ServerboundPlayerInputPacket packet, CallbackInfo callback) {
        RuntimeChecks.inputPacketArrived(player.getUUID(), RuntimeChecks.inputBitsOf(packet.input()));
    }

    @Inject(method = "handleSetCarriedItem", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void handleSetCarriedItem$record(ServerboundSetCarriedItemPacket packet, CallbackInfo callback) {
        RuntimeChecks.carriedItemPacketArrived(player.getUUID(), packet.getSlot());
    }

    @Inject(method = "handlePunch", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void handlePunch$record(ServerboundPunchPacket packet, CallbackInfo callback) {
        RuntimeChecks.punchPacketArrived(player.getUUID());
    }

    @Inject(method = "handleUseItem", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void handleUseItem$record(ServerboundUseItemPacket packet, CallbackInfo callback) {
        RuntimeChecks.usePacketArrived(player.getUUID());
    }

    @Inject(method = "handleUseItemOn", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void handleUseItemOn$record(ServerboundUseItemOnPacket packet, CallbackInfo callback) {
        RuntimeChecks.usePacketArrived(player.getUUID());
    }

    @Inject(method = "handleInteract", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void handleInteract$record(ServerboundInteractPacket packet, CallbackInfo callback) {
        RuntimeChecks.usePacketArrived(player.getUUID());
    }

    @Inject(method = "handlePickItemFromBlock", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void handlePickItemFromBlock$record(ServerboundPickItemFromBlockPacket packet, CallbackInfo callback) {
        RuntimeChecks.pickPacketArrived(player.getUUID());
    }

    @Inject(method = "handlePickItemFromEntity", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void handlePickItemFromEntity$record(ServerboundPickItemFromEntityPacket packet, CallbackInfo callback) {
        RuntimeChecks.pickPacketArrived(player.getUUID());
    }

    @Inject(method = "handlePlayerAction", at = @At(value = "INVOKE", target = ENSURE_ON_SERVER_THREAD, shift = At.Shift.AFTER))
    private void handlePlayerAction$record(ServerboundPlayerActionPacket packet, CallbackInfo callback) {
        switch (packet.getAction()) {
            case DROP_ITEM, DROP_ALL_ITEMS -> RuntimeChecks.dropPacketArrived(player.getUUID());
            case SWAP_ITEM_WITH_OFFHAND -> RuntimeChecks.swapPacketArrived(player.getUUID());
            case STAB -> RuntimeChecks.punchPacketArrived(player.getUUID());
            default -> { }
        }
    }
}
