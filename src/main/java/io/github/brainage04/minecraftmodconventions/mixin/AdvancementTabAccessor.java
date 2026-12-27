package io.github.brainage04.minecraftmodconventions.mixin;

import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.client.gui.screens.advancements.AdvancementTab;
import net.minecraft.client.gui.screens.advancements.AdvancementWidget;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

@Mixin(AdvancementTab.class)
public interface AdvancementTabAccessor {
    @Accessor("widgets")
    Map<AdvancementHolder, AdvancementWidget> minecraftmodconventions$widgets();

    @Accessor("scrollX")
    double minecraftmodconventions$scrollX();

    @Accessor("scrollY")
    double minecraftmodconventions$scrollY();

    @Accessor("hovered")
    @Nullable AdvancementWidget minecraftmodconventions$hovered();
}
