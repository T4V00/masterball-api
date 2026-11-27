package dev.masterball.api.migrate;

import com.mojang.datafixers.util.Pair;
import com.mojang.serialization.Codec;
import com.mojang.serialization.DataResult;
import com.mojang.serialization.DynamicOps;
import dev.masterball.api.MasterballApi;
import dev.masterball.api.card.CardCatalog;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * Saved items from removed sets (TCG Pocket, {@link CardCatalog#REMOVED_SETS}). Used by mixin.ItemStackMixin
 * both when reading with ItemStack.fromNbt and when decoding with ItemStack.CODEC / OPTIONAL_CODEC (which other
 * mods use, e.g. the held items of Cobblemon Pokémon): a removed item is read as empty instead of giving
 * "Unknown registry key" and breaking everything that contains it.
 * <p>
 * Besides the id itself (masterball:&lt;set&gt;/..., cobbletcg:&lt;set&gt;/...), other mods can register their own
 * items that store the set in a text component ({@link #registerSetComponent}), such as the shop's booster box.
 */
public final class RemovedItems {
    private static final AtomicInteger DROPPED = new AtomicInteger();
    /** item id -> id of the (text) component that stores its set. */
    private static final Map<String, String> SET_COMPONENTS = new ConcurrentHashMap<>();

    private RemovedItems() {}

    /** The item itemId (e.g. "tcgshop:booster_box") is discarded if its componentId component names a removed set. */
    public static void registerSetComponent(String itemId, String componentId) {
        SET_COMPONENTS.put(itemId, componentId);
    }

    public static boolean isRemovedSet(String set) {
        return set != null && CardCatalog.REMOVED_SETS.contains(set);
    }

    public static void noteDropped() {
        if (DROPPED.getAndIncrement() == 0)
            MasterballApi.LOGGER.info("Discarding saved TCG Pocket cards and packs: they no longer exist since 0.9 (physical cards only)");
    }

    /** Is this NBT a saved item ({id, count, components}) from a removed set? */
    public static boolean isRemovedStack(NbtElement e) {
        if (!(e instanceof NbtCompound c) || !c.contains("id", NbtElement.STRING_TYPE)) return false;
        String id = c.getString("id");
        if (CardCatalog.isRemovedId(id)) return true;
        String comp = SET_COMPONENTS.isEmpty() ? null : SET_COMPONENTS.get(id);
        if (comp == null || !c.contains("components", NbtElement.COMPOUND_TYPE)) return false;
        NbtCompound comps = c.getCompound("components");
        return comps.contains(comp, NbtElement.STRING_TYPE) && isRemovedSet(comps.getString(comp));
    }

    /** Same as {@link #isRemovedStack} but with any format (NBT, JSON...). Never fails: when in doubt, false. */
    public static <T> boolean isRemovedInput(DynamicOps<T> ops, T input) {
        try {
            Optional<String> id = ops.get(input, "id").flatMap(ops::getStringValue).result();
            if (id.isEmpty()) return false;
            if (CardCatalog.isRemovedId(id.get())) return true;
            String comp = SET_COMPONENTS.isEmpty() ? null : SET_COMPONENTS.get(id.get());
            if (comp == null) return false;
            return ops.get(input, "components").flatMap(m -> ops.get(m, comp)).flatMap(ops::getStringValue)
                    .result().map(RemovedItems::isRemovedSet).orElse(false);
        } catch (RuntimeException ex) {
            return false;
        }
    }

    /**
     * Wraps an ItemStack codec: an item from a removed set decodes as ItemStack.EMPTY (so
     * OPTIONAL_CODEC, lists and optional fields keep going). Everything else passes through to the original codec as is;
     * encoding does not change.
     */
    public static Codec<ItemStack> guard(Codec<ItemStack> inner) {
        return new Codec<>() {
            @Override
            public <T> DataResult<Pair<ItemStack, T>> decode(DynamicOps<T> ops, T input) {
                if (isRemovedInput(ops, input)) {
                    noteDropped();
                    return DataResult.success(Pair.of(ItemStack.EMPTY, input));
                }
                return inner.decode(ops, input);
            }

            @Override
            public <T> DataResult<T> encode(ItemStack input, DynamicOps<T> ops, T prefix) {
                return inner.encode(input, ops, prefix);
            }

            @Override
            public String toString() {
                return inner.toString();
            }
        };
    }
}
