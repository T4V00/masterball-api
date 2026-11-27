package dev.masterball.api.item;

import dev.masterball.api.card.CardInfo;
import dev.masterball.api.pack.PackContents;
import net.minecraft.entity.player.PlayerEntity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.sound.SoundCategory;
import net.minecraft.sound.SoundEvents;
import net.minecraft.util.Hand;
import net.minecraft.util.Identifier;
import net.minecraft.util.TypedActionResult;
import net.minecraft.world.World;

import java.util.List;

/**
 * A set's pack. tier 0 = sealed; 1 normal, 2 demigod, 3 god = opened.
 * Simple use (without MasterBall Traders Co., which intercepts the click for its animation): the sealed one opens and gives
 * the rolled opened pack ({@link PackContents#rollTier}); the opened one gives its cards ({@link PackContents#open}).
 */
public class PackItem extends Item {
    public final String set;
    public final int tier;

    public PackItem(Settings settings, String set, int tier) {
        super(settings);
        this.set = set;
        this.tier = tier;
    }

    @Override
    public TypedActionResult<ItemStack> use(World world, PlayerEntity user, Hand hand) {
        ItemStack stack = user.getStackInHand(hand);
        if (world.isClient) return TypedActionResult.success(stack);
        List<ItemStack> got;
        if (tier == 0) {
            Identifier ripped = CardInfo.rippedOf(set, PackContents.rollTier(user.getRandom()));
            Item item = ripped == null ? null : CardInfo.item(ripped);
            got = item == null ? List.of() : List.of(new ItemStack(item));
        } else {
            got = PackContents.open(set, tier, user.getRandom());
        }
        if (got.isEmpty()) return TypedActionResult.fail(stack);
        stack.decrementUnlessCreative(1, user);
        for (ItemStack st : got) user.getInventory().offerOrDrop(st);
        world.playSound(null, user.getBlockPos(), SoundEvents.ITEM_BOOK_PAGE_TURN, SoundCategory.PLAYERS, 1f, tier == 0 ? 1.4f : 1f);
        return TypedActionResult.consume(stack);
    }
}
