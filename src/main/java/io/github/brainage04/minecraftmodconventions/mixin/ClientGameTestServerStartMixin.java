package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.GameTestRecorderEnvironment;
import net.fabricmc.fabric.impl.client.gametest.util.DedicatedServerImplUtil;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(DedicatedServerImplUtil.class)
abstract class ClientGameTestServerStartMixin {
    /** On a machine with other jobs the server needs longer than Fabric's 10 seconds (DedicatedServerImplUtil.java:82). */
    @Unique private static final long minecraftmodconventions$START_LIMIT_SECONDS = 60L;

    @ModifyArg(
            method = "start",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Ljava/util/concurrent/CompletableFuture;get(JLjava/util/concurrent/TimeUnit;)Ljava/lang/Object;"),
            index = 0)
    private static long start$get(final long seconds) {
        return GameTestRecorderEnvironment.isFilm() ? seconds : minecraftmodconventions$START_LIMIT_SECONDS;
    }
}
