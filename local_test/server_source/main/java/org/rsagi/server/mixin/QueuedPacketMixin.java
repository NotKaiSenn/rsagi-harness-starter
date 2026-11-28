package org.rsagi.server.mixin;

import net.minecraft.network.PacketListener;
import net.minecraft.network.protocol.Packet;
import org.rsagi.server.ServerGate;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** Rechecks packets scheduled before the barrier was armed. */
@Mixin(targets = "net.minecraft.network.PacketProcessor$ListenerAndPacket", remap = false)
public abstract class QueuedPacketMixin {
    @Shadow @Final private PacketListener listener;
    @Shadow @Final private Packet<?> packet;

    @Inject(method = "handle()V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$admitQueuedPacket(CallbackInfo ci) {
        if (!ServerGate.allowPacket(packet, listener)) ci.cancel();
    }
}
