package org.rsagi.server.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.SimpleWaterloggedBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.material.FluidState;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = SimpleWaterloggedBlock.class, remap = false)
public interface FlagshipProtectWaterloggedMixin {
    @Inject(method = "pickupBlock", at = @At("HEAD"), cancellable = true)
    default void rsagi$protectWaterPickup(LivingEntity actor, LevelAccessor accessor, BlockPos pos, BlockState state, CallbackInfoReturnable<ItemStack> cir) {
        if (accessor instanceof Level level && (FlagshipProtection.blocked(level, pos, FlagshipProtection.currentTeam(actor))
                || FlagshipProtection.corridor(level, pos))) cir.setReturnValue(ItemStack.EMPTY);
    }

    @Inject(method = "placeLiquid", at = @At("HEAD"), cancellable = true)
    default void rsagi$protectWaterFill(LevelAccessor accessor, BlockPos pos, BlockState state, FluidState fluid, CallbackInfoReturnable<Boolean> cir) {
        if (accessor instanceof Level level && (FlagshipProtection.blocked(level, pos, FlagshipProtection.currentTeam(null))
                || FlagshipProtection.corridor(level, pos))) cir.setReturnValue(false);
    }

    @Redirect(method = "pickupBlock", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/LevelAccessor;setBlockAndUpdate(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Z"))
    default boolean rsagi$actorWaterPickup(LevelAccessor accessor, BlockPos changed, BlockState next,
            LivingEntity actor, LevelAccessor originalAccessor, BlockPos pos, BlockState original) {
        return FlagshipProtection.asTeam(FlagshipProtection.currentTeam(actor), () -> accessor.setBlockAndUpdate(changed, next));
    }
}
