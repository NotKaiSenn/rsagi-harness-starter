package org.rsagi.server.mixin;

import net.minecraft.server.level.ServerLevel;
import org.rsagi.server.flagship.FlagshipRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ServerLevel.class, remap = false)
public abstract class FlagshipScoreWeatherMixin {
    @Inject(method = "advanceWeatherCycle", at = @At("HEAD"))
    private void rsagi$beforeNaturalWeather(CallbackInfo ci) {
        FlagshipRules rules = FlagshipRules.get();
        if (rules != null) rules.beforeWeather((ServerLevel) (Object) this);
    }
    @Inject(method = "advanceWeatherCycle", at = @At("RETURN"))
    private void rsagi$afterNaturalWeather(CallbackInfo ci) {
        FlagshipRules rules = FlagshipRules.get();
        if (rules != null) rules.afterWeather((ServerLevel) (Object) this);
    }
}
