package dev.masterball.api.platform.event;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.BlockHitResult;
import net.minecraft.world.phys.EntityHitResult;
import org.jetbrains.annotations.Nullable;

import java.util.function.Consumer;

/**
 * Player events. Interaction events (use / attack / break) fire on both logical sides like the Fabric callbacks;
 * the first listener that does not return PASS decides.
 */
public final class PlayerEvents {
    private PlayerEvents() {}

    /** A player finished joining the server. */
    public static final Event<Consumer<ServerPlayer>> JOIN = new Event<>();
    /** A player left the server (disconnect). */
    public static final Event<Consumer<ServerPlayer>> LEAVE = new Event<>();
    public static final Event<Respawn> RESPAWN = new Event<>();
    /** A player moved to another dimension (portal, /tp...). */
    public static final Event<ChangeLevel> CHANGE_LEVEL = new Event<>();
    public static final Event<BreakBlock> BREAK_BLOCK = new Event<>();
    public static final Event<UseItem> USE_ITEM = new Event<>();
    public static final Event<UseBlock> USE_BLOCK = new Event<>();
    public static final Event<UseEntity> USE_ENTITY = new Event<>();
    public static final Event<UseEntity> ATTACK_ENTITY = new Event<>();

    @FunctionalInterface
    public interface Respawn {
        /** @param alive true when the "respawn" is a return from the End */
        void respawn(ServerPlayer oldPlayer, ServerPlayer newPlayer, boolean alive);
    }

    @FunctionalInterface
    public interface ChangeLevel {
        void changed(ServerPlayer player, ServerLevel from, ServerLevel to);
    }

    @FunctionalInterface
    public interface BreakBlock {
        /** @return false to cancel the break */
        boolean beforeBreak(Level level, Player player, BlockPos pos, BlockState state, @Nullable BlockEntity blockEntity);
    }

    @FunctionalInterface
    public interface UseItem {
        InteractionResultHolder<ItemStack> use(Player player, Level level, InteractionHand hand);
    }

    @FunctionalInterface
    public interface UseBlock {
        InteractionResult use(Player player, Level level, InteractionHand hand, BlockHitResult hit);
    }

    @FunctionalInterface
    public interface UseEntity {
        InteractionResult use(Player player, Level level, InteractionHand hand, Entity entity, @Nullable EntityHitResult hit);
    }

    // ------------------------------------------------------------------ fire methods (loader modules only)

    public static void fireJoin(ServerPlayer player) { for (var l : JOIN.listeners()) l.accept(player); }

    public static void fireLeave(ServerPlayer player) { for (var l : LEAVE.listeners()) l.accept(player); }

    public static void fireRespawn(ServerPlayer oldPlayer, ServerPlayer newPlayer, boolean alive) {
        for (var l : RESPAWN.listeners()) l.respawn(oldPlayer, newPlayer, alive);
    }

    public static void fireChangeLevel(ServerPlayer player, ServerLevel from, ServerLevel to) {
        for (var l : CHANGE_LEVEL.listeners()) l.changed(player, from, to);
    }

    /** @return false if a listener cancelled the break */
    public static boolean fireBreakBlock(Level level, Player player, BlockPos pos, BlockState state, @Nullable BlockEntity be) {
        for (var l : BREAK_BLOCK.listeners()) if (!l.beforeBreak(level, player, pos, state, be)) return false;
        return true;
    }

    public static InteractionResultHolder<ItemStack> fireUseItem(Player player, Level level, InteractionHand hand) {
        for (var l : USE_ITEM.listeners()) {
            InteractionResultHolder<ItemStack> r = l.use(player, level, hand);
            if (r.getResult() != InteractionResult.PASS) return r;
        }
        return InteractionResultHolder.pass(ItemStack.EMPTY);
    }

    public static InteractionResult fireUseBlock(Player player, Level level, InteractionHand hand, BlockHitResult hit) {
        for (var l : USE_BLOCK.listeners()) {
            InteractionResult r = l.use(player, level, hand, hit);
            if (r != InteractionResult.PASS) return r;
        }
        return InteractionResult.PASS;
    }

    public static InteractionResult fireUseEntity(Player player, Level level, InteractionHand hand, Entity entity, @Nullable EntityHitResult hit) {
        for (var l : USE_ENTITY.listeners()) {
            InteractionResult r = l.use(player, level, hand, entity, hit);
            if (r != InteractionResult.PASS) return r;
        }
        return InteractionResult.PASS;
    }

    public static InteractionResult fireAttackEntity(Player player, Level level, InteractionHand hand, Entity entity, @Nullable EntityHitResult hit) {
        for (var l : ATTACK_ENTITY.listeners()) {
            InteractionResult r = l.use(player, level, hand, entity, hit);
            if (r != InteractionResult.PASS) return r;
        }
        return InteractionResult.PASS;
    }
}
