package io.github.brainage04.minecraftmodconventions.mixin;

import com.mojang.brigadier.ParseResults;
import io.github.brainage04.minecraftmodconventions.HiddenChanges;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(Commands.class)
abstract class CommandSenderMixin {
    @Inject(method = "performCommand", at = @At("HEAD"))
    private void noteSender(ParseResults<CommandSourceStack> command, String text, CallbackInfo callback) {
        HiddenChanges.commandStarted(command.getContext().getSource().getPlayer(), text);
    }

    @Inject(method = "performCommand", at = @At("RETURN"))
    private void forgetSender(ParseResults<CommandSourceStack> command, String text, CallbackInfo callback) {
        HiddenChanges.commandEnded();
    }
}
