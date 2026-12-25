package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.CursorGlide;
import io.github.brainage04.minecraftmodconventions.InputOverlay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.MouseHandler;
import net.minecraft.client.input.MouseButtonInfo;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Applied first, because a mod that handles a key cancels the methods injected after it. */
@Mixin(value = MouseHandler.class, priority = 1)
abstract class RecordingMouseHandlerMixin {
    @Shadow
    private double accumulatedDX;
    @Shadow
    private double accumulatedDY;

    /** A click can close a menu before the game has handled the cursor's last movement, which then turned the player. */
    @Inject(method = "grabMouse", at = @At(value = "INVOKE",
            target = "Lcom/mojang/blaze3d/platform/InputConstants;grabMouse(Lcom/mojang/blaze3d/platform/Window;DD)V"))
    private void recordingForgetCursorMovement(CallbackInfo callback) {
        accumulatedDX = 0.0D;
        accumulatedDY = 0.0D;
    }

    @Inject(method = "handleAccumulatedMovement", at = @At("HEAD"))
    private void recordingGlideOnFrame(CallbackInfo callback) {
        CursorGlide.onFrame(Minecraft.getInstance());
    }

    @Inject(method = "onButton", at = @At("HEAD"))
    private void recordingInputOnButton(long handle, MouseButtonInfo button, int action, CallbackInfo callback) {
        if (handle != 0L && handle == Minecraft.getInstance().getWindow().handle()) {
            InputOverlay.onMouseButton(button.button(), action);
        }
    }

    @Inject(method = "onScroll", at = @At("HEAD"))
    private void recordingInputOnScroll(long handle, double sideways, double amount, CallbackInfo callback) {
        if (handle != 0L && handle == Minecraft.getInstance().getWindow().handle()) {
            InputOverlay.onScroll(amount);
        }
    }
}
