package dev.masterball.api.mixin.client;

import dev.masterball.api.client.images.CardTextures;
import net.minecraft.client.texture.AbstractTexture;
import net.minecraft.client.texture.TextureManager;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/** Records each use of a card or pack image so unused ones can be freed (CardTextures). */
@Mixin(TextureManager.class)
public abstract class TextureManagerMixin {
    @Inject(method = "getTexture(Lnet/minecraft/util/Identifier;)Lnet/minecraft/client/texture/AbstractTexture;", at = @At("HEAD"))
    private void masterball$touch(Identifier id, CallbackInfoReturnable<AbstractTexture> cir) {
        if ("masterball".equals(id.getNamespace())) CardTextures.touch(id);
    }
}
