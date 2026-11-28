package org.rsagi.server.mixin;

import net.minecraft.network.PacketListener;
import net.minecraft.server.network.ServerCommonPacketListenerImpl;
import org.rsagi.server.ServerGate;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

@Mixin(value = ServerCommonPacketListenerImpl.class, remap = false)
public abstract class ServerCommonPacketListenerMixin {

    @Inject(method = "handleKeepAlive(Lnet/minecraft/network/protocol/common/ServerboundKeepAlivePacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleKeepAlive(net.minecraft.network.protocol.common.ServerboundKeepAlivePacket packet, CallbackInfo ci) {
        if (!ServerGate.allowPacket(packet, (PacketListener) this)) ci.cancel();
    }

    @Inject(method = "handlePong(Lnet/minecraft/network/protocol/common/ServerboundPongPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handlePong(net.minecraft.network.protocol.common.ServerboundPongPacket packet, CallbackInfo ci) {
        if (!ServerGate.allowPacket(packet, (PacketListener) this)) ci.cancel();
    }

    @Inject(method = "handleCustomPayload(Lnet/minecraft/network/protocol/common/ServerboundCustomPayloadPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleCustomPayload(net.minecraft.network.protocol.common.ServerboundCustomPayloadPacket packet, CallbackInfo ci) {
        if (!ServerGate.allowPacket(packet, (PacketListener) this)) ci.cancel();
    }

    @Inject(method = "handleCustomClickAction(Lnet/minecraft/network/protocol/common/ServerboundCustomClickActionPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleCustomClickAction(net.minecraft.network.protocol.common.ServerboundCustomClickActionPacket packet, CallbackInfo ci) {
        if (!ServerGate.allowPacket(packet, (PacketListener) this)) ci.cancel();
    }

    @Inject(method = "handleResourcePackResponse(Lnet/minecraft/network/protocol/common/ServerboundResourcePackPacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleResourcePackResponse(net.minecraft.network.protocol.common.ServerboundResourcePackPacket packet, CallbackInfo ci) {
        if (!ServerGate.allowPacket(packet, (PacketListener) this)) ci.cancel();
    }

    @Inject(method = "handleCookieResponse(Lnet/minecraft/network/protocol/cookie/ServerboundCookieResponsePacket;)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$handleCookieResponse(net.minecraft.network.protocol.cookie.ServerboundCookieResponsePacket packet, CallbackInfo ci) {
        if (!ServerGate.allowPacket(packet, (PacketListener) this)) ci.cancel();
    }
}
