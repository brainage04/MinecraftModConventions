package io.github.brainage04.minecraftmodconventions.mixin;

import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.client.gui.screens.advancements.AdvancementTab;
import net.minecraft.client.gui.screens.advancements.AdvancementsScreen;
import org.jspecify.annotations.Nullable;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

import java.util.Map;

@Mixin(AdvancementsScreen.class)
public interface AdvancementsScreenAccessor {
    @Accessor("leftPos")
    int minecraftmodconventions$leftPos();

    @Accessor("topPos")
    int minecraftmodconventions$topPos();

    @Accessor("tabs")
    Map<AdvancementHolder, AdvancementTab> minecraftmodconventions$tabs();

    @Accessor("selectedTab")
    @Nullable AdvancementTab minecraftmodconventions$selectedTab();
}
