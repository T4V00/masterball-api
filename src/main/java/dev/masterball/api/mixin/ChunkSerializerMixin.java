package dev.masterball.api.mixin;

import dev.masterball.api.migrate.LegacyRescue;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.nbt.NbtList;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.ChunkSerializer;
import net.minecraft.world.chunk.WorldChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

/**
 * Rescue of ScalperTCG blocks in normally saved chunks: loading their "block_entities" goes through the
 * ChunkSerializer.getEntityLoadingCallback lambda (method_39797), which calls
 * BlockEntity.createFromNbt directly and discards unknown ids. "keepPacked" entries go through
 * WorldChunk.loadBlockEntity (WorldChunkMixin).
 */
@Mixin(ChunkSerializer.class)
public abstract class ChunkSerializerMixin {
    @Inject(method = "method_39797(Lnet/minecraft/nbt/NbtList;Lnet/minecraft/server/world/ServerWorld;Lnet/minecraft/nbt/NbtList;Lnet/minecraft/world/chunk/WorldChunk;)V",
            at = @At("HEAD"))
    private static void masterball$rescueLegacy(NbtList entities, ServerWorld world, NbtList blockEntities, WorldChunk chunk, CallbackInfo ci) {
        if (blockEntities == null) return;
        for (int i = 0; i < blockEntities.size(); i++) {
            NbtCompound nbt = blockEntities.getCompound(i);
            if (nbt.getBoolean("keepPacked") || !LegacyRescue.isLegacy(nbt)) continue;
            List<ItemStack> stacks = LegacyRescue.scan(nbt, world.getRegistryManager());
            if (stacks.isEmpty()) continue;
            BlockPos pos = BlockEntity.posFromNbt(nbt).toImmutable();
            LegacyRescue.enqueue(world, pos, stacks); // never touch the world while the chunk is loading
        }
    }
}
