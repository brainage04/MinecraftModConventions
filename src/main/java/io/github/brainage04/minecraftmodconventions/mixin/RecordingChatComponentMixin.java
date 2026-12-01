package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.RecordingEvents;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Feeds the recording's event log with every line the chat accepts. {@code logChatMessage} runs once per
 * accepted line, after the chat's own filter and before the line is queued for display
 * ({@code ChatComponent.addMessage}, 26.3).
 */
@Mixin(ChatComponent.class)
abstract class RecordingChatComponentMixin {
    @Inject(method = "logChatMessage", at = @At("HEAD"))
    private void recordingChatLine(GuiMessage message, CallbackInfo callback) {
        RecordingEvents.chat(message.content());
    }
}
