package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.HiddenChanges;
import net.minecraft.client.OptionInstance;
import net.minecraft.network.chat.Component;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(OptionInstance.class)
abstract class HiddenOptionMixin<T> {
    @Shadow
    private T value;

    @Shadow
    @Final
    private Component caption;

    @Inject(method = "set", at = @At("HEAD"))
    private void noteChange(T newValue, CallbackInfo callback) {
        HiddenChanges.option((OptionInstance<?>) (Object) this, caption.getString(), value, newValue);
    }
}
