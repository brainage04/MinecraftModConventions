package io.github.brainage04.fixture.mixin;

import io.github.brainage04.minecraftmodconventions.ClientGameTestRecordingSession;
import net.minecraft.client.Minecraft;
import net.minecraft.client.resources.sounds.SimpleSoundInstance;
import net.minecraft.core.Holder;
import net.minecraft.resources.Identifier;
import net.minecraft.sounds.SoundEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ClientGameTestRecordingSession.class, remap = false)
public abstract class SessionReviewMixin {
    @Unique private static final boolean FINAL_TICK = "true".equals(System.getenv("AUDIO_CLOCK_FINAL_TICK"));
    @Unique private static final int PITCH_STEPS = 8;
    @Unique private static final SoundEvent TICK_SOUND = SoundEvent.createVariableRangeEvent(Identifier.parse("audio_clock:tick"));

    @Inject(method = "afterWorldTick", at = @At("TAIL"))
    private static void soundTick(CallbackInfo ci) {
        if (FINAL_TICK) {
            float pitch = 1.0F + (ClientGameTestRecordingSession.worldTickCount() % PITCH_STEPS) / (float) PITCH_STEPS;
            Minecraft.getInstance().getSoundManager().play(SimpleSoundInstance.forUI(Holder.direct(TICK_SOUND), pitch, 0.25F));
        }
    }
}
