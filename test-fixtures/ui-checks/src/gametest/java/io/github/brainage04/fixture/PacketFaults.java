package io.github.brainage04.fixture;

import io.github.brainage04.minecraftmodconventions.ClientGameTestPackets;
import java.util.Arrays;
import java.util.concurrent.TimeUnit;
import java.util.function.BooleanSupplier;
import net.minecraft.network.protocol.Packet;
import net.minecraft.network.protocol.game.ClientboundSetHeldSlotPacket;

/** A slow or broken connection, for {@link PacketsTest}. */
public final class PacketFaults {
    private static final long HOLD_LIMIT_NANOS = TimeUnit.SECONDS.toNanos(60);
    private static final long POLL_MILLIS = 10L;

    /** Until this is true, a held slot packet and all packets behind it stay on their way. */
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

    public static void hold(Packet<?> packet) {
        if (!(packet instanceof ClientboundSetHeldSlotPacket)) {
            return;
        }
        BooleanSupplier released = arrives;
        long deadline = System.nanoTime() + HOLD_LIMIT_NANOS;
        while (!released.getAsBoolean() && System.nanoTime() - deadline < 0) {
            try {
                Thread.sleep(POLL_MILLIS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
        }
    }
}
