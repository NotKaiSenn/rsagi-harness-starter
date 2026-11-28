package org.rsagi.server.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FlowingFluid;
import net.minecraft.world.level.material.FluidState;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = FlowingFluid.class, remap = false)
public abstract class FlagshipProtectFluidMixin {
    @Inject(method = "spreadTo", at = @At("HEAD"), cancellable = true)
    private void rsagi$protectFlow(LevelAccessor accessor, BlockPos pos, BlockState state, Direction direction, FluidState fluid, CallbackInfo ci) {
        if (accessor instanceof Level level && (FlagshipProtection.blocked(level, pos, null) || FlagshipProtection.corridor(level, pos))) ci.cancel();
    }
}
