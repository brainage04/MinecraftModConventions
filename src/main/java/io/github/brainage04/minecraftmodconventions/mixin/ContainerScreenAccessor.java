package io.github.brainage04.minecraftmodconventions.mixin;

import net.minecraft.client.gui.screens.inventory.AbstractContainerScreen;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(AbstractContainerScreen.class)
public interface ContainerScreenAccessor {
    @Accessor("leftPos")
    int minecraftmodconventions$leftPos();

    @Accessor("topPos")
    int minecraftmodconventions$topPos();
}
