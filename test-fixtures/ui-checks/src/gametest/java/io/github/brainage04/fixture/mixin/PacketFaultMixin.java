package io.github.brainage04.fixture.mixin;

import io.github.brainage04.fixture.PacketFaults;
import io.netty.channel.ChannelFutureListener;
import io.netty.channel.ChannelHandlerContext;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
abstract class PacketFaultMixin {
    @Inject(method = "sendPacket", at = @At("HEAD"), cancellable = true)
    private void sendPacket$lose(
            Packet<?> packet, ChannelFutureListener listener, boolean flush, CallbackInfo callback) {
        if (PacketFaults.loses(packet)) {
            callback.cancel();
        }
    }

    @Inject(
            method = "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V",
            at = @At("HEAD"))
    private void channelRead0$hold(ChannelHandlerContext context, Packet<?> packet, CallbackInfo callback) {
        PacketFaults.hold(packet);
    }
}
