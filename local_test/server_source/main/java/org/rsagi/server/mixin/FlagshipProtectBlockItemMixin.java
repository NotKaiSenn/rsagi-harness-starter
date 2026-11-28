package org.rsagi.server.mixin;

import net.minecraft.world.InteractionResult;
import net.minecraft.world.item.BlockItem;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.DoublePlantBlock;
import net.minecraft.world.level.block.AbstractBedBlock;
import net.minecraft.world.item.context.BlockPlaceContext;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.Redirect;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = BlockItem.class, remap = false)
public abstract class FlagshipProtectBlockItemMixin {
    @Shadow public abstract Block getBlock();
    @Shadow public abstract InteractionResult place(BlockPlaceContext context);

    @Redirect(method = "useOn", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/item/BlockItem;place(Lnet/minecraft/world/item/context/BlockPlaceContext;)Lnet/minecraft/world/InteractionResult;"))
    private InteractionResult rsagi$actorPlace(BlockItem item, BlockPlaceContext context) {
        return FlagshipProtection.asPlayer(context.getPlayer(), context.getItemInHand(), () -> place(context));
    }

    @Inject(method = "place", at = @At("HEAD"), cancellable = true)
    private void rsagi$protectPlacement(BlockPlaceContext context, CallbackInfoReturnable<InteractionResult> cir) {
        Block block = getBlock();
        boolean blocked = FlagshipProtection.placementBlocked(context.getLevel(), context.getClickedPos(), context.getPlayer());
        if (block instanceof DoorBlock || block instanceof DoublePlantBlock) {
            blocked |= FlagshipProtection.placementBlocked(context.getLevel(), context.getClickedPos().above(), context.getPlayer());
        }
        if (block instanceof AbstractBedBlock) {
            blocked |= FlagshipProtection.placementBlocked(context.getLevel(), context.getClickedPos().relative(context.getHorizontalDirection()), context.getPlayer());
        }
        if (blocked) cir.setReturnValue(InteractionResult.FAIL);
    }
}
