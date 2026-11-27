package dev.masterball.api.fabric.compat.rei;

import dev.masterball.api.ApiConfig;
import dev.masterball.api.card.CardInfo;
import me.shedaniel.rei.api.client.plugins.REIClientPlugin;
import me.shedaniel.rei.api.client.registry.entry.EntryRegistry;
import me.shedaniel.rei.api.common.entry.EntryStack;
import net.minecraft.world.item.ItemStack;
import java.util.function.Predicate;

/**
 * REI plugin (entrypoint "rei_client", only loaded if REI is installed; compiled against libs/ without bundling it).
 * With cards hidden it removes them from REI's list before it draws them, so their entries are never even created
 * (the c:hidden_from_recipe_viewers tag from TagGroupLoaderMixin only filters them afterwards).
 * Packs stay. High priority so it runs after the default plugin, which adds all items.
 */
public class MasterballReiPlugin implements REIClientPlugin {
    @Override
    public double getPriority() {
        return 1000;
    }

    @Override
    public void registerEntries(EntryRegistry registry) {
        if (!ApiConfig.cardsHidden()) return;
        Predicate<EntryStack<?>> isCard = e -> e.getValue() instanceof ItemStack stack && CardInfo.isCard(stack);
        registry.removeEntryIf(isCard);
    }
}
