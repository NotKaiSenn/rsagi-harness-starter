package org.rsagi.server.mixin;

import net.minecraft.world.entity.EntitySpawnReason;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.entity.vehicle.minecart.AbstractMinecart;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

@Mixin(value = AbstractMinecart.class, remap = false)
public abstract class FlagshipProtectMinecartMixin {
    @Inject(method = "createMinecart", at = @At("RETURN"), cancellable = true)
    private static <T extends AbstractMinecart> void rsagi$protectCartItem(Level level, double x, double y, double z, EntityType<T> type, EntitySpawnReason reason, ItemStack stack, Player player, CallbackInfoReturnable<T> cir) {
        if (cir.getReturnValue() != null && FlagshipProtection.blockerSpawn(cir.getReturnValue())) cir.setReturnValue(null);
    }
}
