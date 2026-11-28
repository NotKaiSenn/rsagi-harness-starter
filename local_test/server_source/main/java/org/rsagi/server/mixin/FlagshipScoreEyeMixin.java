package org.rsagi.server.mixin;

import net.minecraft.world.entity.projectile.EyeOfEnder;
import net.minecraft.world.phys.Vec3;
import org.rsagi.server.flagship.FlagshipRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EyeOfEnder.class, remap = false)
public abstract class FlagshipScoreEyeMixin {
    @Shadow private boolean surviveAfterDeath;
    @Inject(method = "signalTo", at = @At("RETURN"))
    private void rsagi$oneEffectiveEyeDraw(Vec3 target, CallbackInfo ci) {
        FlagshipRules rules = FlagshipRules.get();
        if (rules == null) return;
        Boolean survival = rules.eyeSurvives((EyeOfEnder) (Object) this);
        if (survival != null) surviveAfterDeath = survival;
    }
}
