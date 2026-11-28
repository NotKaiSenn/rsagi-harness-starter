package org.rsagi.server.mixin;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.food.FoodData;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.gen.Accessor;

@Mixin(value = Player.class, remap = false)
public interface FlagshipScorePlayerDataMixin {
    @Accessor("foodData")
    void rsagi$resetFoodData(FoodData foodData);
}
