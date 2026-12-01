package io.github.brainage04.minecraftmodconventions.mixin;

import net.minecraft.client.Minecraft;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

/** Reads {@code Minecraft.missTime}, which the runtime rules need to know whether an attack at air is sent ({@code Minecraft.java:351}). */
@Mixin(Minecraft.class)
public interface MinecraftAccessor {
    @Accessor("missTime")
    int minecraftModConventions$missTime();
}
