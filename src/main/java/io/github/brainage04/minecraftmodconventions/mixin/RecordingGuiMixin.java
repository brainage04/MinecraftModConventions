package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.HiddenChanges;
import io.github.brainage04.minecraftmodconventions.InputOverlay;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Gui;
import net.minecraft.client.gui.screens.Screen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Gui.class)
abstract class RecordingGuiMixin {
    @Inject(method = "setScreen", at = @At("HEAD"))
    private void recordingScreenChanging(Screen screen, CallbackInfo callback) {
        Minecraft client = Minecraft.getInstance();
        HiddenChanges.openingScreen(((Gui) (Object) this).screen(), screen);
        InputOverlay.onScreenChanging(client);
    }

    @Inject(method = "setScreen", at = @At("RETURN"))
    private void recordingScreenChanged(Screen screen, CallbackInfo callback) {
        InputOverlay.onScreenChanged(Minecraft.getInstance());
    }
}
