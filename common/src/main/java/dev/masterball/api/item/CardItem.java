package dev.masterball.api.item;

import net.minecraft.world.item.Item;

/** A card. Its name comes from the lang file (item.masterball.&lt;set&gt;.cards.&lt;leaf&gt;) and the client draws its image. */
public class CardItem extends Item {
    public CardItem(Properties settings) {
        super(settings);
    }
}
