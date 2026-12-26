package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.ChatAboveIcons;
import io.github.brainage04.minecraftmodconventions.HiddenChanges;
import io.github.brainage04.minecraftmodconventions.RecordingEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.ChatComponent;
import net.minecraft.client.multiplayer.chat.GuiMessage;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Constant;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyConstant;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

@Mixin(ChatComponent.class)
abstract class RecordingChatComponentMixin {
    @Shadow private int chatScrollbarPos;

    @Inject(method = "extractRenderState(Lnet/minecraft/client/gui/GuiGraphicsExtractor;Lnet/minecraft/client/gui/Font;IIILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;Z)V", at = @At("RETURN"))
    private void extractRenderState$recordAnnouncements(CallbackInfo callback) {
        ChatComponent chat = (ChatComponent) (Object) this;
        List<GuiMessage.Line> lines = ((ChatComponentAccessor) chat).minecraftmodconventions$trimmedMessages();
        HiddenChanges.chatDrawn(lines, chatScrollbarPos);
        RecordingEvents.chatDrawn(lines, chatScrollbarPos, chat.getLinesPerPage());
    }

    /** ChatComponent.BOTTOM_MARGIN, which moves the clickable text along (ChatComponent.java:47 and :148 in 26.3). */
    @ModifyConstant(method = "extractRenderState(Lnet/minecraft/client/gui/components/ChatComponent$ChatGraphicsAccess;IILnet/minecraft/client/gui/components/ChatComponent$DisplayMode;)V", constant = @Constant(intValue = 40))
    private int extractRenderState$standAboveIcons(int bottomMargin) {
        return bottomMargin + ChatAboveIcons.lift(Minecraft.getInstance());
    }

    @Inject(method = "logChatMessage", at = @At("HEAD"))
    private void recordingChatLine(GuiMessage message, CallbackInfo callback) {
        RecordingEvents.chat(message.content());
    }
}
