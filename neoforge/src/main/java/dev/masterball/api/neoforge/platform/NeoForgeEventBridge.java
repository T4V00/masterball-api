package dev.masterball.api.neoforge.platform;

import dev.masterball.api.platform.event.PlayerEvents;
import dev.masterball.api.platform.event.ServerEvents;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.EntityHitResult;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.neoforge.event.LootTableLoadEvent;
import net.neoforged.neoforge.event.OnDatapackSyncEvent;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent;
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent;
import net.neoforged.neoforge.event.entity.player.PlayerEvent;
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent;
import net.neoforged.neoforge.event.level.BlockEvent;
import net.neoforged.neoforge.event.server.ServerStartedEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.server.ServerStoppingEvent;
import net.neoforged.neoforge.event.tick.LevelTickEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;

import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/** Forwards NeoForge's game events to the shared {@link ServerEvents} / {@link PlayerEvents}. */
public final class NeoForgeEventBridge {
    private static boolean installed;
    /** Player entity before a respawn (PlayerEvent.Clone), until PlayerRespawnEvent fires for the new one. */
    private static final Map<UUID, ServerPlayer> OLD_PLAYERS = new ConcurrentHashMap<>();

    private NeoForgeEventBridge() {}

    public static void install(IEventBus bus) {
        if (installed) return;
        installed = true;
        bus.addListener(ServerTickEvent.Post.class, e -> ServerEvents.fireTickEnd(e.getServer()));
        bus.addListener(LevelTickEvent.Post.class, e -> {
            if (e.getLevel() instanceof ServerLevel level) ServerEvents.fireLevelTickEnd(level);
        });
        bus.addListener(ServerStartedEvent.class, e -> ServerEvents.fireStarted(e.getServer()));
        bus.addListener(ServerStoppingEvent.class, e -> ServerEvents.fireStopping(e.getServer()));
        bus.addListener(ServerStoppedEvent.class, e -> {
            OLD_PLAYERS.clear();
            ServerEvents.fireStopped(e.getServer());
        });
        // fired for every player after /reload (player == null); per-player syncs on join are skipped
        bus.addListener(OnDatapackSyncEvent.class, e -> {
            if (e.getPlayer() == null) ServerEvents.fireDatapackReloaded(e.getPlayerList().getServer(), true);
        });
        bus.addListener(RegisterCommandsEvent.class, e -> ServerEvents.fireCommands(e.getDispatcher(), e.getBuildContext(), e.getCommandSelection()));
        // Fabric's ENTITY_LOAD fires once the entity is in the level; EntityJoinLevelEvent fires before it is added and can
        // still be cancelled. LOWEST runs after every other listener, and cancelled events never reach it (receiveCanceled
        // is false), so ENTITY_LOAD only fires for an entity that really joins.
        bus.addListener(EventPriority.LOWEST, EntityJoinLevelEvent.class, e -> {
            if (e.getLevel() instanceof ServerLevel level) ServerEvents.fireEntityLoad(e.getEntity(), level);
        });
        bus.addListener(EventPriority.LOWEST, LivingDeathEvent.class, e -> {
            if (!e.isCanceled() && !e.getEntity().level().isClientSide) ServerEvents.fireLivingDeath(e.getEntity(), e.getSource());
        });
        bus.addListener(LootTableLoadEvent.class, e ->
                ServerEvents.fireLootTable(e.getKey(), true, e.getRegistries(), pool -> e.getTable().addPool(pool.build())));

        bus.addListener(PlayerEvent.PlayerLoggedInEvent.class, e -> {
            if (!(e.getEntity() instanceof ServerPlayer p)) return;
            dev.masterball.api.platform.PlayerDataMigration.applyPending(p); // PlayerData saved by Fabric
            PlayerEvents.fireJoin(p);
        });
        bus.addListener(PlayerEvent.PlayerLoggedOutEvent.class, e -> {
            if (e.getEntity() instanceof ServerPlayer p) {
                OLD_PLAYERS.remove(p.getUUID());
                PlayerEvents.fireLeave(p);
            }
        });
        bus.addListener(PlayerEvent.Clone.class, e -> {
            if (e.getOriginal() instanceof ServerPlayer old) OLD_PLAYERS.put(old.getUUID(), old);
        });
        bus.addListener(PlayerEvent.PlayerRespawnEvent.class, e -> {
            if (!(e.getEntity() instanceof ServerPlayer p)) return;
            ServerPlayer old = OLD_PLAYERS.remove(p.getUUID());
            PlayerEvents.fireRespawn(old != null ? old : p, p, e.isEndConquered());
        });
        bus.addListener(PlayerEvent.PlayerChangedDimensionEvent.class, e -> {
            if (!(e.getEntity() instanceof ServerPlayer p)) return;
            MinecraftServer server = p.server;
            ServerLevel from = server.getLevel(e.getFrom()), to = server.getLevel(e.getTo());
            if (from != null && to != null) PlayerEvents.fireChangeLevel(p, from, to);
        });
        // BreakEvent fires before vanilla's own checks, but CommonHooks.fireBlockBreak posts it already cancelled when
        // vanilla would refuse the break (blockActionRestricted / adventure mode, an item that can't attack blocks such as
        // a sword in creative, game master blocks), and cancelled events never reach this listener: BREAK_BLOCK fires for
        // the same breaks as Fabric's PlayerBlockBreakEvents.BEFORE.
        bus.addListener(BlockEvent.BreakEvent.class, e -> {
            if (!(e.getLevel() instanceof Level level)) return;
            if (!PlayerEvents.fireBreakBlock(level, e.getPlayer(), e.getPos(), e.getState(), level.getBlockEntity(e.getPos())))
                e.setCanceled(true);
        });
        bus.addListener(PlayerInteractEvent.RightClickItem.class, e -> {
            // client side: MultiPlayerGameModeMixin fires USE_ITEM itself (so a FAIL / CONSUME keeps the packet from being sent)
            if (e.getLevel().isClientSide()) return;
            InteractionResultHolder<ItemStack> r = PlayerEvents.fireUseItem(e.getEntity(), e.getLevel(), e.getHand());
            if (r.getResult() != InteractionResult.PASS) {
                e.setCanceled(true);
                e.setCancellationResult(r.getResult());
            }
        });
        // USE_BLOCK / USE_ENTITY / ATTACK_ENTITY: client side is fired by MultiPlayerGameModeMixin (before the packet)
        bus.addListener(PlayerInteractEvent.RightClickBlock.class, e -> {
            if (e.getLevel().isClientSide()) return;
            InteractionResult r = PlayerEvents.fireUseBlock(e.getEntity(), e.getLevel(), e.getHand(), e.getHitVec());
            if (r != InteractionResult.PASS) {
                e.setCanceled(true);
                e.setCancellationResult(r);
            }
        });
        bus.addListener(PlayerInteractEvent.EntityInteract.class, e -> {
            if (e.getLevel().isClientSide()) return;
            InteractionResult r = PlayerEvents.fireUseEntity(e.getEntity(), e.getLevel(), e.getHand(), e.getTarget(), null);
            if (r != InteractionResult.PASS) {
                e.setCanceled(true);
                e.setCancellationResult(r);
            }
        });
        bus.addListener(PlayerInteractEvent.EntityInteractSpecific.class, e -> {
            if (e.getLevel().isClientSide()) return;
            Entity target = e.getTarget();
            // NeoForge gives the hit position relative to the entity; Fabric's hit result is in world coordinates
            EntityHitResult hit = new EntityHitResult(target, e.getLocalPos().add(target.position()));
            InteractionResult r = PlayerEvents.fireUseEntity(e.getEntity(), e.getLevel(), e.getHand(), target, hit);
            if (r != InteractionResult.PASS) {
                e.setCanceled(true);
                e.setCancellationResult(r);
            }
        });
        bus.addListener(AttackEntityEvent.class, e -> {
            if (e.getEntity().level().isClientSide()) return;
            InteractionResult r = PlayerEvents.fireAttackEntity(e.getEntity(), e.getEntity().level(), InteractionHand.MAIN_HAND, e.getTarget(), null);
            if (r != InteractionResult.PASS) e.setCanceled(true);
        });
    }
}
