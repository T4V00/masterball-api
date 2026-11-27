package dev.masterball.api.fabric.mixin;

import dev.masterball.api.migrate.LegacyRescue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.storage.ChunkSerializer;

/**
 * Rescue of ScalperTCG blocks in normally saved chunks: loading their "block_entities" goes through the
 * ChunkSerializer.getEntityLoadingCallback lambda (method_39797), which calls
 * BlockEntity.createFromNbt directly and discards unknown ids. "keepPacked" entries go through
 * WorldChunk.loadBlockEntity (WorldChunkMixin).
 */
@Mixin(ChunkSerializer.class)
public abstract class ChunkSerializerMixin {
    @Inject(method = "method_39797(Lnet/minecraft/nbt/ListTag;Lnet/minecraft/server/level/ServerLevel;Lnet/minecraft/nbt/ListTag;Lnet/minecraft/world/level/chunk/LevelChunk;)V",
            at = @At("HEAD"))
    private static void masterball$rescueLegacy(ListTag entities, ServerLevel world, ListTag blockEntities, LevelChunk chunk, CallbackInfo ci) {
        if (blockEntities == null) return;
        for (int i = 0; i < blockEntities.size(); i++) {
            CompoundTag nbt = blockEntities.getCompound(i);
            if (nbt.getBoolean("keepPacked") || !LegacyRescue.isLegacy(nbt)) continue;
            List<ItemStack> stacks = LegacyRescue.scan(nbt, world.registryAccess());
            if (stacks.isEmpty()) continue;
            BlockPos pos = BlockEntity.getPosFromTag(nbt).immutable();
            LegacyRescue.enqueue(world, pos, stacks); // never touch the world while the chunk is loading
        }
    }
}
