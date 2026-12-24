package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.ClientGameTestRecordingHud;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(Hud.class)
abstract class ActionBarMixin {
    @Redirect(method = "extractOverlayMessage", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/gui/GuiGraphicsExtractor;textWithBackdrop("
                    + "Lnet/minecraft/client/gui/Font;Lnet/minecraft/network/chat/Component;IIII)V"))
    private void drawBackdrop(
            GuiGraphicsExtractor graphics, Font font, Component text, int x, int y, int width, int colour) {
        ClientGameTestRecordingHud.drawActionBarBackdrop(graphics, x, y, width, colour);
        graphics.textWithBackdrop(font, text, x, y, width, colour);
    }
}
