package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.FilmChunks;
import io.github.brainage04.minecraftmodconventions.GameTestRecorderEnvironment;
import io.github.brainage04.minecraftmodconventions.HiddenChanges;
import io.github.brainage04.minecraftmodconventions.RecordingEvents;
import net.minecraft.network.protocol.game.ClientboundUpdateAdvancementsPacket;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.RecipeToast;
import net.minecraft.client.gui.components.toasts.Toast;
import net.minecraft.client.gui.components.toasts.ToastManager;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.contents.TranslatableContents;
import net.minecraft.network.protocol.game.ClientboundLevelChunkWithLightPacket;
import net.minecraft.network.protocol.game.ClientboundSystemChatPacket;
import net.minecraft.world.item.crafting.display.RecipeDisplay;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(ClientPacketListener.class)
abstract class ClientPacketListenerMixin {
    @Redirect(
            method = "handleLogin",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/toasts/ToastManager;addToast(Lnet/minecraft/client/gui/components/toasts/Toast;)V"
            )
    )
    private void minecraftModConventions$suppressUnsecureChatToast(ToastManager toastManager, Toast toast) {
        if (!GameTestRecorderEnvironment.disableUnsecureChatToast()) {
            toastManager.addToast(toast);
        }
    }

    @Redirect(
            method = "handleRecipeBookAdd",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/gui/components/toasts/RecipeToast;addOrUpdate(Lnet/minecraft/client/gui/components/toasts/ToastManager;Lnet/minecraft/world/item/crafting/display/RecipeDisplay;)V"
            )
    )
    private void minecraftModConventions$suppressRecipeToast(ToastManager toastManager, RecipeDisplay display) {
        if (!GameTestRecorderEnvironment.disableRecipeToasts()) {
            RecipeToast.addOrUpdate(toastManager, display);
        }
    }

    @Inject(method = "handleUpdateAdvancementsPacket", at = @At("RETURN"))
    private void handleUpdateAdvancementsPacket$record(ClientboundUpdateAdvancementsPacket packet, CallbackInfo callback) {
        RecordingEvents.advancements(packet);
    }

    // Run before Fabric can handle and cancel a client-only command.
    @Inject(method = "sendCommand", at = @At("HEAD"), order = 1)
    private void sendCommand$record(String command, CallbackInfo callback) {
        HiddenChanges.commandSent(command);
    }

    @Inject(method = "handleSystemChat", at = @At("HEAD"), cancellable = true)
    private void minecraftModConventions$suppressAdvancementChat(
            ClientboundSystemChatPacket packet,
            CallbackInfo callback
    ) {
        if (!GameTestRecorderEnvironment.isFilm() && GameTestRecorderEnvironment.disableAdvancementChatMessages()
                && isAdvancementAnnouncement(packet.content())) {
            callback.cancel();
        }
    }

    @Inject(
            method = "handleLevelChunkWithLight",
            at = @At(
                    value = "INVOKE",
                    target = "Lnet/minecraft/client/multiplayer/ClientChunkCache;replaceWithPacketData(IILnet/minecraft/network/protocol/game/ClientboundLevelChunkPacketData;)Lnet/minecraft/world/level/chunk/LevelChunk;"
            )
    )
    private void minecraftModConventions$chunkArrived(
            ClientboundLevelChunkWithLightPacket packet, CallbackInfo callback) {
        FilmChunks.arrived(Minecraft.getInstance(), packet.x(), packet.z());
    }

    private static boolean isAdvancementAnnouncement(Component component) {
        return component.getContents() instanceof TranslatableContents translatable
                && translatable.getKey().startsWith("chat.type.advancement.");
    }
}
