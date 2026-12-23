package dev.masterball.api.item;

import dev.masterball.api.card.CardInfo;
import dev.masterball.api.pack.PackContents;
import java.util.List;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.sounds.SoundEvents;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResultHolder;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;
import net.minecraft.world.level.Level;

/**
 * A set's pack. tier 0 = sealed; 1 normal, 2 demigod, 3 god = opened.
 * Simple use (without MasterBall Traders Co., which intercepts the click for its animation): the sealed one opens and gives
 * the rolled opened pack ({@link PackContents#rollTier}); the opened one gives its cards ({@link PackContents#open}).
 */
public class PackItem extends Item {
    public final String set;
    public final int tier;

    public PackItem(Properties settings, String set, int tier) {
        super(settings);
        this.set = set;
        this.tier = tier;
    }

    /** 2.2.0: one format line under the name: "TCG Pocket pack" (cyan) or "Official TCG pack" (gold). */
    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<net.minecraft.network.chat.Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, context, lines, flag);
        boolean pocket = CardItem.isPocket(CardInfo.id(stack));
        // 2.2.0: trainer kits, promos and energy bundles are not booster packs: say "Official TCG product" for them
        boolean realPack = dev.masterball.api.card.ProductKind.of(stack) == dev.masterball.api.card.ProductKind.PACK;
        lines.add(net.minecraft.network.chat.Component.translatable(pocket ? "masterball.pocket.pack.pocket" : realPack ? "masterball.pocket.pack.official" : "masterball.pocket.product.official")
                .withColor(pocket ? CardItem.POCKET_RGB : CardItem.OFFICIAL_RGB));
    }

    @Override
    public InteractionResultHolder<ItemStack> use(Level world, Player user, InteractionHand hand) {
        ItemStack stack = user.getItemInHand(hand);
        if (world.isClientSide) return InteractionResultHolder.success(stack);
        List<ItemStack> got;
        if (tier == 0) {
            ResourceLocation ripped = CardInfo.rippedOf(set, PackContents.rollTier(set, user.getRandom()));
            Item item = ripped == null ? null : CardInfo.item(ripped);
            got = item == null ? List.of() : List.of(new ItemStack(item));
        } else {
            got = PackContents.open(set, tier, user.getRandom());
        }
        if (got.isEmpty()) return InteractionResultHolder.fail(stack);
        stack.consume(1, user);
        for (ItemStack st : got) user.getInventory().placeItemBackInInventory(st);
        world.playSound(null, user.blockPosition(), SoundEvents.BOOK_PAGE_TURN, SoundSource.PLAYERS, 1f, tier == 0 ? 1.4f : 1f);
        return InteractionResultHolder.consume(stack);
    }
}
