package io.github.brainage04.minecraftmodconventions.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import io.github.brainage04.minecraftmodconventions.FixedCalendar;
import java.util.Date;
import net.minecraft.client.renderer.item.properties.select.LocalTime;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

/** The item model of a chest asks here for the date, the block model asks SpecialDates. */
@Mixin(LocalTime.class)
abstract class LocalTimeMixin {
    @ModifyExpressionValue(method = "update", at = @At(value = "NEW", target = "java/util/Date"))
    private Date update$fixed(final Date now) {
        return FixedCalendar.date(now);
    }
}
