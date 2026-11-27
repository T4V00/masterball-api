package dev.masterball.api.platform.event;

import com.mojang.brigadier.CommandDispatcher;
import net.minecraft.commands.CommandBuildContext;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.core.HolderLookup;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.level.storage.loot.LootPool;
import net.minecraft.world.level.storage.loot.LootTable;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/** Server lifecycle, world, entity, command and loot events (logical server: dedicated or integrated). */
public final class ServerEvents {
    private ServerEvents() {}

    /** End of every server tick. */
    public static final Event<Consumer<MinecraftServer>> TICK_END = new Event<>();
    /** End of every tick of each world. */
    public static final Event<Consumer<ServerLevel>> LEVEL_TICK_END = new Event<>();
    public static final Event<Consumer<MinecraftServer>> STARTED = new Event<>();
    public static final Event<Consumer<MinecraftServer>> STOPPING = new Event<>();
    public static final Event<Consumer<MinecraftServer>> STOPPED = new Event<>();
    /** After /reload finished (success = the new data was applied). */
    public static final Event<BiConsumer<MinecraftServer, Boolean>> DATAPACK_RELOADED = new Event<>();
    public static final Event<CommandRegistration> COMMANDS = new Event<>();
    /** An entity was added to a server world (spawned or loaded with its chunk). */
    public static final Event<BiConsumer<Entity, ServerLevel>> ENTITY_LOAD = new Event<>();
    /** A living entity died (after the death was processed). */
    public static final Event<BiConsumer<LivingEntity, DamageSource>> LIVING_DEATH = new Event<>();
    /** A loot table is being loaded: lets mods add pools to it. */
    public static final Event<LootModify> LOOT_TABLE = new Event<>();

    @FunctionalInterface
    public interface CommandRegistration {
        void register(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context, Commands.CommandSelection selection);
    }

    @FunctionalInterface
    public interface LootModify {
        /**
         * @param builtin true for tables from the game / mods, false for tables replaced by a data pack
         * @param addPool adds a pool to the table
         */
        void modify(ResourceKey<LootTable> key, boolean builtin, HolderLookup.Provider registries, Consumer<LootPool.Builder> addPool);
    }

    // ------------------------------------------------------------------ fire methods (loader modules only)

    public static void fireTickEnd(MinecraftServer server) { for (var l : TICK_END.listeners()) l.accept(server); }

    public static void fireLevelTickEnd(ServerLevel level) { for (var l : LEVEL_TICK_END.listeners()) l.accept(level); }

    public static void fireStarted(MinecraftServer server) { for (var l : STARTED.listeners()) l.accept(server); }

    public static void fireStopping(MinecraftServer server) { for (var l : STOPPING.listeners()) l.accept(server); }

    public static void fireStopped(MinecraftServer server) { for (var l : STOPPED.listeners()) l.accept(server); }

    public static void fireDatapackReloaded(MinecraftServer server, boolean success) {
        for (var l : DATAPACK_RELOADED.listeners()) l.accept(server, success);
    }

    public static void fireCommands(CommandDispatcher<CommandSourceStack> dispatcher, CommandBuildContext context, Commands.CommandSelection selection) {
        for (var l : COMMANDS.listeners()) l.register(dispatcher, context, selection);
    }

    public static void fireEntityLoad(Entity entity, ServerLevel level) { for (var l : ENTITY_LOAD.listeners()) l.accept(entity, level); }

    public static void fireLivingDeath(LivingEntity entity, DamageSource source) { for (var l : LIVING_DEATH.listeners()) l.accept(entity, source); }

    public static void fireLootTable(ResourceKey<LootTable> key, boolean builtin, HolderLookup.Provider registries, Consumer<LootPool.Builder> addPool) {
        for (var l : LOOT_TABLE.listeners()) l.modify(key, builtin, registries, addPool);
    }
}
