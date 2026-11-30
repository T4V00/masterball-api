package dev.masterball.legacy;

import dev.masterball.api.card.CardInfo;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.TagParser;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BarrelBlockEntity;
import java.util.List;

/**
 * Self-check of the migration (the checks MasterBall Traders Co.'s "masterball_api" selftest ran before 0.4.0, when the
 * conversion lived in the API). Called reflectively by that selftest when this mod is installed. Throws
 * IllegalStateException on failure; places a barrel at base (and up to 2 blocks above it are cleared).
 *
 * @return number of items rescued from the test album
 */
public final class LegacySelfTest {
    private LegacySelfTest() {}

    public static int run(ServerLevel world, BlockPos base) throws Exception {
        if (!MasterballLegacy.active()) throw new IllegalStateException("ScalperTCG is installed: the migration is inactive");
        Item zardItem = BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "baseset/cards/bs004"));
        var regs = world.registryAccess();
        // registry aliases
        if (BuiltInRegistries.ITEM.get(ResourceLocation.fromNamespaceAndPath(MasterballLegacy.SCALPER_NS, "baseset/cards/bs004")) != zardItem
                || !BuiltInRegistries.ITEM.containsKey(ResourceLocation.fromNamespaceAndPath(MasterballLegacy.SCALPER_NS, "mew151/sealed_mew151")))
            throw new IllegalStateException("the registry does not convert cobbletcg: ids");
        if (!MasterballLegacy.migrate(ResourceLocation.fromNamespaceAndPath(MasterballLegacy.SCALPER_NS, "mew151/cards/mew006"))
                .equals(ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "mew151/cards/mew006")))
            throw new IllegalStateException("migrate(ResourceLocation)");
        // saved ItemStack
        var old = new CompoundTag();
        old.putString("id", MasterballLegacy.SCALPER_NS + ":baseset/cards/bs004");
        old.putInt("count", 3);
        ItemStack conv = ItemStack.parse(regs, old).orElse(ItemStack.EMPTY);
        if (conv.getItem() != zardItem || conv.getCount() != 3) throw new IllegalStateException("ItemStack saved with a cobbletcg id is not converted: " + conv);
        // removed TCG Pocket set saved with the old namespace: discarded, and stripped from a container without losing it
        if (!dev.masterball.api.card.CardCatalog.isRemovedId(MasterballLegacy.SCALPER_NS + ":misland/sealed_misland"))
            throw new IllegalStateException("cobbletcg: TCG Pocket ids are not treated as removed");
        var pocketShulker = ItemStack.parse(regs, TagParser.parseTag("{id:\"minecraft:shulker_box\",count:1,components:{\"minecraft:container\":[{slot:0,item:{id:\"cobbletcg:misland/sealed_misland\",count:1}},{slot:1,item:{id:\"masterball:baseset/cards/bs004\",count:1}}]}}")).orElse(ItemStack.EMPTY);
        var pocketCont = pocketShulker.get(net.minecraft.core.component.DataComponents.CONTAINER);
        if (pocketShulker.isEmpty() || pocketCont == null || pocketCont.nonEmptyStream().count() != 1)
            throw new IllegalStateException("box with a cobbletcg: TCG Pocket pack: " + pocketShulker);
        // ScalperTCG album (unknown structure): every item inside is rescued into barrels
        var album = TagParser.parseTag("{id:\"cobbletcg:album_block_entity\",AlbumId:\"mew151\",CustomInventory:[{SlotFullIndex:5,"
                + "itemStack:{id:\"cobbletcg:mew151/cards/mew006\",count:1}}],Items:[{Slot:0b,id:\"cobbletcg:mew151/sealed_mew151\",count:2}]}");
        if (!LegacyRescue.isLegacy(album)) throw new IllegalStateException("album not recognised as a ScalperTCG block");
        List<ItemStack> rescued = LegacyRescue.scan(album, regs);
        if (rescued.size() != 2) throw new IllegalStateException("album rescue: " + rescued);
        for (int k = 0; k < 3; k++) world.setBlockAndUpdate(base.above(k), Blocks.AIR.defaultBlockState());
        LegacyRescue.place(world, base, rescued);
        if (!(world.getBlockEntity(base) instanceof BarrelBlockEntity barrel) || barrel.getItem(0).isEmpty())
            throw new IllegalStateException("the rescue did not leave a barrel with the cards");
        return rescued.size();
    }
}
