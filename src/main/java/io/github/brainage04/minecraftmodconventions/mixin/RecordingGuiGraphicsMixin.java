package io.github.brainage04.minecraftmodconventions.mixin;

import com.mojang.blaze3d.platform.Window;
import io.github.brainage04.minecraftmodconventions.InputOverlay;
import io.github.brainage04.minecraftmodconventions.UiTrace;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GuiGraphicsExtractor.class)
abstract class RecordingGuiGraphicsMixin {
    @Inject(method = "applyCursor", at = @At("HEAD"))
    private void recordingInputOverlay(Window window, CallbackInfo callback) {
        UiTrace.renderPicturedHuds((GuiGraphicsExtractor) (Object) this);
        InputOverlay.render((GuiGraphicsExtractor) (Object) this, Minecraft.getInstance());
    }
}
