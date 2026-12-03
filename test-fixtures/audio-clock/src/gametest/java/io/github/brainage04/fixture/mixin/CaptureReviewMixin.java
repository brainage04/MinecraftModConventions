package io.github.brainage04.fixture.mixin;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.systems.RenderSystem;
import io.github.brainage04.minecraftmodconventions.ClientGameTestRecordingSession;
import io.github.brainage04.minecraftmodconventions.GameCapture;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Arrays;

@Mixin(value = GameCapture.class, remap = false)
public abstract class CaptureReviewMixin {
    @Unique private static final boolean INJECT_BACKLOG = "true".equals(System.getenv("AUDIO_CLOCK_BACKLOG"));
    @Unique private static final boolean FINAL_TICK = "true".equals(System.getenv("AUDIO_CLOCK_FINAL_TICK"));
    @Unique private static final int FAILURE_TICK = 30;
    @Unique private static final int READBACK_PENDING = 1;
    @Unique private static final int MARKER_STEPS = 16;
    @Unique private static final float COLOR_CHANNEL_MAX = 255F;
    @Unique private static final Vector4f MARKER_COLOR = new Vector4f(0F, 0F, 0F, 1F);
    @Shadow @Final private int[] states;
    @Unique private boolean backlogInjected;

    @Inject(method = "frame", at = @At("HEAD"))
    private void injectBacklog(CallbackInfo ci) {
        if (INJECT_BACKLOG && !backlogInjected && ClientGameTestRecordingSession.worldTickCount() >= FAILURE_TICK) {
            backlogInjected = true;
            Arrays.fill(states, READBACK_PENDING);
            System.out.println("AUDIO_CLOCK_BACKLOG_INJECTED " + System.nanoTime());
        }
    }

    @Inject(method = "beforePresent", at = @At("HEAD"))
    private static void markTick(RenderTarget target, CallbackInfo ci) {
        if (FINAL_TICK && ClientGameTestRecordingSession.worldTickCount() > 0) {
            int green = (int) (ClientGameTestRecordingSession.worldTickCount() % MARKER_STEPS) * MARKER_STEPS;
            MARKER_COLOR.set(0F, green / COLOR_CHANNEL_MAX, 0F, 1F);
            RenderSystem.getDevice().createCommandEncoder().clearColorTexture(target.getColorTexture(), MARKER_COLOR);
        }
    }
}
