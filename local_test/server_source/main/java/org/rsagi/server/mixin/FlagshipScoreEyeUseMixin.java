package org.rsagi.server.mixin;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.EnderEyeItem;
import net.minecraft.world.level.Level;
import org.rsagi.server.flagship.FlagshipRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = EnderEyeItem.class, remap = false)
public abstract class FlagshipScoreEyeUseMixin {
    @Inject(method = "use", at = @At("HEAD"))
    private void rsagi$beforeEyeUse(Level level, Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> ci) {
        FlagshipRules rules = FlagshipRules.get();
        if (rules != null) rules.beginEyeUse(player);
    }
    @Inject(method = "use", at = @At("RETURN"))
    private void rsagi$afterEyeUse(Level level, Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> ci) {
        FlagshipRules rules = FlagshipRules.get();
        if (rules != null) rules.endEyeUse();
    }
}
