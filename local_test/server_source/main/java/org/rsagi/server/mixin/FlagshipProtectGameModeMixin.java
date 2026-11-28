package org.rsagi.server.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.level.ServerPlayerGameMode;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.context.UseOnContext;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = ServerPlayerGameMode.class, remap = false)
public abstract class FlagshipProtectGameModeMixin {
    @Shadow protected ServerLevel level;
    @Shadow protected ServerPlayer player;

    @Inject(method = "destroyBlock(Lnet/minecraft/core/BlockPos;)Z", at = @At("HEAD"), cancellable = true)
    private void rsagi$protectBreak(BlockPos pos, CallbackInfoReturnable<Boolean> cir) {
        if (FlagshipProtection.blocked(level, pos, FlagshipProtection.team(player)) || FlagshipProtection.corridor(level, pos)) cir.setReturnValue(false);
    }

    @Redirect(method = "destroyBlock", at = @At(value = "INVOKE", target = "Lnet/minecraft/server/level/ServerLevel;removeBlock(Lnet/minecraft/core/BlockPos;Z)Z"))
    private boolean rsagi$actorBreak(ServerLevel world, BlockPos pos, boolean moving) {
        return FlagshipProtection.asPlayer(player, null, () -> world.removeBlock(pos, moving));
    }

    @Redirect(method = "destroyBlock", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/Block;playerWillDestroy(Lnet/minecraft/world/level/Level;Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/entity/player/Player;)Lnet/minecraft/world/level/block/state/BlockState;"))
    private BlockState rsagi$actorWillDestroy(Block block, Level world, BlockPos pos, BlockState state, Player actor) {
        return FlagshipProtection.asPlayer(actor, null, () -> block.playerWillDestroy(world, pos, state, actor));
    }

    @Redirect(method = "useItem", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;use(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/InteractionHand;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult rsagi$actorUse(ItemStack stack, Level world, Player actor, InteractionHand hand) {
        return FlagshipProtection.asPlayer(actor, stack, () -> stack.use(world, actor, hand));
    }

    @Redirect(method = "useItemOn", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/ItemStack;useOn(Lnet/minecraft/world/item/context/UseOnContext;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult rsagi$actorUseOn(ItemStack stack, UseOnContext context) {
        return FlagshipProtection.asPlayer(context.getPlayer(), stack, () -> stack.useOn(context));
    }

    @Redirect(method = "useItemOn", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;useItemOn(Lnet/minecraft/world/item/ItemStack;Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/InteractionHand;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult rsagi$actorBlockItem(BlockState state, ItemStack stack, Level world, Player actor, InteractionHand hand, BlockHitResult hit) {
        return FlagshipProtection.asPlayer(actor, stack, () -> state.useItemOn(stack, world, actor, hand, hit));
    }

    @Redirect(method = "useItemOn", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/block/state/BlockState;useWithoutItem(Lnet/minecraft/world/level/Level;Lnet/minecraft/world/entity/player/Player;Lnet/minecraft/world/phys/BlockHitResult;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult rsagi$actorBlock(BlockState state, Level world, Player actor, BlockHitResult hit) {
        return FlagshipProtection.asPlayer(actor, null, () -> state.useWithoutItem(world, actor, hit));
    }
}
