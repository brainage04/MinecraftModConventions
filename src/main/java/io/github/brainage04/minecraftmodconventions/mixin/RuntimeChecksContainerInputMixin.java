package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.ItemWatch;
import io.github.brainage04.minecraftmodconventions.RuntimeChecks;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.inventory.ContainerInput;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(MultiPlayerGameMode.class)
abstract class RuntimeChecksContainerInputMixin {
    @Inject(method = "handleContainerInput", at = @At("HEAD"))
    private void handleContainerInput$head(int containerId, int slot, int button, ContainerInput input, Player player,
            CallbackInfo callback) {
        RuntimeChecks.containerClicked(player.containerMenu, slot, button, input);
        ItemWatch.beforeClick(player, slot);
    }

    @Inject(method = "handleContainerInput", at = @At("RETURN"))
    private void handleContainerInput$return(int containerId, int slot, int button, ContainerInput input, Player player,
            CallbackInfo callback) {
        ItemWatch.afterClick(player, slot, input);
    }
}
