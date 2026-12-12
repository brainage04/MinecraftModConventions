package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RuntimeChecks;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromBlockPacket;
import net.minecraft.network.protocol.game.ServerboundPickItemFromEntityPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerActionPacket;
import net.minecraft.network.protocol.game.ServerboundPunchPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientCommonPacketListenerImpl.class)
abstract class RuntimeChecksPacketSendMixin {
    @Inject(method = "send", at = @At("HEAD"))
    private void send$head(Packet<?> packet, CallbackInfo callback) {
        if (packet instanceof ServerboundUseItemPacket || packet instanceof ServerboundUseItemOnPacket
                || packet instanceof ServerboundInteractPacket) {
            RuntimeChecks.useRequestSent();
        } else if (packet instanceof ServerboundPunchPacket
                || packet instanceof ServerboundPlayerActionPacket action
                && action.getAction() == ServerboundPlayerActionPacket.Action.STAB) {
            RuntimeChecks.attackPacketSent();
        } else if (packet instanceof ServerboundPickItemFromBlockPacket
                || packet instanceof ServerboundPickItemFromEntityPacket) {
            RuntimeChecks.pickPacketSent();
        } else if (packet instanceof ServerboundSetCarriedItemPacket carriedItem) {
            RuntimeChecks.carriedItemSent(carriedItem.getSlot());
        }
    }
}
