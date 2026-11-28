package org.rsagi.server.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.DirectionalBlock;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = PistonBaseBlock.class, remap = false)
public abstract class FlagshipProtectPistonMixin {
    @Inject(method = "triggerEvent", at = @At("HEAD"), cancellable = true)
    private void rsagi$protectPiston(BlockState state, Level level, BlockPos pos, int event, int data, CallbackInfoReturnable<Boolean> cir) {
        if (FlagshipProtection.pistonBlocked(level, pos, state.getValue(DirectionalBlock.FACING), event == PistonBaseBlock.TRIGGER_EXTEND)) cir.setReturnValue(false);
    }
}
