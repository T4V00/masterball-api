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
import java.util.List;

/** Registers one card per catalog entry and the 4 packs of each set (sealed, normal, demigod, god). */
public final class CardItems {
    private static final List<Item> CARDS = new ArrayList<>();
    private static final List<Item> PACKS = new ArrayList<>();

    private CardItems() {}

    public static void registerAll() {
        if (!CARDS.isEmpty()) return;
        for (CardCatalog.SetInfo s : CardCatalog.sets()) {
            PACKS.add(register(s.id() + "/sealed_" + s.pack(), new PackItem(new Item.Properties(), s.id(), 0)));
            for (int tier = 1; tier <= 3; tier++)
                PACKS.add(register(s.id() + "/riped" + (tier + 1) + "_" + s.pack(), new PackItem(new Item.Properties(), s.id(), tier)));
            for (String leaf : s.cards().keySet())
                CARDS.add(register(s.id() + "/cards/" + leaf, new CardItem(new Item.Properties())));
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
        Registry.register(BuiltInRegistries.CREATIVE_MODE_TAB, ResourceLocation.fromNamespaceAndPath(MasterballApi.MOD_ID, "cards"), Platform.INSTANCE.creativeTab()
                .title(Component.translatable("itemGroup.masterball.cards"))
                .icon(() -> {
                    Item zard = CardInfo.item(ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "baseset/cards/bs004"));
                    return zard != null ? new ItemStack(zard) : ItemStack.EMPTY;
                })
                // With cards hidden (default option) the tab is empty and the game does not show it
                // (ItemGroup.shouldDisplay); since they are in no tab they do not show up in creative search either.
                .displayItems((ctx, entries) -> {
                    if (ApiConfig.cardsHidden()) return;
                    for (Item i : CARDS) entries.accept(i);
                })
                .build());
    }

    private static Item register(String path, Item item) {
        return Registry.register(BuiltInRegistries.ITEM, ResourceLocation.fromNamespaceAndPath(CardInfo.NS, path), item);
    }

    public static List<Item> cards() { return Collections.unmodifiableList(CARDS); }

    public static List<Item> packs() { return Collections.unmodifiableList(PACKS); }

    public static int cardCount() { return CARDS.size(); }

    public static int packCount() { return PACKS.size(); }
}
