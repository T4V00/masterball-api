package dev.masterball.api.mixin;

import dev.masterball.api.ApiConfig;
import dev.masterball.api.item.CardItems;
import net.minecraft.item.Item;
import net.minecraft.registry.Registries;
import net.minecraft.registry.tag.TagEntry;
import net.minecraft.registry.tag.TagGroupLoader;
import net.minecraft.util.Identifier;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Cards hidden in recipe viewers: if showCardsInCreativeAndRecipeViewers is false, when item tags are loaded
 * all cards are added to the conventional tag "c:hidden_from_recipe_viewers", which REI (16+),
 * JEI and EMI respect. Done here rather than with a JSON to avoid writing 12,500 ids and to be able to depend on the config.
 * The tag is sent to clients with the rest, so on a server the server's config wins.
 */
@Mixin(TagGroupLoader.class)
public abstract class TagGroupLoaderMixin {
    private static final Identifier MASTERBALL$HIDDEN = Identifier.of("c", "hidden_from_recipe_viewers");

    @Shadow @Final private String dataType;

    @Inject(method = "loadTags", at = @At("RETURN"))
    private void masterball$hideCards(CallbackInfoReturnable<Map<Identifier, List<TagGroupLoader.TrackedEntry>>> cir) {
        if (!"tags/item".equals(dataType) || !ApiConfig.cardsHidden()) return;
        Map<Identifier, List<TagGroupLoader.TrackedEntry>> tags = cir.getReturnValue();
        if (tags == null) return;
        // copy: the list may come from a datapack and we do not know whether it is mutable
        List<TagGroupLoader.TrackedEntry> list = new ArrayList<>(tags.getOrDefault(MASTERBALL$HIDDEN, List.of()));
        for (Item card : CardItems.cards())
            list.add(new TagGroupLoader.TrackedEntry(TagEntry.create(Registries.ITEM.getId(card)), "masterball-api (config)"));
        tags.put(MASTERBALL$HIDDEN, list);
    }
}
