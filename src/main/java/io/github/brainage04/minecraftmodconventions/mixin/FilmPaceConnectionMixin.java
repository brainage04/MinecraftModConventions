package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.FilmPace;
import io.netty.channel.Channel;
import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Connection.class)
abstract class FilmPaceConnectionMixin {
    @Shadow @Final private PacketFlow receiving;
    @Shadow private Channel channel;

    @Inject(method = "sendPacket", at = @At("HEAD"))
    private void sendPacket$sent(final CallbackInfo callback) {
        // A test player on the server has no client that would receive its packets.
        if (!(this.channel instanceof EmbeddedChannel)) {
            FilmPace.sent(this.receiving == PacketFlow.SERVERBOUND);
        }
    }

    @Inject(
            method =
                    "channelRead0(Lio/netty/channel/ChannelHandlerContext;Lnet/minecraft/network/protocol/Packet;)V",
            at = @At("RETURN"))
    private void channelRead0$received(final CallbackInfo callback) {
        if (!(this.channel instanceof EmbeddedChannel)) {
            FilmPace.received(this.receiving == PacketFlow.CLIENTBOUND);
        }
    }
}
