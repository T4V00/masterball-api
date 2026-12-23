package dev.masterball.api.item;

import dev.masterball.api.card.CardCatalog;
import dev.masterball.api.card.CardInfo;
import dev.masterball.api.card.Rarity;
import net.minecraft.network.chat.Component;
import net.minecraft.network.chat.MutableComponent;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.TooltipFlag;

import java.util.List;

/** A card. Its name comes from the lang file (item.masterball.&lt;set&gt;.cards.&lt;leaf&gt;) and the client draws its image. */
public class CardItem extends Item {
    /** 2.2.0: tooltip colours of the format line (RGB). */
    public static final int POCKET_RGB = 0x7FD8FF, OFFICIAL_RGB = 0xE8B730;

    public CardItem(Properties settings) {
        super(settings);
    }

    /**
     * 1.2.1: an alias card (an old id of a card that another leaf of its set now holds, CardCatalog#aliasTarget) turns
     * into that card, count and components kept, as soon as it sits in a player's inventory (server side).
     */
    @Override
    public void inventoryTick(ItemStack stack, net.minecraft.world.level.Level level, net.minecraft.world.entity.Entity entity, int slot, boolean selected) {
        super.inventoryTick(stack, level, entity, slot, selected);
        if (level.isClientSide() || !(entity instanceof net.minecraft.world.entity.player.Player player)) return;
        ResourceLocation id = CardInfo.id(stack);
        String target = CardCatalog.aliasTarget(CardInfo.setId(id), CardInfo.cardId(id));
        if (target == null) return;
        Item to = CardInfo.item(ResourceLocation.fromNamespaceAndPath(id.getNamespace(), CardInfo.setId(id) + "/cards/" + target));
        if (to == null) return;
        net.minecraft.world.entity.player.Inventory inv = player.getInventory();
        for (int i = 0; i < inv.getContainerSize(); i++) {
            if (inv.getItem(i) == stack) { // the very stack (the slot index of inventoryTick is per compartment)
                inv.setItem(i, stack.transmuteCopy(to, stack.getCount()));
                return;
            }
        }
    }

    /** 2.2.0: one format line under the name: "TCG Pocket ◆◆◆" (cyan) or "Official TCG" (gold). */
    @Override
    public void appendHoverText(ItemStack stack, Item.TooltipContext context, List<Component> lines, TooltipFlag flag) {
        super.appendHoverText(stack, context, lines, flag);
        lines.add(formatLine(CardInfo.id(stack), Rarity.of(stack)));
    }

    /** 2.2.0: is this card / pack id from a TCG Pocket set? */
    public static boolean isPocket(ResourceLocation id) {
        CardCatalog.SetInfo s = CardCatalog.set(CardInfo.setId(id));
        return s != null && s.pocket();
    }

    /**
     * 2.2.0: the format line of a card: Pocket = "TCG Pocket" + its rarity symbols (rarity colour), official = "Official
     * TCG". {@code rarity} may be null (packs).
     */
    public static Component formatLine(ResourceLocation id, Rarity rarity) {
        if (isPocket(id)) {
            MutableComponent l = Component.translatable("masterball.pocket.pocket").withColor(POCKET_RGB);
            String sym = rarity == null ? "" : pocketSymbols(rarity);
            if (!sym.isEmpty()) l.append(Component.literal("  " + sym).withColor(rarity.color & 0xFFFFFF));
            return l;
        }
        return Component.translatable("masterball.pocket.official").withColor(OFFICIAL_RGB);
    }

    /** 2.2.0: number of Pocket rarity symbols (1..4), 0 for official rarities. */
    public static int pocketSymbolCount(Rarity r) {
        if (r == null || !r.isPocket()) return 0;
        char last = r.key.charAt(r.key.length() - 1);
        return Character.isDigit(last) ? last - '0' : 1; // pocket_crown -> 1
    }

    /** 2.2.0: the Pocket rarity as symbols: diamonds ◆, stars ★, shiny ✵, crown ♛; "" for official rarities. */
    public static String pocketSymbols(Rarity r) {
        int n = pocketSymbolCount(r);
        if (n == 0) return "";
        String s = r.key.startsWith("pocket_diamond") ? "◆" : r.key.startsWith("pocket_star") ? "★"
                : r.key.startsWith("pocket_shiny") ? "✵" : "♛";
        return s.repeat(n);
    }
}
