package com.github.haoling.mctowndash.mixin;

import com.github.haoling.mctowndash.LogWatcher;
import com.minecolonies.api.entity.citizen.AbstractEntityCitizen;
import com.minecolonies.api.util.ItemStackUtils;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 住民が自分で食べたときも、プレイヤーがあげたときも、ここを通る。 */
@Mixin(value = ItemStackUtils.class, remap = false)
public abstract class ConsumeFoodMixin {
    @Inject(method = "consumeFood", at = @At("HEAD"))
    private static void mctowndash$logMeal(
            ItemStack food, AbstractEntityCitizen citizen, Player player, CallbackInfo ci) {
        LogWatcher.onMeal(food, citizen, player);
    }
}
