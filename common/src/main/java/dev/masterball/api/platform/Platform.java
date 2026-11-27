package dev.masterball.api.platform;

import com.mojang.serialization.Codec;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.PreparableReloadListener;
import net.minecraft.tags.TagKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.MobCategory;
import net.minecraft.world.entity.SpawnPlacementType;
import net.minecraft.world.entity.SpawnPlacements;
import net.minecraft.world.entity.ai.attributes.AttributeSupplier;
import net.minecraft.world.item.CreativeModeTab;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import org.jetbrains.annotations.Nullable;

import java.nio.file.Path;
import java.util.Collection;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * Everything MasterBall code needs from the mod loader (Fabric or NeoForge), so the rest of the code is shared.
 * Registration-time methods must be called during mod initialization (the same place the old Fabric calls were).
 */
public interface Platform {
    Platform INSTANCE = Services.load(Platform.class);

    /** "fabric" or "neoforge". */
    String loader();

    Path configDir();

    Path gameDir();

    boolean isModLoaded(String modId);

    /** True on the physical client (single player included), false on a dedicated server. */
    boolean isClient();

    /** Players whose client currently tracks (sees) that entity. */
    Collection<net.minecraft.server.level.ServerPlayer> trackingPlayers(net.minecraft.world.entity.Entity entity);

    /** A file inside a mod's jar (or its dev resources), if it exists. */
    Optional<Path> modFile(String modId, String path);

    // ------------------------------------------------------------------ registration helpers

    /** A creative tab builder (call .build() and register it in BuiltInRegistries.CREATIVE_MODE_TAB). */
    CreativeModeTab.Builder creativeTab();

    <T extends LivingEntity> void entityAttributes(EntityType<T> type, AttributeSupplier.Builder attributes);

    <T extends Mob> void spawnPlacement(EntityType<T> type, SpawnPlacementType placement, Heightmap.Types heightmap,
                                        SpawnPlacements.SpawnPredicate<T> predicate);

    void addSpawn(BiomeFilter where, MobCategory category, EntityType<?> type, int weight, int minGroup, int maxGroup);

    void addFeature(BiomeFilter where, GenerationStep.Decoration step, ResourceKey<PlacedFeature> feature);

    /** Listener for server data (data packs): runs at startup and on /reload. */
    void serverReloadListener(ResourceLocation id, PreparableReloadListener listener);

    /** Data saved on each player (persistent, kept on the server only). */
    <T> PlayerData<T> playerData(ResourceLocation id, Codec<T> codec, Supplier<T> initial, boolean copyOnDeath);

    /** Which biomes a spawn / feature goes to: every Overworld biome, or one biome tag. */
    record BiomeFilter(@Nullable TagKey<Biome> tag) {
        public static BiomeFilter overworld() { return new BiomeFilter(null); }

        public static BiomeFilter tag(TagKey<Biome> tag) { return new BiomeFilter(tag); }
    }
}
