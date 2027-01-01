package io.github.brainage04.minecraftmodconventions;

import com.mojang.authlib.GameProfile;
import com.mojang.datafixers.util.Pair;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelOutboundHandlerAdapter;
import io.netty.channel.ChannelPromise;
import io.netty.channel.embedded.EmbeddedChannel;
import io.netty.util.ReferenceCountUtil;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.network.protocol.common.ClientboundKeepAlivePacket;
import net.minecraft.network.protocol.common.ServerboundKeepAlivePacket;
import net.minecraft.network.protocol.game.ClientboundSetEquipmentPacket;
import net.minecraft.network.protocol.game.ServerboundPlayerLoadedPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ClientInformation;
import net.minecraft.server.level.ParticleStatus;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.ClientDebugInfo;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.player.ChatVisiblity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.player.PlayerModelPart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.GameType;

import java.util.Arrays;
import java.util.List;

/**
 * A second player on the server, with no client behind it. Call every method on the server thread.
 */
public final class GalleryBot implements AutoCloseable {
    private static final int VIEW_DISTANCE = 2;

    private final MinecraftServer server;
    private final ServerPlayer player;
    private final EmbeddedChannel channel;

    private GalleryBot(MinecraftServer server, ServerPlayer player, EmbeddedChannel channel) {
        this.server = server;
        this.player = player;
        this.channel = channel;
    }

    public static GalleryBot join(MinecraftServer server, GameProfile profile) {
        CommonListenerCookie cookie = new CommonListenerCookie(profile, 0, everySkinLayer(), false, new ClientDebugInfo());
        ServerPlayer player = new ServerPlayer(server, server.overworld(), profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        EmbeddedChannel channel = new EmbeddedChannel(new KeepAliveReply(server, player), connection);
        server.getPlayerList().placeNewPlayer(connection, player, cookie);
        player.connection.handleAcceptPlayerLoad(new ServerboundPlayerLoadedPacket());
        player.setGameMode(GameType.SURVIVAL);
        return new GalleryBot(server, player, channel);
    }

    public ServerPlayer player() {
        return player;
    }

    public void place(GalleryView view) {
        view.place(player);
    }

    /** Ticks the bot, which no connection does for it, and sends its equipment to the viewer at once. */
    public void sync() {
        player.doTick();
        List<Pair<EquipmentSlot, ItemStack>> equipment = Arrays.stream(EquipmentSlot.values())
                .map(slot -> Pair.of(slot, player.getItemBySlot(slot).copy()))
                .toList();
        player.level().getChunkSource().sendToTrackingPlayers(
                player, new ClientboundSetEquipmentPacket(player.getId(), equipment));
    }

    @Override
    public void close() {
        if (server.getPlayerList().getPlayer(player.getUUID()) == player) {
            server.getPlayerList().remove(player);
        }
        channel.finishAndReleaseAll();
    }

    // ClientInformation.createDefault() has no model part set, which hides every outer skin layer.
    private static ClientInformation everySkinLayer() {
        int layers = 0;
        for (PlayerModelPart part : PlayerModelPart.values()) {
            layers |= part.getMask();
        }
        return new ClientInformation("en_us", VIEW_DISTANCE, ChatVisiblity.FULL, true, layers,
                Player.DEFAULT_MAIN_HAND, false, true, ParticleStatus.ALL);
    }

    private static final class KeepAliveReply extends ChannelOutboundHandlerAdapter {
        private final MinecraftServer server;
        private final ServerPlayer player;

        private KeepAliveReply(MinecraftServer server, ServerPlayer player) {
            this.server = server;
            this.player = player;
        }

        @Override
        public void write(ChannelHandlerContext context, Object message, ChannelPromise promise) {
            if (message instanceof ClientboundKeepAlivePacket keepAlive) {
                server.execute(() -> player.connection.handleKeepAlive(
                        new ServerboundKeepAlivePacket(keepAlive.getId())));
            }
            ReferenceCountUtil.release(message);
            promise.setSuccess();
        }
    }
}
