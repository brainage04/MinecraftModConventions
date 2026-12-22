package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.ClientGameTestRecordingSession;
import io.github.brainage04.minecraftmodconventions.RecordingCursor;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(AbstractContainerScreen.class)
abstract class RecordingCarriedItemMixin {
    @Inject(method = "extractCarriedItem", at = @At("HEAD"))
    private void followCursor(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo callback) {
        if (ClientGameTestRecordingSession.isEnabled()) {
            RecordingCursor.shiftToCursor(graphics, mouseX, mouseY);
        }
    }

    @Inject(method = "extractCarriedItem", at = @At("RETURN"))
    private void followedCursor(GuiGraphicsExtractor graphics, int mouseX, int mouseY, CallbackInfo callback) {
        if (ClientGameTestRecordingSession.isEnabled()) {
            graphics.pose().popMatrix();
        }
    }
}
