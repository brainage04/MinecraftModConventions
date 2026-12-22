package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.UiTrace;
import net.minecraft.client.renderer.state.gui.GuiElementRenderState;
import net.minecraft.client.renderer.state.gui.GuiRenderState;
import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiRenderState.class)
abstract class UiTraceStateMixin {
    @Inject(method = "blurBeforeThisStratum", at = @At("HEAD"))
    private void uiTraceBlur(CallbackInfo callback) {
        UiTrace.blurred();
    }

    @Inject(method = "addText", at = @At("HEAD"))
    private void uiTraceText(GuiTextRenderState text, CallbackInfo callback) {
        UiTrace.drew(text);
    }

    @Inject(method = "addGuiElement", at = @At("HEAD"))
    private void uiTraceElement(GuiElementRenderState element, CallbackInfo callback) {
        UiTrace.drew(element);
    }
}
