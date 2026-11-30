package dev.masterball.api.fabric.platform;

import com.mojang.serialization.Codec;
import dev.masterball.api.platform.Platform;
import dev.masterball.api.platform.PlayerData;
import net.fabricmc.api.EnvType;
import net.fabricmc.fabric.api.attachment.v1.AttachmentRegistry;
import net.fabricmc.fabric.api.attachment.v1.AttachmentType;
import net.fabricmc.fabric.api.biome.v1.BiomeModificationContext;
import net.fabricmc.fabric.api.biome.v1.BiomeModifications;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectionContext;
import net.fabricmc.fabric.api.biome.v1.BiomeSelectors;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.fabricmc.fabric.api.object.builder.v1.entity.FabricDefaultAttributeRegistry;
import net.fabricmc.fabric.api.resource.IdentifiableResourceReloadListener;
import net.fabricmc.fabric.api.resource.ResourceManagerHelper;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.PackType;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.server.packs.resources.ResourceManager;
import net.minecraft.util.profiling.ProfilerFiller;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.SpawnPlacementType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.Predicate;
import java.util.function.Supplier;

public final class FabricPlatform implements Platform {
    @Override public String loader() { return "fabric"; }

    @Override public Path configDir() { return FabricLoader.getInstance().getConfigDir(); }

    @Override public Path gameDir() { return FabricLoader.getInstance().getGameDir(); }

    @Override public boolean isModLoaded(String modId) { return FabricLoader.getInstance().isModLoaded(modId); }

    @Override public boolean isClient() { return FabricLoader.getInstance().getEnvironmentType() == EnvType.CLIENT; }

    @Override
    public Collection<net.minecraft.server.level.ServerPlayer> trackingPlayers(net.minecraft.world.entity.Entity entity) {
        return net.fabricmc.fabric.api.networking.v1.PlayerLookup.tracking(entity);
    }

    @Override
    public Optional<Path> modFile(String modId, String path) {
        return FabricLoader.getInstance().getModContainer(modId).flatMap(c -> c.findPath(path));
    }

    /** 0.4.0: what fabric-registry-sync's RegistrySyncManager.createAndPopulateRegistryMap puts in the sync map. */
    @Override
    public boolean registryIdsSynced(ResourceKey<? extends net.minecraft.core.Registry<?>> registry) {
        var holder = net.fabricmc.fabric.api.event.registry.RegistryAttributeHolder.get(registry);
        return holder.hasAttribute(net.fabricmc.fabric.api.event.registry.RegistryAttribute.SYNCED)
                && holder.hasAttribute(net.fabricmc.fabric.api.event.registry.RegistryAttribute.MODDED);
    }

    @Override public CreativeModeTab.Builder creativeTab() { return FabricItemGroup.builder(); }

    @Override
    public <T extends LivingEntity> void entityAttributes(EntityType<T> type, AttributeSupplier.Builder attributes) {
        FabricDefaultAttributeRegistry.register(type, attributes);
    }

    @Override
    public <T extends Mob> void spawnPlacement(EntityType<T> type, SpawnPlacementType placement, Heightmap.Types heightmap,
                                               SpawnPlacements.SpawnPredicate<T> predicate) {
        SpawnPlacements.register(type, placement, heightmap, predicate);
    }

    private static Predicate<BiomeSelectionContext> selector(BiomeFilter where) {
        return where.tag() == null ? BiomeSelectors.foundInOverworld() : BiomeSelectors.tag(where.tag());
    }

    @Override
    public void addSpawn(BiomeFilter where, MobCategory category, EntityType<?> type, int weight, int minGroup, int maxGroup) {
        BiomeModifications.addSpawn(selector(where), category, type, weight, minGroup, maxGroup);
    }

    @Override
    public void addFeature(BiomeFilter where, GenerationStep.Decoration step, ResourceKey<PlacedFeature> feature) {
        BiomeModifications.addFeature(selector(where), step, feature);
    }

    @Override
    public void serverReloadListener(ResourceLocation id, PreparableReloadListener listener) {
        ResourceManagerHelper.get(PackType.SERVER_DATA).registerReloadListener(new Identified(id, listener));
    }

    @Override
    public <T> PlayerData<T> playerData(ResourceLocation id, Codec<T> codec, Supplier<T> initial, boolean copyOnDeath) {
        var builder = AttachmentRegistry.<T>builder().persistent(codec).initializer(initial);
        if (copyOnDeath) builder = builder.copyOnDeath();
        AttachmentType<T> type = builder.buildAndRegister(id);
        PlayerData<T> data = new PlayerData<>() {
            @Override public T get(Player player) { return player.getAttachedOrCreate(type); }

            @Override public void set(Player player, T value) { player.setAttached(type, value); }
        };
        dev.masterball.api.platform.PlayerDataMigration.register(dev.masterball.api.platform.PlayerDataMigration.FABRIC_KEY, id, codec, data);
        return data;
    }

    /** Fabric needs an id on every reload listener. */
    record Identified(ResourceLocation id, PreparableReloadListener delegate) implements IdentifiableResourceReloadListener {
        @Override public ResourceLocation getFabricId() { return id; }

        @Override public String getName() { return delegate.getName(); }

        @Override
        public CompletableFuture<Void> reload(PreparationBarrier barrier, ResourceManager manager, ProfilerFiller prepareProfiler,
                                              ProfilerFiller applyProfiler, Executor prepareExecutor, Executor applyExecutor) {
            return delegate.reload(barrier, manager, prepareProfiler, applyProfiler, prepareExecutor, applyExecutor);
        }
    }
}
