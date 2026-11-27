package dev.masterball.api.mixin.client;

import com.google.common.collect.ImmutableSet;
import dev.masterball.api.client.images.ImagePackProvider;
import net.minecraft.client.resource.DefaultClientResourcePackProvider;
import net.minecraft.resource.ResourcePackManager;
import net.minecraft.resource.ResourcePackProvider;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;

/** Adds {@link ImagePackProvider} to the client's resource pack manager (the one that has the game's default pack). */
@Mixin(ResourcePackManager.class)
public abstract class ResourcePackManagerMixin {
    @Shadow @Final @Mutable private Set<ResourcePackProvider> providers;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void masterball$addImages(ResourcePackProvider[] args, CallbackInfo ci) {
        boolean client = false;
        for (ResourcePackProvider p : providers) {
            if (p instanceof DefaultClientResourcePackProvider) client = true;
            if (p instanceof ImagePackProvider) return;
        }
        if (client) providers = ImmutableSet.<ResourcePackProvider>builder().addAll(providers).add(new ImagePackProvider()).build();
    }
}
