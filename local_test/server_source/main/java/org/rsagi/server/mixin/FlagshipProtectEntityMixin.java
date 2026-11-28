package org.rsagi.server.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.item.FallingBlockEntity;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ServerLevel.class, remap = false)
public abstract class FlagshipProtectEntityMixin {
    @Inject(method = {"addFreshEntity", "addWithUUID"}, at = @At("HEAD"), cancellable = true)
    private void rsagi$protectBlockerSpawn(Entity entity, CallbackInfoReturnable<Boolean> cir) {
        if (FlagshipProtection.blockerSpawn(entity) || entity instanceof FallingBlockEntity falling
                && (FlagshipProtection.blocked((ServerLevel) (Object) this, falling.getStartPos(), null)
                || FlagshipProtection.corridor((ServerLevel) (Object) this, falling.getStartPos()))) cir.setReturnValue(false);
    }
}
