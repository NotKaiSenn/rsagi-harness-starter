package org.rsagi.server.mixin;

import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.level.portal.TeleportTransition;
import org.rsagi.server.flagship.FlagshipRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ServerPlayer.class, remap = false)
public abstract class FlagshipScorePlayerMixin {
    @Inject(method = "die", at = @At("HEAD"))
    private void rsagi$playerDeath(DamageSource source, CallbackInfo ci) {
        FlagshipRules rules = FlagshipRules.get();
        if (rules != null) rules.playerDied((ServerPlayer) (Object) this);
    }
    @Inject(method = "findRespawnPositionAndUseSpawnBlock", at = @At("RETURN"), cancellable = true)
    private void rsagi$campFallback(boolean alive, TeleportTransition.PostTeleportTransition postTeleport,
                                    CallbackInfoReturnable<TeleportTransition> ci) {
        FlagshipRules rules = FlagshipRules.get();
        if (rules != null) ci.setReturnValue(rules.respawn((ServerPlayer) (Object) this, ci.getReturnValue()));
    }
}

