package dev.masterball.api.neoforge;

import dev.masterball.api.MasterballApi;
import dev.masterball.api.client.MasterballApiClient;
import dev.masterball.api.client.images.ImageResourcePack;
import dev.masterball.api.neoforge.platform.NeoForgeClientEventBridge;
import dev.masterball.api.neoforge.platform.NeoForgeClientPlatform;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.common.NeoForge;

/**
 * NeoForge client entry point. The shared client init references registered items, which do not exist yet when this
 * constructor runs, so it is queued with {@link NeoForgeClientPlatform#onClientInit} and runs at the first client
 * registration event (after all registries are complete).
 */
@Mod(value = MasterballApi.MOD_ID, dist = Dist.CLIENT)
public final class MasterballApiNeoForgeClient {
    public MasterballApiNeoForgeClient(IEventBus modBus, ModContainer container) {
        // one model per card / pack (all with the card / pack template) served by the virtual image pack
        ImageResourcePack.serveItemModels = true;
        NeoForgeClientEventBridge.install(NeoForge.EVENT_BUS);
        NeoForgeClientPlatform.registerListeners(modBus);
        NeoForgeClientPlatform.onClientInit(MasterballApiClient::init);
    }
}
