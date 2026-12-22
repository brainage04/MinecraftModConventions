package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.UiTrace;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractWidget.class)
abstract class UiTraceWidgetMixin {
    @Inject(method = "extractRenderState", at = @At("HEAD"))
    private void uiTraceEnter(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo callback) {
        UiTrace.enter((AbstractWidget) (Object) this);
    }

    @Inject(method = "extractRenderState", at = @At("RETURN"))
    private void uiTraceExit(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo callback) {
        UiTrace.exit();
    }
}
