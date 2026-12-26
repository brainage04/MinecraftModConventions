package io.github.brainage04.minecraftmodconventions;

import io.github.brainage04.minecraftmodconventions.mixin.ConnectionAccessor;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.impl.client.gametest.FabricClientGameTestRunner;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.common.ClientboundPingPacket;
import net.minecraft.network.protocol.common.ServerboundPongPacket;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.ServerGamePacketListenerImpl;

/**
 * Keeps a test's tick from starting while a packet of the last one is still on its way. Fabric gives the client and the
 * server one tick each per step but does not wait for the network, so on a busy machine a packet would arrive some ticks
 * later and a test that waits a fixed number of ticks would check too early. A film keeps its own pace, see {@link FilmPace}.
 *
 * <p>So no test sees a late packet by chance. One that looks for the faults of a slow connection runs its steps in
 * {@link #allowLatePackets}.
 */
public final class ClientGameTestPackets {
    /** Marks the end of the packets sent so far. */
    private static final int MARKER = 0x6D6D6374;

    private static final long LIMIT_SECONDS = 10L;
    private static final long CONNECTION_CHECK_MILLIS = 50L;

    private static final boolean ACTIVE =
            GameTestRecorderEnvironment.isEnabled() && !GameTestRecorderEnvironment.isFilm();

    private static final Semaphore SERVER_REACHED = new Semaphore(0);
    private static final Semaphore CLIENT_REACHED = new Semaphore(0);

    private static volatile boolean latePacketsAllowed;

    private ClientGameTestPackets() {}

    /** Runs {@code steps} as in a real game, where a tick does not wait for the packets before it. */
    public static void allowLatePackets(final Runnable steps) {
        final boolean before = latePacketsAllowed;
        latePacketsAllowed = true;
        try {
            steps.run();
        } finally {
            latePacketsAllowed = before;
        }
    }

    /** Called on the test thread while the client and the server stand still. */
    public static void awaitArrival(final Minecraft client) {
        final MinecraftServer server = FilmPace.runningServer();
        final ClientPacketListener listener = client == null ? null : client.getConnection();
        final LocalPlayer player = client == null ? null : client.player;
        if (!ACTIVE || latePacketsAllowed || server == null || listener == null || player == null) {
            return;
        }
        final Connection toServer = listener.getConnection();
        for (Connection toClient : server.getConnection().getConnections()) {
            if (toClient.getPacketListener() instanceof ServerGamePacketListenerImpl game
                    // False once the server asked for the configuration phase: the client then reads nothing until its next tick.
                    && game.isAcceptingMessages()
                    && game.player.getUUID().equals(player.getUUID())) {
                awaitArrival(toServer, toClient);
                return;
            }
        }
    }

    private static void awaitArrival(final Connection toServer, final Connection toClient) {
        SERVER_REACHED.drainPermits();
        CLIENT_REACHED.drainPermits();
        // Straight into the channel: a mod may cancel or count what goes through Connection.send.
        ((ConnectionAccessor) toServer).getChannel().writeAndFlush(new ServerboundPongPacket(MARKER));
        ((ConnectionAccessor) toClient).getChannel().writeAndFlush(new ClientboundPingPacket(MARKER));
        final long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(LIMIT_SECONDS);
        await(SERVER_REACHED, "server", deadline, toServer, toClient);
        await(CLIENT_REACHED, "client", deadline, toServer, toClient);
    }

    private static void await(
            final Semaphore reached,
            final String side,
            final long deadline,
            final Connection toServer,
            final Connection toClient) {
        try {
            while (!reached.tryAcquire(CONNECTION_CHECK_MILLIS, TimeUnit.MILLISECONDS)) {
                if (!toServer.isConnected() || !toClient.isConnected()) {
                    return;
                }
                if (System.nanoTime() - deadline > 0) {
                    throw new AssertionError(
                            FabricClientGameTestRunner.currentlyRunningGameTest.getDefinition()
                                    + ": a packet to the " + side + " did not arrive within "
                                    + LIMIT_SECONDS + " seconds");
                }
            }
        } catch (InterruptedException exception) {
            Thread.currentThread().interrupt();
            throw new IllegalStateException("Interrupted while packets were on their way", exception);
        }
    }

    /** Called on the network thread. A marker has done its work on arrival, so the game never sees it. */
    public static boolean isMarker(final Packet<?> packet) {
        if (!ACTIVE) {
            return false;
        }
        if (packet instanceof ServerboundPongPacket pong && pong.getId() == MARKER) {
            SERVER_REACHED.release();
            return true;
        }
        if (packet instanceof ClientboundPingPacket ping && ping.getId() == MARKER) {
            CLIENT_REACHED.release();
            return true;
        }
        return false;
    }
}
