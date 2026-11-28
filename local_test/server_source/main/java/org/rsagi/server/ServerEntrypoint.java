package org.rsagi.server;

import net.fabricmc.api.DedicatedServerModInitializer;

/** Runtime lifecycle is bound to the native server owner thread by mixins. */
public final class ServerEntrypoint implements DedicatedServerModInitializer {
    @Override
    public void onInitializeServer() {
        ServerGate.enable();
    }
}
