package io.github.brainage04.fixture;

import io.github.brainage04.minecraftmodconventions.ClientGameTestServers;
import io.github.brainage04.minecraftmodconventions.ClientGameTestWaits;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.minecraft.SharedConstants;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.network.chat.Component;
import net.minecraft.sounds.SoundEvents;

import java.util.concurrent.TimeUnit;

public final class AudioClockTest implements FabricClientGameTest {
    private static final int PULSES = 8;
    private static final int GAP_TICKS = 10;
    private static final int STALL_PULSE = 3;

    @Override
    public void runTest(ClientGameTestContext context) {
        ClientGameTestServers.withDedicatedServer(context, "Audio clock", server -> {
            context.waitTicks(GAP_TICKS);
            for (int pulse = 0; pulse < PULSES; pulse++) {
                int number = pulse;
                context.runOnClient(client -> {
                    if (number == STALL_PULSE && "true".equals(System.getenv("AUDIO_CLOCK_STALL"))) {
                        AudioStall.requested = true;
                    }
                    client.gui.hud.setTitle(Component.literal("Pulse " + number));
                    client.getSoundManager().play(SimpleSoundInstance.forUI(SoundEvents.UI_BUTTON_CLICK, 1.0F, 0.25F));
                    System.out.println("AUDIO_CLOCK_PULSE " + number + " " + System.currentTimeMillis());
                });
                ClientGameTestWaits.holdFor(context,
                        TimeUnit.SECONDS.toMillis(GAP_TICKS) / SharedConstants.TICKS_PER_SECOND);
            }
            context.waitTicks(GAP_TICKS);
        });
    }
}
