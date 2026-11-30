package dev.masterball.legacy.mixin;

import dev.masterball.legacy.MasterballLegacy;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/**
 * Conversion of ScalperTCG items: in the item registry, any lookup of "cobbletcg:&lt;path&gt;" is done
 * with "masterball:&lt;path&gt;". Since the paths are the same, cards and packs saved with the old id
 * (inventories, chests, display cases, frames, Grade orders...) load as the API's items.
 * While ScalperTCG itself is installed this mixin is not applied (LegacyMixinPlugin), so there are never two items with the same path.
 */
@Mixin(MappedRegistry.class)
public abstract class SimpleRegistryMixin {
    private boolean masterball$isItems() {
        return Registries.ITEM.equals(((MappedRegistry<?>) (Object) this).key());
    }

    private ResourceLocation masterball$fix(ResourceLocation id) {
        return id != null && MasterballLegacy.SCALPER_NS.equals(id.getNamespace()) && masterball$isItems() ? MasterballLegacy.migrate(id) : id;
    }

    @SuppressWarnings({"unchecked", "rawtypes"})
    private ResourceKey masterball$fixKey(ResourceKey key) {
        if (key == null || !MasterballLegacy.SCALPER_NS.equals(key.location().getNamespace()) || !masterball$isItems()) return key;
        return ResourceKey.create(Registries.ITEM, MasterballLegacy.migrate(key.location()));
    }

    @ModifyVariable(method = "get(Lnet/minecraft/resources/ResourceLocation;)Ljava/lang/Object;", at = @At("HEAD"), argsOnly = true)
    private ResourceLocation masterball$get(ResourceLocation id) { return masterball$fix(id); }

    @ModifyVariable(method = "getHolder(Lnet/minecraft/resources/ResourceLocation;)Ljava/util/Optional;", at = @At("HEAD"), argsOnly = true)
    private ResourceLocation masterball$getEntry(ResourceLocation id) { return masterball$fix(id); }

    @ModifyVariable(method = "containsKey(Lnet/minecraft/resources/ResourceLocation;)Z", at = @At("HEAD"), argsOnly = true)
    private ResourceLocation masterball$containsId(ResourceLocation id) { return masterball$fix(id); }

    @SuppressWarnings("rawtypes")
    @ModifyVariable(method = "get(Lnet/minecraft/resources/ResourceKey;)Ljava/lang/Object;", at = @At("HEAD"), argsOnly = true)
    private ResourceKey masterball$getKey(ResourceKey key) { return masterball$fixKey(key); }

    @SuppressWarnings("rawtypes")
    @ModifyVariable(method = "getHolder(Lnet/minecraft/resources/ResourceKey;)Ljava/util/Optional;", at = @At("HEAD"), argsOnly = true)
    private ResourceKey masterball$getEntryKey(ResourceKey key) { return masterball$fixKey(key); }

    @SuppressWarnings("rawtypes")
    @ModifyVariable(method = "containsKey(Lnet/minecraft/resources/ResourceKey;)Z", at = @At("HEAD"), argsOnly = true)
    private ResourceKey masterball$contains(ResourceKey key) { return masterball$fixKey(key); }
}
