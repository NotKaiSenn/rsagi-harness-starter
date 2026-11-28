package org.rsagi.server.mixin;

import net.minecraft.network.PacketProcessor;
import net.minecraft.server.MinecraftServer;
import org.rsagi.server.ServerGate;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** The barrier precedes both the vanilla packet queue and the complete server tick. */
@Mixin(value = MinecraftServer.class, remap = false)
public abstract class MinecraftServerMixin {
    @Shadow @Final private PacketProcessor packetProcessor;
    @Shadow protected abstract void tickConnection();
    @Unique private boolean rsagi$cycleAdmitted;

    @Inject(method = "processPacketsAndTick(Z)V", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$beforeCycle(boolean sprinting, CallbackInfo ci) {
        rsagi$cycleAdmitted = ServerGate.beforeCycle((MinecraftServer) (Object) this);
        if (!rsagi$cycleAdmitted) {
            // Dispatch guards restrict this drain to transport controls while the barrier is closed.
            packetProcessor.processQueuedPackets();
            tickConnection();
            ci.cancel();
        }
    }

    @Inject(method = "processPacketsAndTick(Z)V", at = @At("RETURN"), require = 1)
    private void rsagi$afterCycle(boolean sprinting, CallbackInfo ci) {
        if (rsagi$cycleAdmitted) ServerGate.afterCycle((MinecraftServer) (Object) this);
    }

    @Inject(method = "stopServer()V", at = @At("RETURN"), require = 1)
    private void rsagi$shutdown(CallbackInfo ci) {
        ServerGate.shutdown();
    }

    @Inject(method = "pollTask()Z", at = @At("HEAD"), cancellable = true, require = 1)
    private void rsagi$pauseTasks(CallbackInfoReturnable<Boolean> cir) {
        if (!ServerGate.allowTasks()) cir.setReturnValue(false);
    }
}
