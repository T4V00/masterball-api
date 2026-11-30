package dev.masterball.api.neoforge.compat.rei;

import dev.masterball.api.ApiConfig;
import dev.masterball.api.card.CardInfo;
import dev.masterball.api.item.PackVisibility;
import me.shedaniel.rei.api.client.plugins.REIClientPlugin;
import me.shedaniel.rei.api.client.registry.entry.EntryRegistry;
import me.shedaniel.rei.api.common.entry.EntryStack;
import me.shedaniel.rei.forge.REIPluginClient;
import net.minecraft.world.item.ItemStack;
import java.util.function.Predicate;

/**
 * NeoForge twin of the Fabric REI plugin: REI finds it through the {@link REIPluginClient} annotation only when REI is
 * installed (compiled against REI without bundling it). With cards hidden it removes them from REI's list before they
 * are drawn; booster packs too while showPacksInCreativeAndRecipeViewers is off. JEI/EMI keep using the
 * c:hidden_from_recipe_viewers tag. High priority so it runs after the default plugin, which adds all items.
 */
@REIPluginClient
public class MasterballReiPluginNeoForge implements REIClientPlugin {
    @Override
    public double getPriority() {
        return 1000;
    }

    @Override
    public void registerEntries(EntryRegistry registry) {
        boolean cards = ApiConfig.cardsHidden();
        boolean packs = PackVisibility.hidden();
        if (!cards && !packs) return;
        Predicate<EntryStack<?>> hide = e -> e.getValue() instanceof ItemStack stack
                && ((cards && CardInfo.isCard(stack)) || (packs && PackVisibility.isPack(stack)));
        registry.removeEntryIf(hide);
    }
}
