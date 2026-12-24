package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.CommandReplies;
import io.github.brainage04.minecraftmodconventions.HiddenChanges;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.UUID;

@Mixin(ServerPlayer.class)
abstract class CommandReplyMixin {
    @Unique
    private final CommandReplies minecraftmodconventions$replies = new CommandReplies();

    @Inject(method = "sendSystemMessage(Lnet/minecraft/network/chat/Component;Z)V", at = @At("HEAD"))
    private void sendSystemMessage$checkPrefix(Component message, boolean overlay, CallbackInfo callback) {
        Object command = CommandsAccessor.minecraftmodconventions$currentCommand().get();
        if (overlay) {
            return;
        }
        UUID recipient = ((ServerPlayer) (Object) this).getUUID();
        if (command == null) {
            HiddenChanges.chatLine(recipient, message.getString());
            return;
        }
        minecraftmodconventions$replies.accept(command, message.getString());
        HiddenChanges.commandReplied(recipient, message.getString());
    }
}
