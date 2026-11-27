package dev.masterball.api.mixin;

import com.mojang.serialization.Codec;
import dev.masterball.api.migrate.RemovedItems;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtElement;
import net.minecraft.nbt.NbtList;
import net.minecraft.registry.RegistryWrapper;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.ModifyArg;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;

/**
 * TCG Pocket cards and packs saved before 0.9 (CardCatalog.REMOVED_SETS): when loading a saved ItemStack
 * with one of those ids (masterball: or cobbletcg:) it simply returns empty, instead of vanilla's "Tried to load invalid
 * item" error for each one. If the item is something else but contains some of them (shulker box, bundle...), only
 * those are removed from a copy of the data so the container is not lost entirely.
 * <p>
 * The registry is not touched: mapping those ids to air would not avoid the error either (ItemStack rejects "minecraft:air") and would
 * make containsId return true for ids that do not exist.
 * <p>
 * ItemStack.CODEC and UNCOUNTED_CODEC are also wrapped (and with them VALIDATED_CODEC and OPTIONAL_CODEC, which are built
 * from CODEC in the same &lt;clinit&gt;): anyone decoding items with the codec instead of fromNbt (e.g. the
 * held item of a Cobblemon Pokémon) gets an empty ItemStack instead of an error that would break the whole
 * Pokémon. The Supplier passed to Codec.lazyInitialized is modified (ModifyArg: chains with other mods), so
 * normal decoding does not change: only an item whose id belongs to a removed set is intercepted (RemovedItems).
 */
@Mixin(ItemStack.class)
public abstract class ItemStackMixin {
    @SuppressWarnings({"unchecked", "rawtypes"})
    @ModifyArg(method = "<clinit>", at = @At(value = "INVOKE",
            target = "Lcom/mojang/serialization/Codec;lazyInitialized(Ljava/util/function/Supplier;)Lcom/mojang/serialization/Codec;",
            ordinal = 0))
    private static Supplier masterball$guardCodec(Supplier original) {
        return () -> RemovedItems.guard((Codec<ItemStack>) original.get());
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    @ModifyArg(method = "<clinit>", at = @At(value = "INVOKE",
            target = "Lcom/mojang/serialization/Codec;lazyInitialized(Ljava/util/function/Supplier;)Lcom/mojang/serialization/Codec;",
            ordinal = 1))
    private static Supplier masterball$guardUncountedCodec(Supplier original) {
        return () -> RemovedItems.guard((Codec<ItemStack>) original.get());
    }

    @Inject(method = "fromNbt(Lnet/minecraft/registry/RegistryWrapper$WrapperLookup;Lnet/minecraft/nbt/NbtElement;)Ljava/util/Optional;",
            at = @At("HEAD"), cancellable = true)
    private static void masterball$dropRemovedSets(RegistryWrapper.WrapperLookup registries, NbtElement nbt,
                                                   CallbackInfoReturnable<Optional<ItemStack>> cir) {
        if (!(nbt instanceof NbtCompound c)) return;
        if (masterball$isRemovedStack(c)) {
            masterball$noteDropped();
            cir.setReturnValue(Optional.empty());
            return;
        }
        if (c.contains("components", NbtElement.COMPOUND_TYPE) && masterball$contains(c.getCompound("components"), 0)) {
            NbtCompound copy = c.copy();
            masterball$strip(copy.getCompound("components"), 0);
            // the copy no longer has removed ids: this same injection lets it through
            cir.setReturnValue(ItemStack.fromNbt(registries, copy));
        }
    }

    @Unique
    private static void masterball$noteDropped() {
        RemovedItems.noteDropped();
    }

    @Unique
    private static boolean masterball$isRemovedStack(NbtElement e) {
        return RemovedItems.isRemovedStack(e);
    }

    /** List entry that must be removed: the item itself or a slot {slot, item:{...}} that contains it. */
    @Unique
    private static boolean masterball$isRemovedEntry(NbtElement e) {
        if (masterball$isRemovedStack(e)) return true;
        if (e instanceof NbtCompound c && !c.contains("id", NbtElement.STRING_TYPE))
            for (String k : c.getKeys()) if (masterball$isRemovedStack(c.get(k))) return true;
        return false;
    }

    @Unique
    private static boolean masterball$contains(NbtElement e, int depth) {
        if (depth > 16 || e == null) return false;
        if (masterball$isRemovedStack(e)) return true;
        if (e instanceof NbtCompound c) {
            for (String k : c.getKeys()) if (masterball$contains(c.get(k), depth + 1)) return true;
        } else if (e instanceof NbtList l) {
            for (NbtElement x : l) if (masterball$contains(x, depth + 1)) return true;
        }
        return false;
    }

    @Unique
    private static void masterball$strip(NbtElement e, int depth) {
        if (depth > 16 || e == null) return;
        if (e instanceof NbtCompound c) {
            List<String> drop = new ArrayList<>();
            for (String k : c.getKeys()) {
                NbtElement v = c.get(k);
                if (masterball$isRemovedStack(v)) drop.add(k);
                else masterball$strip(v, depth + 1);
            }
            for (String k : drop) {
                c.remove(k);
                masterball$noteDropped();
            }
        } else if (e instanceof NbtList l) {
            for (int i = l.size() - 1; i >= 0; i--) {
                if (masterball$isRemovedEntry(l.get(i))) {
                    l.remove(i);
                    masterball$noteDropped();
                } else {
                    masterball$strip(l.get(i), depth + 1);
                }
            }
        }
    }
}
