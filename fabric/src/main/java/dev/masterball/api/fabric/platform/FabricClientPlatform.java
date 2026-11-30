package dev.masterball.api.fabric.platform;

import dev.masterball.api.platform.ClientPlatform;
import net.fabricmc.fabric.api.blockrenderlayer.v1.BlockRenderLayerMap;
import net.fabricmc.fabric.api.client.keybinding.v1.KeyBindingHelper;
import net.fabricmc.fabric.api.client.model.loading.v1.FabricBakedModelManager;
import net.fabricmc.fabric.api.client.model.loading.v1.ModelLoadingPlugin;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.fabricmc.fabric.api.client.rendering.v1.BuiltinItemRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.EntityRendererRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.LivingEntityFeatureRendererRegistrationCallback;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.fabric.api.resource.SimpleSynchronousResourceReloadListener;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.blockentity.BlockEntityRenderers;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;

public final class FabricClientPlatform implements ClientPlatform {
    @Override
    public <T extends CustomPacketPayload> void receive(CustomPacketPayload.Type<T> type, Consumer<T> handler) {
        // Fabric already calls play receivers on the client thread
        ClientPlayNetworking.registerGlobalReceiver(type, (payload, ctx) -> handler.accept(payload));
    }

    @Override public void send(CustomPacketPayload payload) { ClientPlayNetworking.send(payload); }

    @Override public boolean canSend(CustomPacketPayload.Type<?> type) { return ClientPlayNetworking.canSend(type); }

    @Override public KeyMapping registerKey(KeyMapping key) { return KeyBindingHelper.registerKeyBinding(key); }

    @Override
    public void itemRenderer(Item item, ItemRenderer renderer) {
        BuiltinItemRendererRegistry.INSTANCE.register(item, renderer::render);
    }

    @Override public void blockRenderType(RenderType type, Block... blocks) { BlockRenderLayerMap.INSTANCE.putBlocks(type, blocks); }

    @Override
    public void emissiveFaces(Block... blocks) {
        // the top-level (block state) models of every state of those blocks get the emissive wrapper after baking
        Set<ModelResourceLocation> ids = new HashSet<>();
        for (Block b : blocks)
            for (BlockState s : b.getStateDefinition().getPossibleStates()) ids.add(BlockModelShaper.stateToModelLocation(s));
        ModelLoadingPlugin.register(ctx -> ctx.modifyModelAfterBake().register((model, c) -> {
            ModelResourceLocation id = c.topLevelId();
            return id != null && ids.contains(id) ? FabricEmissiveModel.wrap(model) : model;
        }));
    }

    @Override
    public <E extends Entity> void entityRenderer(EntityType<? extends E> type, EntityRendererProvider<E> provider) {
        EntityRendererRegistry.register(type, provider);
    }

    @Override
    public <E extends BlockEntity> void blockEntityRenderer(BlockEntityType<? extends E> type, BlockEntityRendererProvider<E> provider) {
        BlockEntityRenderers.register(type, provider);
    }

    @Override
    public void extraModels(Collection<ResourceLocation> models) {
        List<ResourceLocation> copy = List.copyOf(models);
        ModelLoadingPlugin.register(ctx -> ctx.addModels(copy));
    }

    @Override
    public @Nullable BakedModel extraModel(ResourceLocation id) {
        return ((FabricBakedModelManager) Minecraft.getInstance().getModelManager()).getModel(id);
    }

    @Override
    @SuppressWarnings({"unchecked", "rawtypes"})
    public void playerLayer(BiFunction<PlayerRenderer, EntityRendererProvider.Context,
            RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>>> factory) {
        LivingEntityFeatureRendererRegistrationCallback.EVENT.register((entityType, renderer, helper, context) -> {
            if (renderer instanceof PlayerRenderer player) helper.register((RenderLayer) factory.apply(player, context));
        });
    }

    @Override
    public void clientReloadListener(ResourceLocation id, ResourceManagerReloadListener listener) {
        ResourceManagerHelper.get(PackType.CLIENT_RESOURCES).registerReloadListener(new SimpleSynchronousResourceReloadListener() {
            @Override public ResourceLocation getFabricId() { return id; }

            @Override public void onResourceManagerReload(ResourceManager manager) { listener.onResourceManagerReload(manager); }
        });
    }
}
