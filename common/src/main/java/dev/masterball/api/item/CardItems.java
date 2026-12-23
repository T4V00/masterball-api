package dev.masterball.api.item;

import dev.masterball.api.ApiConfig;
import dev.masterball.api.MasterballApi;
import dev.masterball.api.card.CardCatalog;
import dev.masterball.api.card.CardInfo;
import dev.masterball.api.platform.Platform;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Registers one card per catalog entry and the 4 packs of each set (sealed, normal, demigod, god; for TCG Pocket sets
 * the opened types are regular / "+1" / Rare Pack, see PackContents). API 1.0: cards go in one creative tab per series.
 */
public final class CardItems {
    private static final List<Item> CARDS = new ArrayList<>();
    private static final List<Item> PACKS = new ArrayList<>();
    /** API 1.0: set id -> its card items (catalog order), for the per-series creative tabs. */
    private static final Map<String, List<Item>> BY_SET = new HashMap<>();
    /** 1.2.1: items of the catalog's alias leaves (old ids of a card another leaf now holds): registered, never listed. */
    private static final List<Item> ALIASES = new ArrayList<>();

    private CardItems() {}

    public static void registerAll() {
        if (!CARDS.isEmpty()) return;
        for (CardCatalog.SetInfo s : CardCatalog.sets()) {
            PACKS.add(register(s.id() + "/sealed_" + s.pack(), new PackItem(new Item.Properties(), s.id(), 0)));
            for (int tier = 1; tier <= 3; tier++)
                PACKS.add(register(s.id() + "/riped" + (tier + 1) + "_" + s.pack(), new PackItem(new Item.Properties(), s.id(), tier)));
            List<Item> setCards = new ArrayList<>(s.cards().size());
            for (String leaf : s.cards().keySet())
                setCards.add(register(s.id() + "/cards/" + leaf, new CardItem(new Item.Properties())));
            CARDS.addAll(setCards);
            BY_SET.put(s.id(), Collections.unmodifiableList(setCards));
            for (String leaf : CardCatalog.aliases(s.id()).keySet())
                ALIASES.add(register(s.id() + "/cards/" + leaf, new CardItem(new Item.Properties())));
        }
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, ResourceLocation.fromNamespaceAndPath(MasterballApi.MOD_ID, "packs"), Platform.INSTANCE.creativeTab()
                .title(Component.translatable("itemGroup.masterball.packs"))
                .icon(() -> PACKS.isEmpty() ? ItemStack.EMPTY : new ItemStack(PACKS.get(0)))
                // 0.4.0: with packs hidden (default option) the tab is empty, so the game hides it and the packs are
                // not in the creative search either (see PackVisibility).
                .displayItems((ctx, entries) -> {
                    if (PackVisibility.hidden()) return;
                    for (Item i : PACKS) entries.accept(i);
                })
                .build());
        // API 1.0: one card tab per series (CardCatalog.SERIES order) so no tab holds ~25k items. The first series with
        // sets keeps the old id masterball:cards; the others are masterball:cards_<series>. Series without sets get no tab.
        boolean first = true;
        for (String series : CardCatalog.series()) {
            List<CardCatalog.SetInfo> inSeries = CardCatalog.sets(series);
            if (inSeries.isEmpty()) continue;
            String tabId = first ? "cards" : "cards_" + series;
            first = false;
            Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, ResourceLocation.fromNamespaceAndPath(MasterballApi.MOD_ID, tabId), Platform.INSTANCE.creativeTab()
                    .title(Component.translatable("itemGroup.masterball.cards.series", Component.translatable("masterball.series." + series)))
                    .icon(() -> {
                        if (inSeries.stream().anyMatch(s -> s.id().equals("baseset"))) { // Base Set Charizard, as before
                            Item zard = CardInfo.item(ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "baseset/cards/bs004"));
                            if (zard != null) return new ItemStack(zard);
                        }
                        for (CardCatalog.SetInfo s : inSeries) {
                            List<Item> l = BY_SET.getOrDefault(s.id(), List.of());
                            if (!l.isEmpty()) return new ItemStack(l.get(0));
                        }
                        return ItemStack.EMPTY;
                    })
                    // With cards hidden (default option) the tab is empty and the game does not show it
                    // (ItemGroup.shouldDisplay); since they are in no tab they do not show up in creative search either.
                    .displayItems((ctx, entries) -> {
                        if (ApiConfig.cardsHidden()) return;
                        for (CardCatalog.SetInfo s : inSeries)
                            for (Item i : BY_SET.getOrDefault(s.id(), List.of())) entries.accept(i);
                    })
                    .build());
        }
    }

    /** API 1.0: the card items of one set, in catalog order (empty for an unknown set). */
    public static List<Item> cards(String set) { return BY_SET.getOrDefault(set, List.of()); }

    private static Item register(String path, Item item) {
        return Registry.register(BuiltInRegistries.ITEM, ResourceLocation.fromNamespaceAndPath(CardInfo.NS, path), item);
    }

    public static List<Item> cards() { return Collections.unmodifiableList(CARDS); }

    public static List<Item> packs() { return Collections.unmodifiableList(PACKS); }

    /**
     * 1.2.1: card items of alias leaves (CardCatalog#aliases): not in {@link #cards()} (pools, binders, tabs), but they
     * need a model and a renderer like any card.
     */
    public static List<Item> aliasCards() { return Collections.unmodifiableList(ALIASES); }

    public static int cardCount() { return CARDS.size(); }

    public static int packCount() { return PACKS.size(); }
}
