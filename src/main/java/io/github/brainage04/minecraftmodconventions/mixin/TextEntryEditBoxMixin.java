package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.HiddenChanges;
import io.github.brainage04.minecraftmodconventions.TextEntry;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.EditBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(EditBox.class)
abstract class TextEntryEditBoxMixin {
    @Shadow
    private String value;

    /** Null until the field has been drawn. */
    @Unique
    private String minecraftmodconventions$shown;

    @Inject(method = "extractWidgetRenderState", at = @At("HEAD"))
    private void extractWidgetRenderState$noteFirstText(
            GuiGraphicsExtractor graphics, int mouseX, int mouseY, float partialTick, CallbackInfo callback) {
        HiddenChanges.fieldDrawn((EditBox) (Object) this, value);
        if (minecraftmodconventions$shown == null) {
            minecraftmodconventions$shown = value;
            TextEntry.firstDrawn(value);
        }
    }

    @Inject(method = "onValueChange", at = @At("HEAD"))
    private void onValueChange$noteText(String changed, CallbackInfo callback) {
        if (minecraftmodconventions$shown != null) {
            TextEntry.changed(minecraftmodconventions$shown, value, ((EditBox) (Object) this).isFocused());
            minecraftmodconventions$shown = value;
        }
    }
}
