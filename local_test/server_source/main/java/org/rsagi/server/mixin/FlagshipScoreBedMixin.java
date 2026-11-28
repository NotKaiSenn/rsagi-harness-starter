package org.rsagi.server.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.BedBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.rsagi.server.flagship.FlagshipRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = BedBlock.class, remap = false)
public abstract class FlagshipScoreBedMixin {
    @Inject(method = "destroyOnUse", at = @At("HEAD"))
    private void rsagi$nativeBedExplosion(BlockState state, Level level, BlockPos position, Player player, CallbackInfoReturnable<InteractionResult> ci) {
        FlagshipRules rules = FlagshipRules.get();
        if (rules != null && level instanceof ServerLevel serverLevel) rules.blast(serverLevel, position, player);
    }
}
