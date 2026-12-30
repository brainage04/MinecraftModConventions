package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.ClientGameTestPackets;
import io.github.brainage04.minecraftmodconventions.HiddenChanges;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
abstract class ClientGameTestConnectionMixin {
    @Inject(method = "send(Lnet/minecraft/network/protocol/Packet;Lio/netty/channel/ChannelFutureListener;Z)V",
            at = @At("HEAD"))
    private void send$visibleAction(Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo callback) {
        HiddenChanges.sending(packet);
    }

    @Inject(
            method =
                    "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V",
            at = @At("HEAD"),
            cancellable = true)
    private void channelRead0$marker(
            final ChannelHandlerContext context, final Packet<?> packet, final CallbackInfo callback) {
        if (ClientGameTestPackets.isMarker(packet)) {
            callback.cancel();
        }
    }
}
