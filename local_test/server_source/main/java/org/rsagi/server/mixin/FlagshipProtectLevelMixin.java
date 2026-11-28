package org.rsagi.server.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = Level.class, remap = false)
public abstract class FlagshipProtectLevelMixin {
    @Inject(method = "setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z", at = @At("HEAD"), cancellable = true)
    private void rsagi$protectMutation(BlockPos pos, BlockState state, int flags, int recursion, CallbackInfoReturnable<Boolean> cir) {
        if (FlagshipProtection.mutationBlocked((Level) (Object) this, pos, state)) cir.setReturnValue(false);
    }

    @Redirect(method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;II)Z"))
    private boolean rsagi$actorDestroy(Level world, BlockPos changed, BlockState state, int flags, int recursion,
            BlockPos original, boolean drops, Entity actor, int originalRecursion) {
        return FlagshipProtection.asTeam(FlagshipProtection.currentTeam(actor), () -> world.setBlock(changed, state, flags, recursion));
    }

    @Inject(method = "destroyBlock(Lnet/minecraft/core/BlockPos;ZLnet/minecraft/world/entity/Entity;I)Z", at = @At("HEAD"), cancellable = true)
    private void rsagi$protectDestruction(BlockPos pos, boolean drops, Entity actor, int recursion, CallbackInfoReturnable<Boolean> cir) {
        if (FlagshipProtection.blocked((Level) (Object) this, pos, FlagshipProtection.currentTeam(actor))
                || FlagshipProtection.corridor((Level) (Object) this, pos)) cir.setReturnValue(false);
    }
}
