package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.HiddenChanges;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.ParseBox;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Commands.class)
abstract class CommandSenderMixin {
    @Inject(method = "performCommand", at = @At("HEAD"))
    private static void noteSender(CommandSourceStack source, ParseBox.Result command, String text, CallbackInfo callback) {
        HiddenChanges.commandStarted(source.getPlayer(), text);
    }

    @Inject(method = "performCommand", at = @At("RETURN"))
    private static void forgetSender(CommandSourceStack source, ParseBox.Result command, String text, CallbackInfo callback) {
        HiddenChanges.commandEnded();
    }
}
