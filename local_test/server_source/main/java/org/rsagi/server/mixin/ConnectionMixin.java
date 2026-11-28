package org.rsagi.server.mixin;

import net.minecraft.network.Connection;
import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import org.rsagi.server.ServerGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Covers every decoded packet before its first handler, including asynchronous handlers. */
@Mixin(value = Connection.class, remap = false)
public abstract class ConnectionMixin {
    @Inject(method = "genericsFtw(Lnet/minecraft/network/protocol/Packet;Lnet/minecraft/network/PacketListener;)V",
            at = @At("HEAD"), cancellable = true, require = 1)
    private static void rsagi$admitPacket(Packet<?> packet, PacketListener listener, CallbackInfo ci) {
        if (!ServerGate.allowPacket(packet, listener)) ci.cancel();
    }
}
