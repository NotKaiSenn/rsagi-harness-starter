package org.rsagi.server.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Explosion;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.TntBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = TntBlock.class, remap = false)
public abstract class FlagshipProtectTntMixin {
    @Inject(method = "prime(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/entity/LivingEntity;Lnet/minecraft/world/item/ItemStack;)Z", at = @At("HEAD"), cancellable = true)
    private static void rsagi$protectTntPrime(Level level, BlockPos pos, LivingEntity actor, ItemStack stack, CallbackInfoReturnable<Boolean> cir) {
        if (FlagshipProtection.blocked(level, pos, FlagshipProtection.currentTeam(actor)) || FlagshipProtection.corridor(level, pos)) cir.setReturnValue(false);
    }

    @Inject(method = "wasExploded", at = @At("HEAD"), cancellable = true)
    private void rsagi$protectTntChain(ServerLevel level, BlockPos pos, Explosion explosion, CallbackInfo ci) {
        if (FlagshipProtection.blocked(level, pos, FlagshipProtection.currentTeam(explosion.getIndirectSourceEntity()))
                || FlagshipProtection.corridor(level, pos)) ci.cancel();
    }

    @Redirect(method = "onProjectileHit", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;removeBlock(Lnet/minecraft/core/BlockPos;Z)Z"))
    private boolean rsagi$actorTntProjectile(Level level, BlockPos pos, boolean moving,
            Level originalLevel, BlockState state, BlockHitResult hit, Projectile projectile) {
        return FlagshipProtection.asTeam(FlagshipProtection.team(projectile), () -> level.removeBlock(pos, moving));
    }

    @Redirect(method = "useItemOn", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/Level;setBlock(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;I)Z"))
    private boolean rsagi$actorTntIgnition(Level level, BlockPos pos, BlockState next, int flags,
            ItemStack stack, BlockState original, Level originalLevel, BlockPos originalPos, Player player, InteractionHand hand, BlockHitResult hit) {
        return FlagshipProtection.asPlayer(player, stack, () -> level.setBlock(pos, next, flags));
    }
}
