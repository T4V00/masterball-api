package dev.masterball.api.mixin;

import dev.masterball.api.migrate.LegacyRescue;
import net.minecraft.block.entity.BlockEntity;
import net.minecraft.item.ItemStack;
import net.minecraft.nbt.NbtCompound;
import net.minecraft.server.world.ServerWorld;
import net.minecraft.util.math.BlockPos;
import net.minecraft.world.chunk.WorldChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;

/** When loading a ScalperTCG block (album, pack box) that no longer exists, rescues its contents (LegacyRescue). */
@Mixin(WorldChunk.class)
public abstract class WorldChunkMixin {
    @Inject(method = "loadBlockEntity", at = @At("HEAD"))
    private void masterball$rescueLegacy(BlockPos pos, NbtCompound nbt, CallbackInfoReturnable<BlockEntity> cir) {
        if (!LegacyRescue.isLegacy(nbt)) return;
        if (!(((WorldChunk) (Object) this).getWorld() instanceof ServerWorld world)) return;
        List<ItemStack> stacks = LegacyRescue.scan(nbt, world.getRegistryManager());
        if (stacks.isEmpty()) return;
        BlockPos at = pos.toImmutable();
        LegacyRescue.enqueue(world, at, stacks); // never touch the world while the chunk is loading
    }
}
