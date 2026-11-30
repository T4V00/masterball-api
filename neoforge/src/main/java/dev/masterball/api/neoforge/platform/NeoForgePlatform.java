package dev.masterball.api.neoforge.platform;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;
import dev.masterball.api.MasterballApi;
import dev.masterball.api.platform.Platform;
import dev.masterball.api.platform.PlayerData;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.tags.BiomeTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.SpawnPlacementType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.MobSpawnSettings;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModList;
import net.neoforged.fml.loading.FMLEnvironment;
import net.neoforged.fml.loading.FMLPaths;
import net.neoforged.neoforge.attachment.AttachmentType;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.common.world.BiomeModifier;
import net.neoforged.neoforge.common.world.ModifiableBiomeInfo;
import net.neoforged.neoforge.event.AddReloadListenerEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.RegisterSpawnPlacementsEvent;
import net.neoforged.neoforge.registries.NeoForgeRegistries;
import net.neoforged.neoforge.registries.RegisterEvent;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collection;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

public final class NeoForgePlatform implements Platform {
    // ------------------------------------------------------------------ stored registrations (applied by NeoForge events)

    private record Attributes(EntityType<? extends LivingEntity> type, AttributeSupplier.Builder builder) {}

    private record Placement<T extends Mob>(EntityType<T> type, SpawnPlacementType placement, Heightmap.Types heightmap,
                                            SpawnPlacements.SpawnPredicate<T> predicate) {
        void apply(RegisterSpawnPlacementsEvent event) {
            event.register(type, placement, heightmap, predicate, RegisterSpawnPlacementsEvent.Operation.REPLACE);
        }
    }

    private record Spawn(BiomeFilter where, MobCategory category, EntityType<?> type, int weight, int minGroup, int maxGroup) {}

    private record Feature(BiomeFilter where, GenerationStep.Decoration step, ResourceKey<PlacedFeature> feature) {}

    private record PendingRegistration<T>(Registry<T> registry, ResourceLocation id, T value) {
        void register() { Registry.register(registry, id, value); }
    }

    private static final List<Attributes> ATTRIBUTES = new ArrayList<>();
    private static final List<Placement<?>> PLACEMENTS = new ArrayList<>();
    private static final List<Spawn> SPAWNS = new ArrayList<>();
    private static final List<Feature> FEATURES = new ArrayList<>();
    private static final List<PreparableReloadListener> RELOAD_LISTENERS = new ArrayList<>();
    private static final List<PendingRegistration<?>> PENDING = new ArrayList<>();
    private static boolean windowOpen;

    /** Called by the mod constructor. */
    public static void registerListeners(IEventBus modBus) {
        modBus.addListener(RegisterEvent.class, NeoForgePlatform::onRegister);
        modBus.addListener(EntityAttributeCreationEvent.class, event -> {
            synchronized (ATTRIBUTES) {
                for (Attributes a : ATTRIBUTES) event.put(a.type(), a.builder().build());
            }
        });
        modBus.addListener(RegisterSpawnPlacementsEvent.class, event -> {
            synchronized (PLACEMENTS) {
                for (Placement<?> p : PLACEMENTS) p.apply(event);
            }
        });
        NeoForge.EVENT_BUS.addListener(AddReloadListenerEvent.class, event -> {
            synchronized (RELOAD_LISTENERS) {
                for (PreparableReloadListener l : RELOAD_LISTENERS) event.addListener(l);
            }
        });
    }

    private static void onRegister(RegisterEvent event) {
        openRegistrationWindow();
        // the biome modifier type that applies addSpawn / addFeature (data/masterball/neoforge/biome_modifier/platform.json)
        event.register(NeoForgeRegistries.Keys.BIOME_MODIFIER_SERIALIZERS, ResourceLocation.fromNamespaceAndPath(MasterballApi.MOD_ID, "platform"),
                () -> PlatformBiomeModifier.CODEC);
    }

    /**
     * NeoForge registries are unfrozen from the first RegisterEvent until registration ends. Registrations requested
     * before that (from a mod constructor) are queued and done when the window opens; inside it they are done at once.
     */
    public static void openRegistrationWindow() {
        List<PendingRegistration<?>> pending;
        synchronized (PENDING) {
            if (windowOpen) return;
            windowOpen = true;
            pending = List.copyOf(PENDING);
            PENDING.clear();
        }
        pending.forEach(PendingRegistration::register);
    }

    private static <T> void register(Registry<T> registry, ResourceLocation id, T value) {
        PendingRegistration<T> reg = new PendingRegistration<>(registry, id, value);
        synchronized (PENDING) {
            if (!windowOpen) {
                PENDING.add(reg);
                return;
            }
        }
        reg.register();
    }

    // ------------------------------------------------------------------ Platform

    @Override public String loader() { return "neoforge"; }

    @Override public Path configDir() { return FMLPaths.CONFIGDIR.get(); }

    @Override public Path gameDir() { return FMLPaths.GAMEDIR.get(); }

    @Override public boolean isModLoaded(String modId) { return ModList.get().isLoaded(modId); }

    @Override public boolean isClient() { return FMLEnvironment.dist.isClient(); }

