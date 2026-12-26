package io.github.brainage04.fixture;

import io.github.brainage04.minecraftmodconventions.ClientGameTestPackets;
import io.github.brainage04.minecraftmodconventions.ClientGameTestWaits;
import io.github.brainage04.minecraftmodconventions.mixin.ConnectionAccessor;
import io.netty.channel.EventLoop;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.network.protocol.game.ServerboundSetCarriedItemPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;

public final class PacketsTest implements FabricClientGameTest {
    private static final int LOAD_TICKS = 400;
    private static final int IDLE_TICKS = 5;
    private static final int WAIT_TICKS = 2;
    private static final int ANSWER_TICKS = 10;

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    @Override
    public void runTest(ClientGameTestContext context) {
        if (FastTest.isSelected()) {
            return;
        }
        try (var world = context.worldBuilder().create()) {
            ClientGameTestWaits.waitForWholeView(context, IDLE_TICKS, LOAD_TICKS);
            TestServerContext server = world.getServer();
            findsFaults(context, server, new Direction("client", ClientboundSetHeldSlotPacket.class, () -> server.runOnServer(running -> {
                ServerPlayer player = running.getPlayerList().getPlayers().getFirst();
                player.connection.send(new ClientboundSetHeldSlotPacket(selectNextSlot(player.getInventory())));
            })));
            findsFaults(context, server, new Direction("server", ServerboundSetCarriedItemPacket.class, () -> context.runOnClient(client ->
                    client.getConnection().send(new ServerboundSetCarriedItemPacket(selectNextSlot(client.player.getInventory()))))));

            PacketFaults.lost = ClientboundPingPacket.class;
            context.waitTick();
            PacketFaults.lost = null;

            LocalPlayer before = context.computeOnClient(client -> client.player);
            server.runOnServer(running -> ServerPlayNetworking.reconfigure(running.getPlayerList().getPlayers().getFirst()));
            context.waitFor(client -> client.player != null && client.player != before, LOAD_TICKS);
            context.waitTicks(ANSWER_TICKS);
            check(sidesAgree(context, server), "the connection did not come back from the configuration phase");
        }
    }

    private record Direction(String receiver, Class<?> packet, Runnable change) {
    }

    private static void findsFaults(ClientGameTestContext context, TestServerContext server, Direction direction) {
        PacketFaults.held = direction.packet();
        AtomicBoolean checked = new AtomicBoolean();
        PacketFaults.arrives = checked::get;
        ClientGameTestPackets.allowLatePackets(() -> change(context, direction));
        check(!sidesAgree(context, server), "the late packet was not late, so this test shows nothing");
        checked.set(true);

        Thread test = Thread.currentThread();
        AtomicBoolean tickWaited = new AtomicBoolean();
        PacketFaults.arrives = () -> {
            tickWaited.compareAndSet(false, PacketFaults.waitsForPackets(test));
            return tickWaited.get();
        };
        change(context, direction);
        check(tickWaited.get() && sidesAgree(context, server),
                "a tick started before the late packet to the " + direction.receiver() + " had arrived");
        PacketFaults.arrives = () -> true;

        PacketFaults.lost = direction.packet();
        change(context, direction);
        check(!sidesAgree(context, server), "waiting for packets hid that client and server disagree");
        PacketFaults.lost = null;

        AtomicBoolean works = new AtomicBoolean();
        PacketFaults.arrives = works::get;
        String failure = failureOf(() -> change(context, direction));
        works.set(true);
        // PacketFaults blocks the receiver's network thread, and the wait names the server first.
        String silent = sameNetworkThread(context, server) ? "server" : direction.receiver();
        check((PacketsTest.class.getName() + ": a packet to the " + silent + " did not arrive within 10 seconds").equals(failure),
                "a dead connection ended the wait with: " + failure);
        change(context, direction);
        check(sidesAgree(context, server), "the connection did not work again");
        PacketFaults.held = null;
    }

    private static void change(ClientGameTestContext context, Direction direction) {
        // The client answers a new slot with a packet of its own, which would set the server's slot again.
        context.waitTicks(ANSWER_TICKS);
        direction.change().run();
        context.waitTicks(WAIT_TICKS);
    }

    private static int selectNextSlot(Inventory inventory) {
        int slot = (inventory.getSelectedSlot() + 1) % Inventory.getSelectionSize();
        inventory.setSelectedSlot(slot);
        return slot;
    }

    private static boolean sidesAgree(ClientGameTestContext context, TestServerContext server) {
        int onServer = server.computeOnServer(
                running -> running.getPlayerList().getPlayers().getFirst().getInventory().getSelectedSlot());
        return context.computeOnClient(client -> client.player.getInventory().getSelectedSlot()) == onServer;
    }

    private static boolean sameNetworkThread(ClientGameTestContext context, TestServerContext server) {
        EventLoop ofServer = server.computeOnServer(running -> networkThread(running.getConnection().getConnections().getFirst()));
        return context.computeOnClient(client -> networkThread(client.getConnection().getConnection())) == ofServer;
    }

    private static EventLoop networkThread(Connection connection) {
        return ((ConnectionAccessor) connection).getChannel().eventLoop();
    }

    private static String failureOf(Runnable action) {
        try {
            action.run();
            return "no failure";
        } catch (AssertionError failure) {
            return failure.getMessage();
        }
    }
}
