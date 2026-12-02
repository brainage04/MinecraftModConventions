package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.InputOverlay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Tells the input overlay when a screen opens, so its cursor can tell a mouse that moved afterwards from
 * the position the screen found. {@code Gui.setScreen} ends by freeing or grabbing the mouse and then
 * resyncing the mouse position ({@code Gui.java:262-275} in the 26.3 sources), so the position at its
 * return is the one the screen opens with.
 */
@Mixin(Gui.class)
abstract class RecordingGuiMixin {
    @Inject(method = "setScreen", at = @At("HEAD"))
    private void recordingScreenChanging(Screen screen, CallbackInfo callback) {
        InputOverlay.onScreenChanging(Minecraft.getInstance());
    }

    @Inject(method = "setScreen", at = @At("RETURN"))
    private void recordingScreenChanged(Screen screen, CallbackInfo callback) {
        InputOverlay.onScreenChanged(Minecraft.getInstance());
    }
}
