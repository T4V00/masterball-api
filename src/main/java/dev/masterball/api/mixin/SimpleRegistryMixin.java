package dev.masterball.api.mixin;

import dev.masterball.api.card.CardInfo;
import net.minecraft.registry.RegistryKey;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.SimpleRegistry;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Conversion of ScalperTCG items: in the item registry, any lookup of "cobbletcg:&lt;path&gt;" is done
 * with "masterball:&lt;path&gt;". Since the paths are the same, cards and packs saved with the old id
 * (inventories, chests, display cases, frames, Grade orders...) load as the API's items.
 * ScalperTCG cannot be installed at the same time (fabric.mod.json: breaks), so there are never two items with the same path.
 */
@Mixin(SimpleRegistry.class)
public abstract class SimpleRegistryMixin {
    private boolean masterball$isItems() {
        return RegistryKeys.ITEM.equals(((SimpleRegistry<?>) (Object) this).getKey());
    }

    private Identifier masterball$fix(Identifier id) {
        return id != null && CardInfo.LEGACY_NS.equals(id.getNamespace()) && masterball$isItems() ? CardInfo.migrate(id) : id;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private RegistryKey masterball$fixKey(RegistryKey key) {
        if (key == null || !CardInfo.LEGACY_NS.equals(key.getValue().getNamespace()) || !masterball$isItems()) return key;
        return RegistryKey.of(RegistryKeys.ITEM, CardInfo.migrate(key.getValue()));
    }

    @ModifyVariable(method = "get(Lnet/minecraft/util/Identifier;)Ljava/lang/Object;", at = @At("HEAD"), argsOnly = true)
    private Identifier masterball$get(Identifier id) { return masterball$fix(id); }

    @ModifyVariable(method = "getEntry(Lnet/minecraft/util/Identifier;)Ljava/util/Optional;", at = @At("HEAD"), argsOnly = true)
    private Identifier masterball$getEntry(Identifier id) { return masterball$fix(id); }

    @ModifyVariable(method = "containsId(Lnet/minecraft/util/Identifier;)Z", at = @At("HEAD"), argsOnly = true)
    private Identifier masterball$containsId(Identifier id) { return masterball$fix(id); }

    @SuppressWarnings("rawtypes")
    @ModifyVariable(method = "get(Lnet/minecraft/registry/RegistryKey;)Ljava/lang/Object;", at = @At("HEAD"), argsOnly = true)
    private RegistryKey masterball$getKey(RegistryKey key) { return masterball$fixKey(key); }

    @SuppressWarnings("rawtypes")
    @ModifyVariable(method = "getEntry(Lnet/minecraft/registry/RegistryKey;)Ljava/util/Optional;", at = @At("HEAD"), argsOnly = true)
    private RegistryKey masterball$getEntryKey(RegistryKey key) { return masterball$fixKey(key); }

    @SuppressWarnings("rawtypes")
    @ModifyVariable(method = "contains(Lnet/minecraft/registry/RegistryKey;)Z", at = @At("HEAD"), argsOnly = true)
    private RegistryKey masterball$contains(RegistryKey key) { return masterball$fixKey(key); }
}
