package org.rsagi.server.mixin;

import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.boat.AbstractBoat;
import net.minecraft.world.item.BoatItem;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.HitResult;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = BoatItem.class, remap = false)
public abstract class FlagshipProtectBoatItemMixin {
    @Inject(method = "getBoat", at = @At("RETURN"), cancellable = true)
    private void rsagi$protectBoatItem(Level level, HitResult hit, ItemStack stack, Player player, CallbackInfoReturnable<AbstractBoat> cir) {
        if (cir.getReturnValue() != null && FlagshipProtection.blockerSpawn(cir.getReturnValue())) cir.setReturnValue(null);
    }
}
