package io.github.brainage04.minecraftmodconventions.mixin;

import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import io.github.brainage04.minecraftmodconventions.FixedCalendar;
import java.time.MonthDay;
import net.minecraft.util.SpecialDates;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

@Mixin(SpecialDates.class)
abstract class SpecialDatesMixin {
    @ModifyReturnValue(method = "dayNow", at = @At("RETURN"))
    private static MonthDay dayNow$fixed(final MonthDay today) {
        return FixedCalendar.day(today);
    }
}
