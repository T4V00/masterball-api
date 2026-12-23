package dev.masterball.api.mixin;

import dev.masterball.api.ApiConfig;
import dev.masterball.api.item.CardItems;
import dev.masterball.api.item.PackVisibility;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagEntry;
import net.minecraft.tags.TagLoader;
import net.minecraft.world.item.Item;

/**
 * Cards and packs hidden in recipe viewers: if showCardsInCreativeAndRecipeViewers is false, when item tags are loaded
 * all cards are added to the conventional tag "c:hidden_from_recipe_viewers", which REI (16+),
 * JEI and EMI respect. 0.4.0: the same for every booster pack (PackVisibility) if showPacksInCreativeAndRecipeViewers
 * is false. Done here rather than with a JSON to avoid writing 12,500 ids and to be able to depend on the config.
 * The tag is sent to clients with the rest, so on a server the server's config wins.
 */
@Mixin(TagLoader.class)
public abstract class TagGroupLoaderMixin {
    private static final ResourceLocation MASTERBALL$HIDDEN = ResourceLocation.fromNamespaceAndPath("c", "hidden_from_recipe_viewers");

    @Shadow @Final private String directory;

    @Inject(method = "load", at = @At("RETURN"))
    private void masterball$hideCards(CallbackInfoReturnable<Map<ResourceLocation, List<TagLoader.EntryWithSource>>> cir) {
        if (!"tags/item".equals(directory)) return;
        boolean cards = ApiConfig.cardsHidden();
        boolean packs = PackVisibility.hidden();
        if (!cards && !packs) return;
        Map<ResourceLocation, List<TagLoader.EntryWithSource>> tags = cir.getReturnValue();
        if (tags == null) return;
        // copy: the list may come from a datapack and we do not know whether it is mutable
        List<TagLoader.EntryWithSource> list = new ArrayList<>(tags.getOrDefault(MASTERBALL$HIDDEN, List.of()));
        if (cards)
            for (List<Item> l : List.of(CardItems.cards(), CardItems.aliasCards()))
                for (Item card : l)
                    list.add(new TagLoader.EntryWithSource(TagEntry.element(BuiltInRegistries.ITEM.getKey(card)), "masterball-api (config)"));
        if (packs)
            for (Item pack : PackVisibility.allPacks())
                list.add(new TagLoader.EntryWithSource(TagEntry.element(BuiltInRegistries.ITEM.getKey(pack)), "masterball-api (config)"));
        tags.put(MASTERBALL$HIDDEN, list);
    }
}
