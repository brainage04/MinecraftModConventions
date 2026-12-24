package io.github.brainage04.minecraftmodconventions.mixin;

import com.mojang.blaze3d.platform.InputConstants;
import io.github.brainage04.minecraftmodconventions.InputOverlay;
import net.minecraft.client.KeyboardHandler;
import net.minecraft.client.Minecraft;
import net.minecraft.client.input.CharacterEvent;
import net.minecraft.client.input.KeyEvent;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Applied first, because a mod that handles a key cancels the methods injected after it. */
@Mixin(value = KeyboardHandler.class, priority = 1)
abstract class RecordingKeyboardHandlerMixin {
    @Inject(method = "keyPress", at = @At("HEAD"))
    private void recordingInputKeyPress(long handle, int action, KeyEvent event, CallbackInfo callback) {
        if (isThisWindow(handle)) {
            InputOverlay.onKey(InputConstants.getKey(event), action);
        }
    }

    @Inject(method = "charTyped", at = @At("HEAD"))
    private void recordingInputCharTyped(long handle, CharacterEvent event, CallbackInfo callback) {
        if (isThisWindow(handle)) {
            InputOverlay.onTyped(event.codepoint());
        }
    }

    private static boolean isThisWindow(long handle) {
        return handle != 0L && handle == Minecraft.getInstance().getWindow().handle();
    }
}
