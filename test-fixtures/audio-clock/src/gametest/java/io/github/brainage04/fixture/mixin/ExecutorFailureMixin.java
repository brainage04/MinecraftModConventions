package io.github.brainage04.fixture.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import io.github.brainage04.minecraftmodconventions.AudioExecutorFailureProbe;
import io.github.brainage04.minecraftmodconventions.GameCapture;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(value = GameCapture.class, remap = false)
public abstract class ExecutorFailureMixin {
    @WrapOperation(method = "beforePresent", at = @At(value = "INVOKE",
            target = "Lio/github/brainage04/minecraftmodconventions/GameCaptureAudio;renderFrame(JI)V"))
    private static void beforePresent$cancelPendingAudio(final long index, final int rate,
            final Operation<Void> original) {
        final boolean active = AudioExecutorFailureProbe.beforeFrame();
        try {
            AudioExecutorFailureProbe.beforeOriginalFrame(active);
            original.call(index, rate);
        } catch (final Throwable failure) {
            AudioExecutorFailureProbe.failure(active, failure);
            throw failure;
        } finally {
            AudioExecutorFailureProbe.cleanup(active);
        }
    }
}
