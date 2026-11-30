package dev.masterball.api.platform;

import com.mojang.serialization.Codec;
import dev.masterball.api.MasterballApi;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtOps;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.entity.player.Player;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * 0.4.0: keeps {@link PlayerData} when a world or server moves between loaders. Fabric saves it in the player NBT under
 * {@code fabric:attachments}, NeoForge under {@code neoforge:attachments}, both as {@code id -> codec value}. When a
 * player's NBT is loaded, every registered id found only in the other loader's compound is decoded (EntityLoadMixin)
 * and applied just before {@link dev.masterball.api.platform.event.PlayerEvents#JOIN} fires, so JOIN listeners already
 * see it. The other loader's compound is not saved again, so the import only happens once.
 *
 * <p>For the loader modules; not part of the public API.
 */
public final class PlayerDataMigration {
    public static final String FABRIC_KEY = "fabric:attachments", NEOFORGE_KEY = "neoforge:attachments";

    private record Entry<T>(ResourceLocation id, Codec<T> codec, PlayerData<T> data) {}

    private static final List<Entry<?>> ENTRIES = new CopyOnWriteArrayList<>();
    private static final Map<Player, List<Consumer<Player>>> PENDING = new WeakHashMap<>();
    /** The running loader's attachment key (set by the platform's playerData). */
    private static volatile String nativeKey;

    private PlayerDataMigration() {}

    /** Called by the platform for every PlayerData it creates. */
    public static <T> void register(String loaderKey, ResourceLocation id, Codec<T> codec, PlayerData<T> data) {
        nativeKey = loaderKey;
        ENTRIES.add(new Entry<>(id, codec, data));
    }

    /** EntityLoadMixin: the player's NBT was just loaded. */
    public static void onLoad(Player player, CompoundTag tag) {
        String own = nativeKey;
        if (own == null || ENTRIES.isEmpty()) return;
        String foreignKey = own.equals(FABRIC_KEY) ? NEOFORGE_KEY : FABRIC_KEY;
        if (!tag.contains(foreignKey, Tag.TAG_COMPOUND)) return;
        CompoundTag foreign = tag.getCompound(foreignKey), mine = tag.getCompound(own);
        RegistryOps<Tag> ops = RegistryOps.create(NbtOps.INSTANCE, player.registryAccess());
        List<Consumer<Player>> apply = new ArrayList<>();
        for (Entry<?> e : ENTRIES) decode(e, foreign, mine, ops, apply);
        if (apply.isEmpty()) return;
        MasterballApi.LOGGER.info("Importing {} player data value(s) of {} saved by the other loader ({})",
                apply.size(), player.getGameProfile().getName(), foreignKey);
        synchronized (PENDING) { PENDING.put(player, apply); }
    }

    private static <T> void decode(Entry<T> e, CompoundTag foreign, CompoundTag mine, RegistryOps<Tag> ops, List<Consumer<Player>> apply) {
        String key = e.id.toString();
        if (!foreign.contains(key) || mine.contains(key)) return; // the running loader's own value wins
        e.codec.parse(ops, foreign.get(key))
                .resultOrPartial(err -> MasterballApi.LOGGER.warn("Could not import player data {}: {}", key, err))
                .ifPresent(v -> apply.add(p -> e.data.set(p, v)));
    }

    /** Called by the loader bridge right before PlayerEvents.fireJoin. */
    public static void applyPending(ServerPlayer player) {
        List<Consumer<Player>> apply;
        synchronized (PENDING) { apply = PENDING.remove(player); }
        if (apply != null) apply.forEach(a -> a.accept(player));
    }
}
