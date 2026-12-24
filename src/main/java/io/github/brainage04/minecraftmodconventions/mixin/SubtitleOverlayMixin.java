package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.FilmSubtitles;
import net.minecraft.client.gui.components.SubtitleOverlay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyArg;

@Mixin(SubtitleOverlay.class)
abstract class SubtitleOverlayMixin {
    @ModifyArg(method = "extractRenderState", index = 1, at = @At(value = "INVOKE",
            target = "Lorg/joml/Matrix3x2fStack;translate(FF)Lorg/joml/Matrix3x2f;"))
    private float extractRenderState$keepClearOfTheKeys(float x, float y) {
        return FilmSubtitles.placeRow(x, y);
    }
}
