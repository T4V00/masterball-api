package dev.masterball.api.neoforge.mixin.client;

import dev.masterball.api.platform.event.PlayerEvents;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.client.player.LocalPlayer;
import net.minecraft.client.multiplayer.MultiPlayerGameMode;
import net.minecraft.client.multiplayer.prediction.PredictiveAction;
import net.minecraft.network.protocol.game.ServerboundInteractPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemOnPacket;
import net.minecraft.network.protocol.game.ServerboundUseItemPacket;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

/**
 * Client side of {@link PlayerEvents#USE_ITEM}, {@link PlayerEvents#USE_BLOCK}, {@link PlayerEvents#USE_ENTITY} and
 * {@link PlayerEvents#ATTACK_ENTITY}, with Fabric's semantics: a listener that returns anything but PASS decides the
 * action, and the packet only goes to the server on SUCCESS. NeoForge's RightClickItem / RightClickBlock /
 * EntityInteract(Specific) / AttackEntityEvent can't do that (the packet is always sent, or sent before the event
 * fires), so the bridge only uses those events on the server.
 */
@Mixin(MultiPlayerGameMode.class)
public abstract class MultiPlayerGameModeMixin {
    @Shadow
    @Final
    private ClientPacketListener connection;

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

    /** Between the world border check and the prediction that sends the packet (where Fabric hooks UseBlockCallback). */
    @Inject(method = "useItemOn", cancellable = true, at = @At(value = "INVOKE",
            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;startPrediction(Lnet/minecraft/client/multiplayer/ClientLevel;Lnet/minecraft/client/multiplayer/prediction/PredictiveAction;)V"))
    private void masterball$useItemOn(LocalPlayer player, InteractionHand hand, BlockHitResult hit, CallbackInfoReturnable<InteractionResult> cir) {
        InteractionResult result = PlayerEvents.fireUseBlock(player, player.level(), hand, hit);
        if (result == InteractionResult.PASS) return;
        if (result == InteractionResult.SUCCESS && player.level() instanceof ClientLevel level)
            startPrediction(level, id -> new ServerboundUseItemOnPacket(hand, hit, id));
        cir.setReturnValue(result);
    }

    @Inject(method = "attack", cancellable = true, at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;ensureHasSentCarriedItem()V"))
    private void masterball$attack(Player player, Entity target, CallbackInfo ci) {
        InteractionResult result = PlayerEvents.fireAttackEntity(player, player.level(), InteractionHand.MAIN_HAND, target, null);
        if (result == InteractionResult.PASS) return;
        if (result == InteractionResult.SUCCESS)
            connection.send(ServerboundInteractPacket.createAttackPacket(target, player.isShiftKeyDown()));
        ci.cancel();
    }

    @Inject(method = "interact", cancellable = true, at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;ensureHasSentCarriedItem()V"))
    private void masterball$interact(Player player, Entity target, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        InteractionResult result = PlayerEvents.fireUseEntity(player, player.level(), hand, target, null);
        if (result == InteractionResult.PASS) return;
        if (result == InteractionResult.SUCCESS)
            connection.send(ServerboundInteractPacket.createInteractionPacket(target, player.isShiftKeyDown(), hand));
        cir.setReturnValue(result);
    }

    @Inject(method = "interactAt", cancellable = true, at = @At(value = "INVOKE", shift = At.Shift.AFTER,
            target = "Lnet/minecraft/client/multiplayer/MultiPlayerGameMode;ensureHasSentCarriedItem()V"))
    private void masterball$interactAt(Player player, Entity target, EntityHitResult ray, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        InteractionResult result = PlayerEvents.fireUseEntity(player, player.level(), hand, target, ray);
        if (result == InteractionResult.PASS) return;
        if (result == InteractionResult.SUCCESS)
            connection.send(ServerboundInteractPacket.createInteractionPacket(target, player.isShiftKeyDown(), hand,
                    ray.getLocation().subtract(target.getX(), target.getY(), target.getZ())));
        cir.setReturnValue(result);
    }
}
