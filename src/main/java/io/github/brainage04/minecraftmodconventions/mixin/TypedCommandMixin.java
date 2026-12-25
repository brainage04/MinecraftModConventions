package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.ClientGameTestTyping;
import io.github.brainage04.minecraftmodconventions.GameTestRecorderEnvironment;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.CommandSuggestions;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Half a command is an error to the game, which a film would show in red over every command that is typed. */
@Mixin(CommandSuggestions.class)
abstract class TypedCommandMixin {
    @Inject(method = "extractUsage", at = @At("HEAD"), cancellable = true)
    private void minecraftmodconventions$hideParseError(GuiGraphicsExtractor graphics, CallbackInfo callback) {
        if (GameTestRecorderEnvironment.isFilm()) {
            callback.cancel();
        }
    }

    @Inject(method = "formatChat", at = @At("HEAD"), cancellable = true)
    private void minecraftmodconventions$keepPlain(
            String text, int offset, CallbackInfoReturnable<FormattedCharSequence> callback) {
        if (ClientGameTestTyping.isTyping()) {
            callback.setReturnValue(null);
        }
    }
}
