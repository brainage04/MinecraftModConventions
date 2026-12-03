package io.github.brainage04.fixture;

import io.github.brainage04.minecraftmodconventions.ClientGameTestRecorder;
import io.github.brainage04.minecraftmodconventions.ClientGameTestServers;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

public final class AudioClockTest implements FabricClientGameTest {
    private static final int PULSES = 8;
    private static final int GAP_TICKS = 10;
    private static final int STALL_PULSE = 3;
    private static final long STALL_MS = 800L;

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientGameTestServers.withDedicatedServer(context, "Audio clock", server -> {
            context.waitTicks(GAP_TICKS);
            for (int pulse = 0; pulse < PULSES; pulse++) {
                int number = pulse;
                context.runOnClient(client -> {
                    if (number == STALL_PULSE && "true".equals(System.getenv("AUDIO_CLOCK_STALL"))) {
                        try {
                            Thread.sleep(STALL_MS);
                        } catch (InterruptedException exception) {
                            Thread.currentThread().interrupt();
                            throw new IllegalStateException(exception);
                        }
                    }
                    client.gui.hud.setTitle(Component.literal("Pulse " + number));
                    client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F));
                    System.out.println("AUDIO_CLOCK_PULSE " + number + " " + System.currentTimeMillis());
                });
                context.waitTicks(GAP_TICKS);
            }
            context.waitTicks(GAP_TICKS);
        });
    }
}
