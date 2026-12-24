package io.github.brainage04.minecraftmodconventions.mixin;

import io.github.brainage04.minecraftmodconventions.HiddenChanges;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.gamerules.GameRule;
import net.minecraft.world.level.gamerules.GameRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(GameRules.class)
abstract class HiddenGameRuleMixin {
    @Shadow
    public abstract <T> T get(GameRule<T> gameRule);

    @Inject(
            method = "set",
            at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/gamerules/GameRuleMap;set("
                    + "Lnet/minecraft/world/level/gamerules/GameRule;Ljava/lang/Object;)V"))
    private <T> void noteChange(GameRule<T> gameRule, T value, MinecraftServer server, CallbackInfo callback) {
        HiddenChanges.gameRule(gameRule.getIdentifierWithFallback().toString(), get(gameRule), value);
    }
}
