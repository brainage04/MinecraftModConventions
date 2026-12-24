package io.github.brainage04.minecraftmodconventions.mixin;

import net.minecraft.client.gui.Hud;
import net.minecraft.network.chat.Component;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Hud.class)
public interface HudAccessor {
    @Accessor("overlayMessageString")
    @Nullable Component minecraftmodconventions$actionBar();

    @Accessor("overlayMessageTime")
    int minecraftmodconventions$actionBarTicks();
}
