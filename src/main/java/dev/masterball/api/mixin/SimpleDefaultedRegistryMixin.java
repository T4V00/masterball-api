package dev.masterball.api.mixin;

import dev.masterball.api.card.CardInfo;
import net.minecraft.registry.RegistryKeys;
import net.minecraft.registry.SimpleDefaultedRegistry;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

/** The item registry is "defaulted" (air by default) and overrides get/getOrEmpty: same conversion as SimpleRegistryMixin. */
@Mixin(SimpleDefaultedRegistry.class)
public abstract class SimpleDefaultedRegistryMixin {
    private Identifier masterball$fix(Identifier id) {
        if (id == null || !CardInfo.LEGACY_NS.equals(id.getNamespace())) return id;
        return RegistryKeys.ITEM.equals(((SimpleDefaultedRegistry<?>) (Object) this).getKey()) ? CardInfo.migrate(id) : id;
    }

    @ModifyVariable(method = "get(Lnet/minecraft/util/Identifier;)Ljava/lang/Object;", at = @At("HEAD"), argsOnly = true)
    private Identifier masterball$get(Identifier id) { return masterball$fix(id); }

    @ModifyVariable(method = "getOrEmpty(Lnet/minecraft/util/Identifier;)Ljava/util/Optional;", at = @At("HEAD"), argsOnly = true)
    private Identifier masterball$getOrEmpty(Identifier id) { return masterball$fix(id); }
}
