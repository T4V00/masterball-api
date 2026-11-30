package dev.masterball.legacy.mixin;

import dev.masterball.legacy.MasterballLegacy;
import net.minecraft.core.DefaultedMappedRegistry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** The item registry is "defaulted" (air by default) and overrides get/getOrEmpty: same conversion as SimpleRegistryMixin. */
@Mixin(DefaultedMappedRegistry.class)
public abstract class SimpleDefaultedRegistryMixin {
    private ResourceLocation masterball$fix(ResourceLocation id) {
        if (id == null || !MasterballLegacy.SCALPER_NS.equals(id.getNamespace())) return id;
        return Registries.ITEM.equals(((DefaultedMappedRegistry<?>) (Object) this).key()) ? MasterballLegacy.migrate(id) : id;
    }

    @ModifyVariable(method = "get(Lnet/minecraft/resources/ResourceLocation;)Ljava/lang/Object;", at = @At("HEAD"), argsOnly = true)
    private ResourceLocation masterball$get(ResourceLocation id) { return masterball$fix(id); }

    @ModifyVariable(method = "getOptional(Lnet/minecraft/resources/ResourceLocation;)Ljava/util/Optional;", at = @At("HEAD"), argsOnly = true)
    private ResourceLocation masterball$getOrEmpty(ResourceLocation id) { return masterball$fix(id); }
}
