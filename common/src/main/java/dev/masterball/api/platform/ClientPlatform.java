package dev.masterball.api.platform;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * Client-only loader services. Only touch this from client code (client initializer, screens, renderers).
 * Registration methods must be called during client initialization.
 */
public interface ClientPlatform {
    ClientPlatform INSTANCE = Services.load(ClientPlatform.class);

    // ------------------------------------------------------------------ network

    /** Handler for a server → client payload declared with {@link Net#s2c}; runs on the client thread. */
    <T extends CustomPacketPayload> void receive(CustomPacketPayload.Type<T> type, Consumer<T> handler);

    void send(CustomPacketPayload payload);

    /** Whether the server knows that payload (false on servers without the mod). */
    boolean canSend(CustomPacketPayload.Type<?> type);

    // ------------------------------------------------------------------ registration

    /** Registers a key binding (shown in Controls) and returns it. */
    KeyMapping registerKey(KeyMapping key);

    /** Renderer for an item whose model has "parent": "builtin/entity". */
    void itemRenderer(Item item, ItemRenderer renderer);

    void blockRenderType(RenderType type, Block... blocks);

    /**
     * Emissive faces for those blocks: in their block models, every element marked {@code "shade": false} is drawn at
     * full brightness whatever the world light (glow inlays, flames, lamp panes). Vanilla 1.21.1 models have no light
     * value per element; on Fabric this goes through the Fabric Renderer API (Indigo, Sodium...; nothing changes if no
     * renderer implements it), on NeoForge the quads get the maximum baked light (like an element's neoforge_data).
     * Item models are not affected.
     */
    void emissiveFaces(Block... blocks);

    <E extends Entity> void entityRenderer(EntityType<? extends E> type, EntityRendererProvider<E> provider);

    <E extends BlockEntity> void blockEntityRenderer(BlockEntityType<? extends E> type, BlockEntityRendererProvider<E> provider);

    /** Extra standalone models to load and bake (ids like "tcgshop:item/x"); read them back with {@link #extraModel}. */
    void extraModels(Collection<ResourceLocation> models);

    /** A model added with {@link #extraModels}, or null if it is missing. */
    @Nullable BakedModel extraModel(ResourceLocation id);

    /** Adds a render layer to both player renderers (default and slim). */
    void playerLayer(BiFunction<PlayerRenderer, EntityRendererProvider.Context,
            RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>>> factory);

    /** Listener for client resources (resource packs): runs at startup, on F3+T and on language changes. */
    void clientReloadListener(ResourceLocation id, ResourceManagerReloadListener listener);

    /** Draws a builtin/entity item. The pose is already in model space (0-1 cube). */
    @FunctionalInterface
    interface ItemRenderer {
        void render(ItemStack stack, ItemDisplayContext mode, PoseStack matrices, MultiBufferSource buffers, int light, int overlay);
    }
}
