package dev.masterball.api.fabric.platform;

import dev.masterball.api.platform.event.PlayerEvents;
import dev.masterball.api.platform.event.ServerEvents;
import net.fabricmc.fabric.api.command.v2.CommandRegistrationCallback;
import net.fabricmc.fabric.api.entity.event.v1.ServerLivingEntityEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerPlayerEvents;
import net.fabricmc.fabric.api.entity.event.v1.ServerEntityWorldChangeEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerEntityEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerLifecycleEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.ServerTickEvents;
import net.fabricmc.fabric.api.event.player.AttackEntityCallback;
import net.fabricmc.fabric.api.event.player.PlayerBlockBreakEvents;
import net.fabricmc.fabric.api.event.player.UseBlockCallback;
import net.fabricmc.fabric.api.event.player.UseEntityCallback;
import net.fabricmc.fabric.api.event.player.UseItemCallback;
import net.fabricmc.fabric.api.loot.v3.LootTableEvents;
import net.fabricmc.fabric.api.networking.v1.ServerPlayConnectionEvents;

/** Forwards Fabric's server-side events to the shared {@link ServerEvents} / {@link PlayerEvents}. */
public final class FabricEventBridge {
    private static boolean installed;

    private FabricEventBridge() {}

    public static void install() {
        if (installed) return;
        installed = true;
        ServerTickEvents.END_SERVER_TICK.register(ServerEvents::fireTickEnd);
        ServerTickEvents.END_WORLD_TICK.register(ServerEvents::fireLevelTickEnd);
        ServerLifecycleEvents.SERVER_STARTED.register(ServerEvents::fireStarted);
        ServerLifecycleEvents.SERVER_STOPPING.register(ServerEvents::fireStopping);
        ServerLifecycleEvents.SERVER_STOPPED.register(ServerEvents::fireStopped);
        ServerLifecycleEvents.END_DATA_PACK_RELOAD.register((server, manager, success) -> ServerEvents.fireDatapackReloaded(server, success));
        CommandRegistrationCallback.EVENT.register(ServerEvents::fireCommands);
        ServerEntityEvents.ENTITY_LOAD.register(ServerEvents::fireEntityLoad);
        ServerLivingEntityEvents.AFTER_DEATH.register(ServerEvents::fireLivingDeath);
        LootTableEvents.MODIFY.register((key, builder, source, registries) ->
                ServerEvents.fireLootTable(key, source.isBuiltin(), registries, builder::withPool));

        ServerPlayConnectionEvents.JOIN.register((handler, sender, server) -> {
            dev.masterball.api.platform.PlayerDataMigration.applyPending(handler.player); // PlayerData saved by NeoForge
            PlayerEvents.fireJoin(handler.player);
        });
        ServerPlayConnectionEvents.DISCONNECT.register((handler, server) -> PlayerEvents.fireLeave(handler.player));
        ServerPlayerEvents.AFTER_RESPAWN.register(PlayerEvents::fireRespawn);
        ServerEntityWorldChangeEvents.AFTER_PLAYER_CHANGE_WORLD.register(PlayerEvents::fireChangeLevel);
        PlayerBlockBreakEvents.BEFORE.register(PlayerEvents::fireBreakBlock);
        UseItemCallback.EVENT.register(PlayerEvents::fireUseItem);
        UseBlockCallback.EVENT.register(PlayerEvents::fireUseBlock);
        UseEntityCallback.EVENT.register(PlayerEvents::fireUseEntity);
        AttackEntityCallback.EVENT.register(PlayerEvents::fireAttackEntity);
    }
}
