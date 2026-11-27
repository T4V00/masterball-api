package dev.masterball.api.migrate;

import dev.masterball.api.MasterballApi;
import dev.masterball.api.card.CardInfo;
import dev.masterball.api.platform.event.ServerEvents;
import net.minecraft.core.BlockPos;
import net.minecraft.core.HolderLookup;
import net.minecraft.core.SectionPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.nbt.Tag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ConcurrentLinkedQueue;

/**
 * Rescue of ScalperTCG blocks (albums and pack boxes) when that mod is removed: their contents would be lost
 * because the block no longer exists. When the chunk loads, all saved items inside their data are found (cards,
 * packs, even those nested inside another item), converted to MasterBall Traders API and put in barrels at
 * the same position (stacked on top of each other if they do not fit). Whatever does not fit drops to the ground.
 */
public final class LegacyRescue {
    private static final int MAX_BARRELS = 24;

    private LegacyRescue() {}

    public static boolean isLegacy(CompoundTag blockEntityNbt) {
        return blockEntityNbt.getString("id").startsWith(CardInfo.LEGACY_NS + ":");
    }

    /** All items saved inside that data (recursive). */
    public static List<ItemStack> scan(Tag nbt, HolderLookup.Provider registries) {
        List<ItemStack> out = new ArrayList<>();
        scan(nbt, registries, out, 0);
        return out;
    }

    private static void scan(Tag e, HolderLookup.Provider registries, List<ItemStack> out, int depth) {
        if (depth > 12 || e == null) return;
        if (e instanceof CompoundTag c) {
            if (c.contains("id", Tag.TAG_STRING) && (c.contains("count") || c.contains("Count"))) {
                ItemStack st = ItemStack.parse(registries, c).orElse(ItemStack.EMPTY);
                if (!st.isEmpty()) {
                    out.add(st);
                    return;
                }
            }
            for (String k : c.getAllKeys()) scan(c.get(k), registries, out, depth + 1);
        } else if (e instanceof ListTag l) {
            for (Tag x : l) scan(x, registries, out, depth + 1);
        }
    }

    /** A rescue waiting for its chunk to be fully loaded. */
    private record Pending(ServerLevel world, BlockPos pos, List<ItemStack> stacks) {}

    private static final ConcurrentLinkedQueue<Pending> QUEUE = new ConcurrentLinkedQueue<>();
    /** Rescues placed per tick at most (a world with many old albums must not cause a lag spike). */
    private static final int PER_TICK = 8;

    /**
     * Called while the chunk is still loading (chunk deserialization / full-chunk events). Nothing may touch the world
     * here: asking for a block of a chunk that is being loaded makes the server wait for that same chunk, which never
     * finishes (a hard freeze, seen with C2ME). The rescue is queued and placed on a later server tick, once the chunk
     * is fully loaded.
     */
    public static void enqueue(ServerLevel world, BlockPos pos, List<ItemStack> stacks) {
        QUEUE.add(new Pending(world, pos.immutable(), stacks));
    }

    public static void register() {
        ServerEvents.TICK_END.register(server -> processQueue());
        ServerEvents.STOPPING.register(server -> {
            if (!QUEUE.isEmpty())
                MasterballApi.LOGGER.warn("{} ScalperTCG rescues were still waiting for their chunk when the server stopped", QUEUE.size());
            QUEUE.clear();
        });
    }

    private static void processQueue() {
        int n = QUEUE.size(), placed = 0;
        for (int i = 0; i < n && placed < PER_TICK; i++) {
            Pending p = QUEUE.poll();
            if (p == null) break;
            // non-blocking check: never wait for a chunk from here
            if (!p.world().hasChunk(SectionPos.blockToSectionCoord(p.pos().getX()), SectionPos.blockToSectionCoord(p.pos().getZ()))) {
                QUEUE.add(p); // still loading (or unloaded again): try on a later tick
                continue;
            }
            place(p.world(), p.pos(), p.stacks());
            placed++;
        }
    }

    /** Puts the items in barrels starting at pos (only in air spaces). The chunk at pos must be fully loaded. */
    public static void place(ServerLevel world, BlockPos pos, List<ItemStack> stacks) {
        List<ItemStack> left = new ArrayList<>(stacks);
        int barrels = 0;
        BlockPos p = pos;
        while (!left.isEmpty() && barrels < MAX_BARRELS && world.isEmptyBlock(p) && !world.isOutsideBuildHeight(p)) {
            // NOTIFY_LISTENERS only: no neighbor updates, so nothing here reaches into a neighboring chunk
            world.setBlock(p, Blocks.BARREL.defaultBlockState(), net.minecraft.world.level.block.Block.UPDATE_CLIENTS);
            if (world.getBlockEntity(p) instanceof BarrelBlockEntity barrel) {
                for (int slot = 0; slot < barrel.getContainerSize() && !left.isEmpty(); slot++) barrel.setItem(slot, left.remove(0));
                barrel.setChanged();
            }
            barrels++;
            p = p.above();
        }
        for (ItemStack st : left) world.addFreshEntity(new ItemEntity(world, pos.getX() + 0.5, pos.getY() + 0.5, pos.getZ() + 0.5, st));
        MasterballApi.LOGGER.info("ScalperTCG block at {} {}: {} items rescued into {} barrels ({} dropped on the ground)",
                world.dimension().location(), pos.toShortString(), stacks.size(), barrels, left.size());
    }
}
