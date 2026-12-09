package dev.masterball.api.neoforge.platform;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.masterball.api.MasterballApi;
import dev.masterball.api.client.images.ImagePackProvider;
import dev.masterball.api.platform.ClientPlatform;
import net.minecraft.client.KeyMapping;
import net.minecraft.client.Minecraft;
import net.minecraft.client.model.PlayerModel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.AbstractClientPlayer;
import net.minecraft.client.renderer.BlockEntityWithoutLevelRenderer;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.BlockModelShaper;
import net.minecraft.client.renderer.blockentity.BlockEntityRendererProvider;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.client.renderer.entity.player.PlayerRenderer;
import net.minecraft.client.resources.PlayerSkin;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.client.resources.model.ModelManager;
import net.minecraft.client.resources.model.ModelResourceLocation;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.server.packs.resources.ResourceManagerReloadListener;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.entity.BlockEntityType;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.event.lifecycle.FMLClientSetupEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.ModelEvent;
import net.neoforged.neoforge.client.event.RegisterClientReloadListenersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.extensions.common.IClientItemExtensions;
import net.neoforged.neoforge.client.extensions.common.RegisterClientExtensionsEvent;
import net.neoforged.neoforge.event.AddPackFindersEvent;
import net.neoforged.neoforge.network.PacketDistributor;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.IdentityHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiFunction;
import java.util.function.Consumer;

/**
 * NeoForge client services. Registrations are stored and applied by the matching NeoForge mod-bus events.
 *
 * <p>Client init code (this API's and dependent mods') references registered items, so it cannot run in a client
 * mod constructor (that runs before registration). Mods queue it with {@link #onClientInit}; the queued tasks run
 * once, on the client thread, at the first client registration event (RegisterClientExtensionsEvent normally, which
 * NeoForge fires from the Minecraft constructor after all registries are complete), before stored registrations are applied.
 */
public final class NeoForgeClientPlatform implements ClientPlatform {
    private record EntityRendererEntry<E extends Entity>(EntityType<? extends E> type, EntityRendererProvider<E> provider) {
        void apply(EntityRenderersEvent.RegisterRenderers event) { event.registerEntityRenderer(type, provider); }
    }

    private record BlockEntityRendererEntry<E extends BlockEntity>(BlockEntityType<? extends E> type, BlockEntityRendererProvider<E> provider) {
        void apply(EntityRenderersEvent.RegisterRenderers event) { event.registerBlockEntityRenderer(type, provider); }
    }

    private record RenderTypeEntry(RenderType type, Block[] blocks) {
        void apply() { for (Block b : blocks) ItemBlockRenderTypes.setRenderLayer(b, type); }
    }

    private static final List<Runnable> CLIENT_INIT = new ArrayList<>();
    private static boolean clientInitDone;

    private static final List<KeyMapping> KEYS = new ArrayList<>();
    private static final Map<ItemRenderer, List<Item>> ITEM_RENDERERS = new IdentityHashMap<>();
    private static final List<RenderTypeEntry> RENDER_TYPES = new ArrayList<>();
    private static boolean renderTypesApplied;
    private static final List<EntityRendererEntry<?>> ENTITY_RENDERERS = new ArrayList<>();
    private static final List<BlockEntityRendererEntry<?>> BLOCK_ENTITY_RENDERERS = new ArrayList<>();
    private static final Set<ResourceLocation> EXTRA_MODELS = new LinkedHashSet<>();
    private static final Set<Block> EMISSIVE_BLOCKS = new LinkedHashSet<>();
    private static final List<BiFunction<PlayerRenderer, EntityRendererProvider.Context,
            RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>>>> PLAYER_LAYERS = new ArrayList<>();
    private static final List<ResourceManagerReloadListener> RELOAD_LISTENERS = new ArrayList<>();

    /**
     * NeoForge registration events that already fired. Fabric accepts registrations at any time; here a registration
     * made after its event would be lost (once-only events) or wait for the next resource reload (per-reload events),
     * so it is logged instead of disappearing silently.
     */
    private static final Set<String> FIRED = java.util.concurrent.ConcurrentHashMap.newKeySet();

    private static void fired(String event) { FIRED.add(event); }

    /** Warns when {@code what} is registered after its once-only NeoForge event: it will never be applied. */
    private static void checkLate(String event, String what) {
        if (FIRED.contains(event))
            MasterballApi.LOGGER.warn("{} registered after NeoForge's {} already fired; it is ignored on NeoForge (register it from client init)",
                    what, event, new IllegalStateException("late client registration"));
    }

    /** Warns when {@code what} is registered after its per-reload NeoForge event: it applies from the next resource reload. */
    private static void checkLateReload(String event, String what) {
        if (FIRED.contains(event))
            MasterballApi.LOGGER.warn("{} registered after NeoForge's {} already fired; it applies from the next resource reload (register it from client init)",
                    what, event);
    }

