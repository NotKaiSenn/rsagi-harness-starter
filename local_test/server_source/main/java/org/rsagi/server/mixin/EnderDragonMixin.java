package org.rsagi.server.mixin;

import net.minecraft.world.entity.boss.enderdragon.EnderDragon;
import org.rsagi.server.ServerGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = EnderDragon.class, remap = false)
public abstract class EnderDragonMixin {
    @Inject(method = "tickDeath()V", at = @At(value = "INVOKE",
            target = "Lnet/minecraft/world/level/dimension/end/EnderDragonFight;setDragonKilled(Lnet/minecraft/world/entity/boss/enderdragon/EnderDragon;)V",
            shift = At.Shift.AFTER), require = 1)
    private void rsagi$nativeDragonDeath(CallbackInfo ci) {
        ServerGate.dragonDefeated((EnderDragon) (Object) this);
    }
}
