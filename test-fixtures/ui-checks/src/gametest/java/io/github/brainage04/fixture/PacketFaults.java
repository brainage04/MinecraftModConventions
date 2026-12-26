package io.github.brainage04.fixture;

import io.github.brainage04.minecraftmodconventions.ClientGameTestPackets;
import io.github.brainage04.minecraftmodconventions.mixin.ConnectionAccessor;
import io.netty.channel.ChannelHandlerContext;
import io.netty.channel.ChannelInboundHandlerAdapter;
import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.Queue;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.minecraft.network.Connection;
import net.minecraft.network.HandlerNames;
import net.minecraft.network.protocol.Packet;

/** A slow or broken connection, for {@link PacketsTest}. */
public final class PacketFaults {
    private static final long POLL_MILLIS = 10L;

    static volatile Class<?> held;

    /** Until this is true, a {@link #held} packet and all packets behind it stay on their way. */
    static volatile BooleanSupplier arrives = () -> true;

    static volatile Class<?> lost;

    private PacketFaults() {
    }

    static boolean waitsForPackets(Thread test) {
        return Arrays.stream(test.getStackTrace())
                .anyMatch(frame -> frame.getClassName().equals(ClientGameTestPackets.class.getName()));
    }

    public static boolean loses(Packet<?> packet) {
        return lost != null && lost.isInstance(packet);
    }

    static void install(Connection receiver) {
        ((ConnectionAccessor) receiver).getChannel().pipeline().addBefore(HandlerNames.PACKET_HANDLER, "packet_faults", new Delay());
    }

    /** Keeps packets back without blocking the network thread, which also sends the receiver's own packets. */
    private static final class Delay extends ChannelInboundHandlerAdapter {
        private record Waiting(Object packet, BooleanSupplier arrives) {
        }

        private final Queue<Waiting> line = new ArrayDeque<>();

        @Override
        public void channelRead(ChannelHandlerContext context, Object packet) {
            boolean isHeld = held != null && held.isInstance(packet);
            boolean first = line.isEmpty();
            if (first && !isHeld) {
                context.fireChannelRead(packet);
                return;
            }
            line.add(new Waiting(packet, isHeld ? arrives : () -> true));
            if (first) {
                deliver(context);
            }
        }

        private void deliver(ChannelHandlerContext context) {
            while (!line.isEmpty() && line.peek().arrives().getAsBoolean()) {
                context.fireChannelRead(line.remove().packet());
            }
            if (!line.isEmpty() && context.channel().isOpen()) {
                context.executor().schedule(() -> deliver(context), POLL_MILLIS, TimeUnit.MILLISECONDS);
            }
        }
    }
}
