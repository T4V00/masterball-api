package dev.masterball.api.neoforge.mixin;

import dev.masterball.api.platform.event.ServerEvents;
import net.minecraft.server.MinecraftServer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.Collection;
import java.util.concurrent.CompletableFuture;

/**
 * Failure half of {@link ServerEvents#DATAPACK_RELOADED}: a failed reload fires nothing on NeoForge (the success half
 * comes from OnDatapackSyncEvent), while Fabric's END_DATA_PACK_RELOAD fires with success=false. Delivered on the
 * server thread.
 */
@Mixin(MinecraftServer.class)
public abstract class MinecraftServerMixin {
    @Inject(method = "reloadResources", at = @At("RETURN"))
    private void masterball$reloadFailed(Collection<String> selectedIds, CallbackInfoReturnable<CompletableFuture<Void>> cir) {
        MinecraftServer server = (MinecraftServer) (Object) this;
        cir.getReturnValue().whenComplete((v, error) -> {
            if (error != null) server.execute(() -> ServerEvents.fireDatapackReloaded(server, false));
        });
    }
}
