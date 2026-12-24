package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.HotbarSides;
import net.minecraft.client.gui.Hud;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(Hud.class)
abstract class AttackIndicatorMixin {
    /** After the hotbar, its selection and the two sides of the offhand slot. */
    @ModifyArg(
            method = "extractItemHotbar",
            at = @At(value = "INVOKE", ordinal = 4, target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite("
                    + "Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIII)V"),
            index = 2)
    private int moveIndicator(int x) {
        return HotbarSides.indicatorX(x);
    }

    @ModifyArg(
            method = "extractItemHotbar",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;blitSprite("
                    + "Lcom/mojang/renderpearl/api/pipeline/RenderPipeline;Lnet/minecraft/resources/Identifier;IIIIIIII)V"),
            index = 6)
    private int moveIndicatorProgress(int x) {
        return HotbarSides.indicatorX(x);
    }
}
