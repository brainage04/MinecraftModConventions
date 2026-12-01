package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RuntimeChecks;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Reports what the client sends that the runtime rules plan around, through {@code ClientCommonPacketListenerImpl.send}:
 * the use requests ({@code MultiPlayerGameMode.useItemOn}, {@code useItem} and {@code interact}, sent at
 * {@code MultiPlayerGameMode.java:292} and {@code :454}), which one {@code Minecraft.startUseItem} call can send more
 * than one of (once for each hand), and the selected slot ({@code ensureHasSentCarriedItem},
 * {@code MultiPlayerGameMode.java:314}), which any of several actions or the game mode's own tick sends.
 */
@Mixin(ClientCommonPacketListenerImpl.class)
abstract class RuntimeChecksPacketSendMixin {
    @Inject(method = "send", at = @At("HEAD"))
    private void runtimeChecksUseRequest(Packet<?> packet, CallbackInfo callback) {
        if (packet instanceof ServerboundUseItemPacket || packet instanceof ServerboundUseItemOnPacket
                || packet instanceof ServerboundInteractPacket) {
            RuntimeChecks.useRequestSent();
        } else if (packet instanceof ServerboundSetCarriedItemPacket carriedItem) {
            RuntimeChecks.carriedItemSent(carriedItem.getSlot());
        }
    }
}
