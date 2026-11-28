package org.rsagi.server.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import org.rsagi.server.flagship.FlagshipRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = EndCrystal.class, remap = false)
public abstract class FlagshipScoreCrystalMixin {
    @Inject(method = "hurtServer", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/boss/enderdragon/EndCrystal;remove(Lnet/minecraft/world/entity/Entity$RemovalReason;)V"))
    private void rsagi$actualCrystalDestruction(ServerLevel level, DamageSource source, float amount, CallbackInfoReturnable<Boolean> ci) {
        FlagshipRules rules = FlagshipRules.get();
        if (rules != null) rules.crystalDestroyed((EndCrystal) (Object) this, level, source);
    }
}