    /**
     * Queues client init code (call it from a {@code @Mod(dist = Dist.CLIENT)} constructor). It runs once, before any
     * client registration is applied, when every registry is complete. If client init already ran, it runs now.
     */
    public static void onClientInit(Runnable task) {
        boolean runNow;
        synchronized (CLIENT_INIT) {
            runNow = clientInitDone;
            if (!runNow) CLIENT_INIT.add(task);
        }
        if (runNow) task.run();
    }

    private static void runClientInit() {
        List<Runnable> tasks;
        synchronized (CLIENT_INIT) {
            if (clientInitDone) return;
            clientInitDone = true;
            tasks = List.copyOf(CLIENT_INIT);
            CLIENT_INIT.clear();
        }
        MasterballApi.LOGGER.debug("Running {} client init task(s)", tasks.size());
        tasks.forEach(Runnable::run);
    }

    /** Called by the client mod constructor. */
    public static void registerListeners(IEventBus modBus) {
        modBus.addListener(AddPackFindersEvent.class, event -> {
            // the virtual card image pack (required, always enabled, on top), like the Fabric ResourcePackManagerMixin
            if (event.getPackType() == PackType.CLIENT_RESOURCES) event.addRepositorySource(new ImagePackProvider());
        });
        modBus.addListener(RegisterClientExtensionsEvent.class, event -> {
            runClientInit();
            fired("RegisterClientExtensionsEvent");
            synchronized (ITEM_RENDERERS) {
                for (Map.Entry<ItemRenderer, List<Item>> e : ITEM_RENDERERS.entrySet())
                    event.registerItem(extensions(e.getKey()), e.getValue().toArray(Item[]::new));
            }
        });
        modBus.addListener(RegisterClientReloadListenersEvent.class, event -> {
            runClientInit();
            fired("RegisterClientReloadListenersEvent");
            synchronized (RELOAD_LISTENERS) {
                for (ResourceManagerReloadListener l : RELOAD_LISTENERS) event.registerReloadListener(l);
            }
        });
        modBus.addListener(EntityRenderersEvent.RegisterRenderers.class, event -> {
            runClientInit();
            fired("EntityRenderersEvent.RegisterRenderers");
            synchronized (ENTITY_RENDERERS) {
                for (EntityRendererEntry<?> e : ENTITY_RENDERERS) e.apply(event);
                for (BlockEntityRendererEntry<?> e : BLOCK_ENTITY_RENDERERS) e.apply(event);
            }
        });
        modBus.addListener(RegisterKeyMappingsEvent.class, event -> {
            runClientInit();
            fired("RegisterKeyMappingsEvent");
            synchronized (KEYS) {
                for (KeyMapping k : KEYS) event.register(k);
            }
        });
        modBus.addListener(ModelEvent.RegisterAdditional.class, event -> {
            runClientInit();
            fired("ModelEvent.RegisterAdditional");
            synchronized (EXTRA_MODELS) {
                for (ResourceLocation id : EXTRA_MODELS) event.register(ModelResourceLocation.standalone(id));
            }
        });
        modBus.addListener(ModelEvent.ModifyBakingResult.class, event -> {
            runClientInit();
            List<Block> blocks;
            synchronized (EMISSIVE_BLOCKS) { blocks = List.copyOf(EMISSIVE_BLOCKS); }
            Map<ModelResourceLocation, BakedModel> models = event.getModels();
            Map<BakedModel, BakedModel> wrapped = new IdentityHashMap<>(); // states sharing a model share its wrapper
            for (Block b : blocks)
                for (BlockState s : b.getStateDefinition().getPossibleStates())
                    models.computeIfPresent(BlockModelShaper.stateToModelLocation(s), (id, m) -> m instanceof NeoForgeEmissiveModel ? m
                            : wrapped.computeIfAbsent(m, NeoForgeEmissiveModel::new));
        });
        modBus.addListener(EntityRenderersEvent.AddLayers.class, NeoForgeClientPlatform::addLayers);
        modBus.addListener(FMLClientSetupEvent.class, event -> event.enqueueWork(() -> {
            runClientInit();
            List<RenderTypeEntry> entries;
            synchronized (RENDER_TYPES) {
                renderTypesApplied = true;
                entries = List.copyOf(RENDER_TYPES);
            }
            entries.forEach(RenderTypeEntry::apply);
        }));
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private static void addLayers(EntityRenderersEvent.AddLayers event) {
        runClientInit();
        fired("EntityRenderersEvent.AddLayers");
        synchronized (PLAYER_LAYERS) {
            for (PlayerSkin.Model skin : event.getSkins()) {
                EntityRenderer<? extends Player> renderer = event.getSkin(skin);
                if (!(renderer instanceof PlayerRenderer player)) continue;
                for (var factory : PLAYER_LAYERS) player.addLayer((RenderLayer) factory.apply(player, event.getContext()));
            }
        }
    }

    private static IClientItemExtensions extensions(ItemRenderer renderer) {
        return new IClientItemExtensions() {
            private BlockEntityWithoutLevelRenderer bewlr;

            @Override
            public BlockEntityWithoutLevelRenderer getCustomRenderer() {
                if (bewlr == null) {
                    Minecraft mc = Minecraft.getInstance();
                    bewlr = new BlockEntityWithoutLevelRenderer(mc.getBlockEntityRenderDispatcher(), mc.getEntityModels()) {
                        @Override
                        public void renderByItem(ItemStack stack, ItemDisplayContext mode, PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
                            renderer.render(stack, mode, pose, buffers, light, overlay);
                        }

                        @Override
                        public void onResourceManagerReload(ResourceManager manager) {} // nothing vanilla to reload here
                    };
                }
                return bewlr;
            }
        };
    }

    // ------------------------------------------------------------------ network

    @Override
    @SuppressWarnings("unchecked")
    public <T extends CustomPacketPayload> void receive(CustomPacketPayload.Type<T> type, Consumer<T> handler) {
        NeoForgeNet.CLIENT_HANDLERS.put(type, payload -> handler.accept((T) payload));
    }

    /** 0.4.1: a server without this mod's channel is skipped instead of throwing on the client. */
    @Override
    public void send(CustomPacketPayload payload) {
        if (canSend(payload.type())) PacketDistributor.sendToServer(payload);
    }

    @Override
    public boolean canSend(CustomPacketPayload.Type<?> type) {
        ClientPacketListener connection = Minecraft.getInstance().getConnection();
        return connection != null && connection.hasChannel(type);
    }

    // ------------------------------------------------------------------ registration

    @Override
    public KeyMapping registerKey(KeyMapping key) {
        checkLate("RegisterKeyMappingsEvent", "Key mapping " + key.getName());
        synchronized (KEYS) { KEYS.add(key); }
        return key;
    }

    @Override
    public void itemRenderer(Item item, ItemRenderer renderer) {
        checkLate("RegisterClientExtensionsEvent", "Item renderer for " + item);
        synchronized (ITEM_RENDERERS) { ITEM_RENDERERS.computeIfAbsent(renderer, r -> new ArrayList<>()).add(item); }
    }

    @Override
    public void blockRenderType(RenderType type, Block... blocks) {
        RenderTypeEntry entry = new RenderTypeEntry(type, blocks.clone());
        boolean now;
        synchronized (RENDER_TYPES) {
            now = renderTypesApplied;
            if (!now) RENDER_TYPES.add(entry);
        }
        if (now) entry.apply();
    }

    @Override
    public void emissiveFaces(Block... blocks) {
        synchronized (EMISSIVE_BLOCKS) { EMISSIVE_BLOCKS.addAll(List.of(blocks)); }
    }

    @Override
    public <E extends Entity> void entityRenderer(EntityType<? extends E> type, EntityRendererProvider<E> provider) {
        checkLate("EntityRenderersEvent.RegisterRenderers", "Entity renderer for " + type);
        synchronized (ENTITY_RENDERERS) { ENTITY_RENDERERS.add(new EntityRendererEntry<>(type, provider)); }
    }

    @Override
    public <E extends BlockEntity> void blockEntityRenderer(BlockEntityType<? extends E> type, BlockEntityRendererProvider<E> provider) {
        checkLate("EntityRenderersEvent.RegisterRenderers", "Block entity renderer for " + type);
        synchronized (ENTITY_RENDERERS) { BLOCK_ENTITY_RENDERERS.add(new BlockEntityRendererEntry<>(type, provider)); }
    }

    @Override
    public void extraModels(Collection<ResourceLocation> models) {
        checkLateReload("ModelEvent.RegisterAdditional", "Extra models " + models);
        synchronized (EXTRA_MODELS) { EXTRA_MODELS.addAll(models); }
    }

    @Override
    public @Nullable BakedModel extraModel(ResourceLocation id) {
        ModelManager manager = Minecraft.getInstance().getModelManager();
        BakedModel model = manager.getModel(ModelResourceLocation.standalone(id));
        return model == null || model == manager.getMissingModel() ? null : model;
    }

    @Override
    public void playerLayer(BiFunction<PlayerRenderer, EntityRendererProvider.Context,
            RenderLayer<AbstractClientPlayer, PlayerModel<AbstractClientPlayer>>> factory) {
        checkLateReload("EntityRenderersEvent.AddLayers", "A player render layer");
        synchronized (PLAYER_LAYERS) { PLAYER_LAYERS.add(factory); }
    }

    @Override
    public void clientReloadListener(ResourceLocation id, ResourceManagerReloadListener listener) {
        checkLate("RegisterClientReloadListenersEvent", "Client reload listener " + id);
        synchronized (RELOAD_LISTENERS) { RELOAD_LISTENERS.add(listener); }
    }
}
