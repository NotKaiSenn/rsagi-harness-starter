package org.rsagi.server.mixin;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import org.rsagi.server.flagship.FlagshipRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = LivingEntity.class, remap = false)
public abstract class FlagshipScoreHealthMixin {
    @Inject(method = "setHealth(F)V", at = @At("RETURN"))
    private void rsagi$observeActualHealth(float requestedHealth, CallbackInfo ci) {
        if ((Object) this instanceof EnderDragon dragon) {
            FlagshipRules rules = FlagshipRules.get();
            if (rules != null) rules.observeHealth(dragon);
        }
    }
}
