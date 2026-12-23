package io.github.brainage04.minecraftmodconventions.mixin;

import com.llamalad7.mixinextras.injector.v2.WrapWithCondition;
import io.github.brainage04.minecraftmodconventions.ClientGameTestSpeed;
import net.minecraft.client.renderer.GameRenderer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(GameRenderer.class)
abstract class FastTestGameRendererMixin {
    @WrapWithCondition(
            method = "render",
            at =
                    @At(
                            value = "INVOKE",
                            target =
                                    "Lnet/minecraft/client/renderer/GameRenderer;renderLevel()V"))
    private boolean render$renderLevel(final GameRenderer renderer) {
        return ClientGameTestSpeed.drawsWorld();
    }
}
