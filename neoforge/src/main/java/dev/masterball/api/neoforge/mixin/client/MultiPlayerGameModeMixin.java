package dev.masterball.api.neoforge.mixin.client;

import dev.masterball.api.platform.event.PlayerEvents;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.multiplayer.prediction.PredictiveAction;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Client side of {@link PlayerEvents#USE_ITEM}, with Fabric's semantics: a listener that returns anything but PASS
 * decides the use, and the use packet only goes to the server on SUCCESS. NeoForge's RightClickItem event can't do
 * that (the packet is always sent), so the bridge only uses RightClickItem on the server.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {
    @Shadow
    protected abstract void startPrediction(ClientLevel level, PredictiveAction action);

    @Inject(method = "useItem", cancellable = true, at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;ensureHasSentCarriedItem()V"))
    private void masterball$useItem(Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        InteractionResultHolder<ItemStack> result = PlayerEvents.fireUseItem(player, player.level(), hand);
        if (result.getResult() == InteractionResult.PASS) return;
        if (result.getResult() == InteractionResult.SUCCESS && player.level() instanceof ClientLevel level)
            startPrediction(level, id -> new ServerboundUseItemPacket(hand, id, player.getYRot(), player.getXRot()));
        cir.setReturnValue(result.getResult());
    }
}
