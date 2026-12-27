package io.github.brainage04.minecraftmodconventions.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.brainage04.minecraftmodconventions.FilmPace;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.ServerTickRateManager;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MinecraftServer.class)
abstract class FilmPaceMinecraftServerMixin {
    @Shadow private long nextTickTimeNanos;
    @Shadow @Final private ServerTickRateManager tickRateManager;

    @Inject(method = "runServer", at = @At("HEAD"))
    private void runServer$started(final CallbackInfo callback) {
        FilmPace.serverStarted((MinecraftServer) (Object) this);
    }

    @Inject(method = "stopServer", at = @At("HEAD"))
    private void stopServer$stopping(final CallbackInfo callback) {
        FilmPace.serverStopping();
    }

    @Inject(method = "processPacketsAndTick", at = @At("HEAD"))
    private void processPacketsAndTick$ticking(final boolean sprinting, final CallbackInfo callback) {
        FilmPace.serverTicking();
        this.nextTickTimeNanos =
                FilmPace.nextServerTick(
                        this.nextTickTimeNanos, this.tickRateManager.nanosecondsPerTick());
    }

    @Inject(
            method = "waitUntilNextTick",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/server/MinecraftServer;managedBlock(Ljava/util/function/BooleanSupplier;)V"))
    private void waitUntilNextTick$ticked(final CallbackInfo callback) {
        FilmPace.serverTicked();
    }

    @ModifyReturnValue(method = "haveTime", at = @At("RETURN"))
    private boolean haveTime$untilClientTicks(final boolean haveTime) {
        return haveTime && FilmPace.serverMayWait();
    }
}
