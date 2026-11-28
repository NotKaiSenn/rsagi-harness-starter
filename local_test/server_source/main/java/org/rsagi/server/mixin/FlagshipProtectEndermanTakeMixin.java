package org.rsagi.server.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(targets = "net.minecraft.world.entity.monster.Enderman$EndermanTakeBlockGoal", remap = false)
public abstract class FlagshipProtectEndermanTakeMixin {
    @Redirect(method = "tick", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState rsagi$protectCarry(Level level, BlockPos pos) {
        return FlagshipProtection.blocked(level, pos, null) || FlagshipProtection.corridor(level, pos)
                ? Blocks.AIR.defaultBlockState() : level.getBlockState(pos);
    }
}
