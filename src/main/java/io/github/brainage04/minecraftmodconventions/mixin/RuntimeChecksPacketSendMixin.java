package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RuntimeChecks;
import net.minecraft.client.multiplayer.ClientCommonPacketListenerImpl;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Counts the use requests the client sends: {@code MultiPlayerGameMode.useItemOn}, {@code useItem} and
 * {@code interact} each send one through {@code ClientCommonPacketListenerImpl.send}
 * ({@code MultiPlayerGameMode.java:292} for the two that predict, {@code :454}). {@code Minecraft.startUseItem} can call more than one of
 * them for a click (once for each hand), and the server raises one Fabric use callback for each request it handles.
 */
@Mixin(ClientCommonPacketListenerImpl.class)
abstract class RuntimeChecksPacketSendMixin {
    @Inject(method = "send", at = @At("HEAD"))
    private void runtimeChecksUseRequest(Packet<?> packet, CallbackInfo callback) {
        if (packet instanceof ServerboundUseItemPacket || packet instanceof ServerboundUseItemOnPacket
                || packet instanceof ServerboundInteractPacket) {
            RuntimeChecks.useRequestSent();
        }
    }
}
