package dev.masterball.api.fabric;

import dev.masterball.api.MasterballApi;
import dev.masterball.api.fabric.platform.FabricEventBridge;
import net.fabricmc.api.ModInitializer;

/** Fabric entry point: hooks Fabric's events into the shared platform layer, then runs the shared init. */
public final class MasterballApiFabric implements ModInitializer {
    @Override
    public void onInitialize() {
        FabricEventBridge.install();
        MasterballApi.init();
    }
}
