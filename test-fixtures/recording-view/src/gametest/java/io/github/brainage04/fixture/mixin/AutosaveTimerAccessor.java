package io.github.brainage04.fixture.mixin;

import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(MinecraftServer.class)
public interface AutosaveTimerAccessor {
    @Accessor
    void setTicksUntilAutosave(int ticks);
}
