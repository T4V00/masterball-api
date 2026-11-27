package dev.masterball.api.fabric;

import dev.masterball.api.card.CardInfo;
import dev.masterball.api.client.MasterballApiClient;
import dev.masterball.api.fabric.platform.FabricClientEventBridge;
import net.fabricmc.api.ClientModInitializer;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.minecraft.resources.ResourceLocation;

/** Fabric client entry point. */
public final class MasterballApiClientFabric implements ClientModInitializer {
    @Override
    public void onInitializeClient() {
        FabricClientEventBridge.install();
        // One model per card/pack without writing 12,800 JSON files: they all use the matching template
        ModelLoadingPlugin.register(ctx -> ctx.resolveModel().register(rc -> {
            ResourceLocation id = rc.id();
            if (!CardInfo.NS.equals(id.getNamespace()) || !id.getPath().startsWith("item/")) return null;
            ResourceLocation item = ResourceLocation.fromNamespaceAndPath(CardInfo.NS, id.getPath().substring(5));
            if (CardInfo.isCard(item)) return rc.getOrLoadModel(MasterballApiClient.CARD_MODEL);
            if (CardInfo.packTier(item) >= 0) return rc.getOrLoadModel(MasterballApiClient.PACK_MODEL);
            return null;
        }));
        MasterballApiClient.init();
    }
}
