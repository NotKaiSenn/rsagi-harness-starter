package org.rsagi.server.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.LiquidBlock;
import net.minecraft.world.level.block.PowderSnowBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = {LiquidBlock.class, PowderSnowBlock.class}, remap = false)
public abstract class FlagshipProtectPickupMixin {
    @Inject(method = "pickupBlock", at = @At("HEAD"), cancellable = true)
    private void rsagi$protectPickup(LivingEntity actor, LevelAccessor accessor, BlockPos pos, BlockState state, CallbackInfoReturnable<ItemStack> cir) {
        if (accessor instanceof Level level && (FlagshipProtection.blocked(level, pos, FlagshipProtection.currentTeam(actor))
                || FlagshipProtection.corridor(level, pos))) cir.setReturnValue(ItemStack.EMPTY);
    }

    @Redirect(method = "pickupBlock", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/LevelAccessor;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private boolean rsagi$actorPickup(LevelAccessor accessor, BlockPos changed, BlockState next, int flags,
            LivingEntity actor, LevelAccessor originalAccessor, BlockPos pos, BlockState original) {
        return FlagshipProtection.asTeam(FlagshipProtection.currentTeam(actor), () -> accessor.setBlock(changed, next, flags));
    }
}
