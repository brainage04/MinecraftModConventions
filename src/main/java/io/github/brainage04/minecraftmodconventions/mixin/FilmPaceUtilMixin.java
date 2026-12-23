package io.github.brainage04.minecraftmodconventions.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.brainage04.minecraftmodconventions.GameCapture;
import net.minecraft.util.Util;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(Util.class)
abstract class FilmPaceUtilMixin {
    @ModifyReturnValue(method = "getMillis", at = @At("RETURN"))
    private static long getMillis$film(final long realMillis) {
        return GameCapture.filmMillis(realMillis);
    }
}
