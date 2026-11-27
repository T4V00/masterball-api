package dev.masterball.api.fabric.mixin;

import dev.masterball.api.migrate.LegacyRescue;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.List;
import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.chunk.LevelChunk;

/** When loading a ScalperTCG block (album, pack box) that no longer exists, rescues its contents (LegacyRescue). */
@Mixin(LevelChunk.class)
public abstract class WorldChunkMixin {
    @Inject(method = "promotePendingBlockEntity", at = @At("HEAD"))
    private void masterball$rescueLegacy(BlockPos pos, CompoundTag nbt, CallbackInfoReturnable<BlockEntity> cir) {
        if (!LegacyRescue.isLegacy(nbt)) return;
        if (!(((LevelChunk) (Object) this).getLevel() instanceof ServerLevel world)) return;
        List<ItemStack> stacks = LegacyRescue.scan(nbt, world.registryAccess());
        if (stacks.isEmpty()) return;
        BlockPos at = pos.immutable();
        LegacyRescue.enqueue(world, at, stacks); // never touch the world while the chunk is loading
    }
}
