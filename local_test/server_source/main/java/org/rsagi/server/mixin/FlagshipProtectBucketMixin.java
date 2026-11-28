package org.rsagi.server.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.BucketItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.LevelAccessor;
import net.minecraft.world.level.block.BucketPickup;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = BucketItem.class, remap = false)
public abstract class FlagshipProtectBucketMixin {
    @Inject(method = "emptyContents", at = @At("HEAD"), cancellable = true)
    private void rsagi$protectEmpty(LivingEntity actor, Level level, BlockPos pos, BlockHitResult hit, CallbackInfoReturnable<Boolean> cir) {
        if (FlagshipProtection.placementBlocked(level, pos, actor)) cir.setReturnValue(false);
    }

    @Redirect(method = "use", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/BucketItem;emptyContents(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/phys/BlockHitResult;)Z"))
    private boolean rsagi$actorEmpty(BucketItem bucket, LivingEntity actor, Level level, BlockPos pos, BlockHitResult hit) {
        return FlagshipProtection.asTeam(FlagshipProtection.team(actor), () -> bucket.emptyContents(actor, level, pos, hit));
    }

    @Redirect(method = "use", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/BucketPickup;pickupBlock(Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/level/LevelAccessor;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;)Lnet/minecraft/world/item/ItemStack;"))
    private ItemStack rsagi$protectFill(BucketPickup pickup, LivingEntity actor, LevelAccessor accessor, BlockPos pos, BlockState state) {
        if (accessor instanceof Level level && (FlagshipProtection.blocked(level, pos, FlagshipProtection.team(actor)) || FlagshipProtection.corridor(level, pos))) return ItemStack.EMPTY;
        return FlagshipProtection.asTeam(FlagshipProtection.team(actor), () -> pickup.pickupBlock(actor, accessor, pos, state));
    }
}
