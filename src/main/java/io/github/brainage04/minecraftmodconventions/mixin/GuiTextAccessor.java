package io.github.brainage04.minecraftmodconventions.mixin;

import net.minecraft.client.renderer.state.gui.GuiTextRenderState;
import net.minecraft.util.FormattedCharSequence;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(GuiTextRenderState.class)
public interface GuiTextAccessor {
    @Accessor("text")
    FormattedCharSequence minecraftmodconventions$getText();

    @Accessor("x")
    int minecraftmodconventions$getX();

    @Accessor("y")
    int minecraftmodconventions$getY();

    @Accessor("color")
    int minecraftmodconventions$getColor();

    @Accessor("dropShadow")
    boolean minecraftmodconventions$hasShadow();
}
