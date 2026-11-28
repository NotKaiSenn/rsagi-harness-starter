package org.rsagi.server.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(targets = "net.minecraft.world.entity.monster.Enderman$EndermanLeaveBlockGoal", remap = false)
public abstract class FlagshipProtectEndermanPlaceMixin {
    @Inject(method = "canPlaceBlock", at = @At("HEAD"), cancellable = true)
    private void rsagi$protectPlace(Level level, BlockPos pos, BlockState carried, BlockState current, BlockState below, BlockPos belowPos, CallbackInfoReturnable<Boolean> cir) {
        if (FlagshipProtection.blocked(level, pos, null) || FlagshipProtection.corridor(level, pos)) cir.setReturnValue(false);
    }
}
