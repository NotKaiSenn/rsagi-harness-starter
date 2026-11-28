package org.rsagi.server.mixin;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ServerExplosion;
import org.rsagi.server.flagship.FlagshipProtection;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Redirect;

@Mixin(value = ServerExplosion.class, remap = false)
public abstract class FlagshipProtectExplosionMixin {
    @Shadow protected abstract void interactWithBlocks(List<BlockPos> positions);

    @Redirect(method = "explode", at = @At(value = "INVOKE", target = "Lnet/minecraft/world/level/ServerExplosion;interactWithBlocks(Ljava/util/List;)V"))
    private void rsagi$protectExplosion(ServerExplosion explosion, List<BlockPos> positions) {
        String actor = FlagshipProtection.explosionActor(explosion);
        List<BlockPos> allowed = new ArrayList<>(positions);
        allowed.removeIf(pos -> FlagshipProtection.blocked(explosion.level(), pos, actor) || FlagshipProtection.corridor(explosion.level(), pos));
        FlagshipProtection.asTeam(actor, () -> {
            interactWithBlocks(allowed);
            return null;
        });
    }
}
