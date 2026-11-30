package dev.masterball.api.mixin;

import dev.masterball.api.platform.PlayerDataMigration;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/** 0.4.0: reads the other loader's saved PlayerData from a player's NBT ({@link PlayerDataMigration}). */
@Mixin(Entity.class)
public abstract class EntityLoadMixin {
    @Inject(method = "load", at = @At("RETURN"))
    private void masterball$importPlayerData(CompoundTag tag, CallbackInfo ci) {
        if ((Object) this instanceof Player player && !player.level().isClientSide) PlayerDataMigration.onLoad(player, tag);
    }
}
