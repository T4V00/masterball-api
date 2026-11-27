package dev.masterball.api.item;

import dev.masterball.api.ApiConfig;
import dev.masterball.api.MasterballApi;
import dev.masterball.api.card.CardCatalog;
import dev.masterball.api.card.CardInfo;
import net.fabricmc.fabric.api.itemgroup.v1.FabricItemGroup;
import net.minecraft.item.Item;
import net.minecraft.item.ItemGroup;
import net.minecraft.item.ItemStack;
import net.minecraft.registry.Registries;
import net.minecraft.registry.Registry;
import net.minecraft.text.Text;
import net.minecraft.util.Identifier;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/** Registers one card per catalog entry and the 4 packs of each set (sealed, normal, demigod, god). */
public final class CardItems {
    private static final List<Item> CARDS = new ArrayList<>();
    private static final List<Item> PACKS = new ArrayList<>();

    private CardItems() {}

    public static void registerAll() {
        if (!CARDS.isEmpty()) return;
        for (CardCatalog.SetInfo s : CardCatalog.sets()) {
            PACKS.add(register(s.id() + "/sealed_" + s.pack(), new PackItem(new Item.Settings(), s.id(), 0)));
            for (int tier = 1; tier <= 3; tier++)
                PACKS.add(register(s.id() + "/riped" + (tier + 1) + "_" + s.pack(), new PackItem(new Item.Settings(), s.id(), tier)));
            for (String leaf : s.cards().keySet())
                CARDS.add(register(s.id() + "/cards/" + leaf, new CardItem(new Item.Settings())));
        }
        Registry.register(Registries.ITEM_GROUP, Identifier.of(MasterballApi.MOD_ID, "packs"), FabricItemGroup.builder()
                .displayName(Text.translatable("itemGroup.masterball.packs"))
                .icon(() -> PACKS.isEmpty() ? ItemStack.EMPTY : new ItemStack(PACKS.get(0)))
                .entries((ctx, entries) -> { for (Item i : PACKS) entries.add(i); })
                .build());
        Registry.register(Registries.ITEM_GROUP, Identifier.of(MasterballApi.MOD_ID, "cards"), FabricItemGroup.builder()
                .displayName(Text.translatable("itemGroup.masterball.cards"))
                .icon(() -> {
                    Item zard = CardInfo.item(Identifier.of(CardInfo.NS, "baseset/cards/bs004"));
                    return zard != null ? new ItemStack(zard) : ItemStack.EMPTY;
                })
                // With cards hidden (default option) the tab is empty and the game does not show it
                // (ItemGroup.shouldDisplay); since they are in no tab they do not show up in creative search either.
                .entries((ctx, entries) -> {
                    if (ApiConfig.cardsHidden()) return;
                    for (Item i : CARDS) entries.add(i);
                })
                .build());
    }

    private static Item register(String path, Item item) {
        return Registry.register(Registries.ITEM, Identifier.of(CardInfo.NS, path), item);
    }

    public static List<Item> cards() { return Collections.unmodifiableList(CARDS); }

    public static List<Item> packs() { return Collections.unmodifiableList(PACKS); }

    public static int cardCount() { return CARDS.size(); }

    public static int packCount() { return PACKS.size(); }
}
