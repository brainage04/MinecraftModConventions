package io.github.brainage04.minecraftmodconventions.mixin;

import net.minecraft.commands.Commands;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(Commands.class)
public interface CommandsAccessor {
    @Accessor("CURRENT_EXECUTION_CONTEXT")
    static ThreadLocal<?> minecraftmodconventions$currentCommand() {
        throw new AssertionError();
    }
}
