package io.github.brainage04.fixture;

import io.github.brainage04.minecraftmodconventions.ClientGameTestPackets;
import io.github.brainage04.minecraftmodconventions.ClientGameTestWaits;
import java.util.concurrent.atomic.AtomicBoolean;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.fabricmc.fabric.api.client.gametest.v1.context.TestServerContext;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Inventory;

/** A tick waits for late packets, reports a connection that delivers none, and hides no difference between client and server. */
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

            AtomicBoolean checked = new AtomicBoolean();
            PacketFaults.arrives = checked::get;
            ClientGameTestPackets.allowLatePackets(() -> selectNextSlot(context, server));
            check(!sidesAgree(context, server), "the late packet was not late, so this test shows nothing");
            checked.set(true);

            Thread test = Thread.currentThread();
            AtomicBoolean tickWaited = new AtomicBoolean();
            PacketFaults.arrives = () -> {
                tickWaited.compareAndSet(false, PacketFaults.waitsForPackets(test));
                return tickWaited.get();
            };
            selectNextSlot(context, server);
            check(tickWaited.get() && sidesAgree(context, server), "a tick started before the late packet had arrived");
            PacketFaults.arrives = () -> true;

            PacketFaults.lost = ClientboundSetHeldSlotPacket.class;
            selectNextSlot(context, server);
            check(!sidesAgree(context, server), "waiting for packets hid that client and server disagree");

            PacketFaults.lost = ClientboundPingPacket.class;
            context.waitTick();
            PacketFaults.lost = null;

            AtomicBoolean works = new AtomicBoolean();
            PacketFaults.arrives = works::get;
            String failure = failureOf(() -> selectNextSlot(context, server));
            works.set(true);
            check((PacketsTest.class.getName() + ": a packet to the client did not arrive within 10 seconds").equals(failure),
                    "a dead connection ended the wait with: " + failure);
            selectNextSlot(context, server);
            check(sidesAgree(context, server), "the connection did not work again");
        }
    }

    private static void selectNextSlot(ClientGameTestContext context, TestServerContext server) {
        // The client answers a new slot with a packet of its own, which would set the server's slot again.
        context.waitTicks(ANSWER_TICKS);
        server.runOnServer(running -> {
            ServerPlayer player = running.getPlayerList().getPlayers().getFirst();
            int slot = (player.getInventory().getSelectedSlot() + 1) % Inventory.getSelectionSize();
            player.getInventory().setSelectedSlot(slot);
            player.connection.send(new ClientboundSetHeldSlotPacket(slot));
        });
        context.waitTicks(WAIT_TICKS);
    }

    private static boolean sidesAgree(ClientGameTestContext context, TestServerContext server) {
        int onServer = server.computeOnServer(
                running -> running.getPlayerList().getPlayers().getFirst().getInventory().getSelectedSlot());
        return context.computeOnClient(client -> client.player.getInventory().getSelectedSlot()) == onServer;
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
