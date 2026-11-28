package org.rsagi.server.mixin;

import net.minecraft.world.entity.decoration.ArmorStand;
import net.minecraft.world.item.ArmorStandItem;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

@Mixin(value = ArmorStandItem.class, remap = false)
public abstract class FlagshipProtectArmorStandMixin {
    @ModifyVariable(method = "useOn", at = @At("STORE"), ordinal = 0)
    private ArmorStand rsagi$protectStandItem(ArmorStand entity) {
        return entity != null && FlagshipProtection.blockerSpawn(entity) ? null : entity;
    }
}
