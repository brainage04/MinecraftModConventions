package io.github.brainage04.minecraftmodconventions.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import io.github.brainage04.minecraftmodconventions.ClientGameTestRecordingSession;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/**
 * An autosave stalls the server for several ticks, which a film shows. One that comes due while filming runs on the first
 * tick after it. {@code setAutoSave(false)} would also keep every chunk loaded (ChunkMap.java:453 in 26.3).
 */
@Mixin(MinecraftServer.class)
abstract class RecordingMinecraftServerMixin {
    @WrapWithCondition(
            method = "tickServer",
            at =
                    @At(
                            value = "INVOKE",
                            target = "Lnet/minecraft/server/MinecraftServer;autoSave()V"))
    private boolean tickServer$autoSave(final MinecraftServer server) {
        return !ClientGameTestRecordingSession.isRecording();
    }
}
