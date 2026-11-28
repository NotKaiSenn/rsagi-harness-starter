package org.rsagi.server.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.FireBlock;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = FireBlock.class, remap = false)
public abstract class FlagshipProtectFireMixin {
    @Inject(method = "checkBurnOut", at = @At("HEAD"), cancellable = true)
    private void rsagi$protectBurn(Level level, BlockPos pos, int chance, RandomSource random, int age, CallbackInfo ci) {
        if (FlagshipProtection.blocked(level, pos, null) || FlagshipProtection.corridor(level, pos)) ci.cancel();
    }
}