    @Override
    public Collection<ServerPlayer> trackingPlayers(Entity entity) {
        if (!(entity.level() instanceof ServerLevel level)) return List.of();
        // NeoForge getter over the entity tracker (the exact "seen by" set, like Fabric's PlayerLookup.tracking)
        return level.getChunkSource().chunkMap.getPlayersWatching(entity);
    }

    @Override
    public Optional<Path> modFile(String modId, String path) {
        var info = ModList.get().getModFileById(modId);
        if (info == null) return Optional.empty();
        Path p = info.getFile().findResource(path);
        return p != null && Files.exists(p) ? Optional.of(p) : Optional.empty();
    }

    /**
     * 0.4.0: what NeoForge's RegistryManager.generateRegistryPackets puts in the raw-id snapshot sent to remote clients
     * (every registry whose doesSync() is true).
     */
    @Override
    public boolean registryIdsSynced(ResourceKey<? extends Registry<?>> registry) {
        Registry<?> r = net.minecraft.core.registries.BuiltInRegistries.REGISTRY.get(registry.location());
        return r != null && r.doesSync();
    }

    @Override public CreativeModeTab.Builder creativeTab() { return CreativeModeTab.builder(); }

    @Override
    public <T extends LivingEntity> void entityAttributes(EntityType<T> type, AttributeSupplier.Builder attributes) {
        synchronized (ATTRIBUTES) { ATTRIBUTES.add(new Attributes(type, attributes)); }
    }

    @Override
    public <T extends Mob> void spawnPlacement(EntityType<T> type, SpawnPlacementType placement, Heightmap.Types heightmap,
                                               SpawnPlacements.SpawnPredicate<T> predicate) {
        synchronized (PLACEMENTS) { PLACEMENTS.add(new Placement<>(type, placement, heightmap, predicate)); }
    }

    @Override
    public void addSpawn(BiomeFilter where, MobCategory category, EntityType<?> type, int weight, int minGroup, int maxGroup) {
        synchronized (SPAWNS) { SPAWNS.add(new Spawn(where, category, type, weight, minGroup, maxGroup)); }
    }

    @Override
    public void addFeature(BiomeFilter where, GenerationStep.Decoration step, ResourceKey<PlacedFeature> feature) {
        synchronized (FEATURES) { FEATURES.add(new Feature(where, step, feature)); }
    }

    @Override
    public void serverReloadListener(ResourceLocation id, PreparableReloadListener listener) {
        synchronized (RELOAD_LISTENERS) { RELOAD_LISTENERS.add(listener); }
    }

    @Override
    public <T> PlayerData<T> playerData(ResourceLocation id, Codec<T> codec, Supplier<T> initial, boolean copyOnDeath) {
        AttachmentType.Builder<T> builder = AttachmentType.builder(initial).serialize(codec);
        if (copyOnDeath) builder = builder.copyOnDeath();
        AttachmentType<T> type = builder.build();
        register(NeoForgeRegistries.ATTACHMENT_TYPES, id, type);
        PlayerData<T> data = new PlayerData<>() {
            @Override public T get(Player player) { return player.getData(type); }

            @Override public void set(Player player, T value) { player.setData(type, value); }
        };
        dev.masterball.api.platform.PlayerDataMigration.register(dev.masterball.api.platform.PlayerDataMigration.NEOFORGE_KEY, id, codec, data);
        return data;
    }

    // ------------------------------------------------------------------ biome modifier

    private static boolean matches(BiomeFilter where, Holder<Biome> biome) {
        return biome.is(where.tag() == null ? BiomeTags.IS_OVERWORLD : where.tag());
    }

    /**
     * Applies every addSpawn / addFeature. Placed features are looked up through the registry getter of the data
     * being loaded (the same registries the server is creating), captured when the modifier JSON is decoded.
     */
    public record PlatformBiomeModifier(HolderGetter<PlacedFeature> placedFeatures) implements BiomeModifier {
        public static final MapCodec<PlatformBiomeModifier> CODEC = RecordCodecBuilder.mapCodec(i -> i.group(
                RegistryOps.retrieveGetter(Registries.PLACED_FEATURE)).apply(i, PlatformBiomeModifier::new));

        @Override
        public void modify(Holder<Biome> biome, Phase phase, ModifiableBiomeInfo.BiomeInfo.Builder builder) {
            if (phase != Phase.ADD) return;
            synchronized (SPAWNS) {
                for (Spawn s : SPAWNS) {
                    if (matches(s.where(), biome)) builder.getMobSpawnSettings().addSpawn(s.category(),
                            new MobSpawnSettings.SpawnerData(s.type(), s.weight(), s.minGroup(), s.maxGroup()));
                }
            }
            synchronized (FEATURES) {
                for (Feature f : FEATURES) {
                    if (!matches(f.where(), biome)) continue;
                    var holder = placedFeatures.get(f.feature());
                    if (holder.isPresent()) builder.getGenerationSettings().addFeature(f.step(), holder.get());
                    else MasterballApi.LOGGER.warn("Placed feature {} not found, not added to biomes", f.feature().location());
                }
            }
        }

        @Override public MapCodec<? extends BiomeModifier> codec() { return CODEC; }
    }
}
