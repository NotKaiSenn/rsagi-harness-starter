package org.rsagi.server.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.boss.enderdragon.EndCrystal;
import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import net.minecraft.world.entity.boss.enderdragon.EnderDragonPart;
import org.rsagi.server.flagship.FlagshipRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = EnderDragon.class, remap = false)
public abstract class FlagshipScoreDragonMixin {
    @Inject(method = "hurt(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/boss/enderdragon/EnderDragonPart;Lnet/minecraft/world/damagesource/DamageSource;F)Z", at = @At("HEAD"))
    private void rsagi$beforeDamage(ServerLevel level, EnderDragonPart part, DamageSource source, float amount, CallbackInfoReturnable<Boolean> ci) {
        FlagshipRules rules = FlagshipRules.get();
        if (rules != null) rules.beginDamage((EnderDragon) (Object) this, level, source);
    }
    @Inject(method = "hurt(Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/world/entity/boss/enderdragon/EnderDragonPart;Lnet/minecraft/world/damagesource/DamageSource;F)Z", at = @At("RETURN"))
    private void rsagi$afterDamage(ServerLevel level, EnderDragonPart part, DamageSource source, float amount, CallbackInfoReturnable<Boolean> ci) {
        FlagshipRules rules = FlagshipRules.get();
        if (rules != null) rules.endDamage((EnderDragon) (Object) this);
    }
    @Inject(method = "onCrystalDestroyed", at = @At("HEAD"))
    private void rsagi$beforeCrystalLink(ServerLevel level, EndCrystal crystal, BlockPos position, DamageSource source, CallbackInfo ci) {
        FlagshipRules rules = FlagshipRules.get();
        if (rules != null) rules.beginCrystalLink(level, crystal, source);
    }
    @Inject(method = "onCrystalDestroyed", at = @At("RETURN"))
    private void rsagi$afterCrystalLink(ServerLevel level, EndCrystal crystal, BlockPos position, DamageSource source, CallbackInfo ci) {
        FlagshipRules rules = FlagshipRules.get();
        if (rules != null) rules.endCrystalLink(level);
    }
}
