package org.rsagi.server.mixin;

import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.players.PlayerList;
import org.rsagi.server.ServerGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = PlayerList.class, remap = false)
public abstract class PlayerListMixin {
    @Inject(method = "placeNewPlayer(Lnet/minecraft/network/Connection;Lnet/minecraft/server/level/ServerPlayer;Lnet/minecraft/server/network/CommonListenerCookie;)V",
            at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$freezeRoster(Connection connection, ServerPlayer player, CommonListenerCookie cookie, CallbackInfo ci) {
        if (ServerGate.rejectConnection(connection)) {
            connection.disconnect(Component.literal("RSAGI episode roster is locked"));
            ci.cancel();
        }
    }
}
