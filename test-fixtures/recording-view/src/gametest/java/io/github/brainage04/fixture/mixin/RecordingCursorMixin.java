package io.github.brainage04.fixture.mixin;

import io.github.brainage04.fixture.CursorCount;
import io.github.brainage04.minecraftmodconventions.RecordingCursor;
import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(RecordingCursor.class)
public abstract class RecordingCursorMixin {
    @Inject(method = "render", at = @At("HEAD"))
    private static void render$count(CallbackInfo ci) {
        CursorCount.draw(Minecraft.getInstance());
    }
}
