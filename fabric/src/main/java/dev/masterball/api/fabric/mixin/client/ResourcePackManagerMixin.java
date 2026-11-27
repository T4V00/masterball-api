package dev.masterball.api.fabric.mixin.client;

import com.google.common.collect.ImmutableSet;
import dev.masterball.api.client.images.ImagePackProvider;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Mutable;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.Set;
import net.minecraft.client.resources.ClientPackSource;
import net.minecraft.server.packs.repository.PackRepository;
import net.minecraft.server.packs.repository.RepositorySource;

/** Adds {@link ImagePackProvider} to the client's resource pack manager (the one that has the game's default pack). */
@Mixin(PackRepository.class)
public abstract class ResourcePackManagerMixin {
    @Shadow @Final @Mutable private Set<RepositorySource> sources;

    @Inject(method = "<init>", at = @At("RETURN"))
    private void masterball$addImages(RepositorySource[] args, CallbackInfo ci) {
        boolean client = false;
        for (RepositorySource p : sources) {
            if (p instanceof ClientPackSource) client = true;
            if (p instanceof ImagePackProvider) return;
        }
        if (client) sources = ImmutableSet.<RepositorySource>builder().addAll(sources).add(new ImagePackProvider()).build();
    }
}
