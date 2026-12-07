package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RecordingEvents;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
public abstract class RecordingServerMixin {
    @Inject(method = "tickServer", at = @At("HEAD"))
    private void tickServer$recordStart(final CallbackInfo ci) {
        RecordingEvents.serverTickStarted(((MinecraftServer) (Object) this).getTickCount());
    }

    @Inject(method = "tickServer", at = @At("RETURN"))
    private void tickServer$recordEnd(final CallbackInfo ci) {
        final MinecraftServer server = (MinecraftServer) (Object) this;
        final int tick = server.getTickCount();
        final long[] durations = server.getTickTimesNanos();
        RecordingEvents.serverTickEnded(tick, server.tickRateManager().tickrate(), durations[tick % durations.length]);
    }
}
