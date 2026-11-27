package dev.masterball.api;

import dev.masterball.api.card.CardCatalog;
import dev.masterball.api.card.PrintVariant;
import dev.masterball.api.item.CardItems;
import net.fabricmc.api.ModInitializer;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * MasterBall Traders API: Pokémon TCG cards and packs as items (12,500+ cards from 72 sets), their catalog,
 * official rarities, print variants, pack contents, images (downloaded or local) and conversion
 * of old ScalperTCG items. It is the foundation MasterBall Traders Co. needs.
 */
public class MasterballApi implements ModInitializer {
    public static final String MOD_ID = "masterball";
    public static final Logger LOGGER = LoggerFactory.getLogger("MasterBall Traders API");

    @Override
    public void onInitialize() {
        ApiConfig.load();
        PrintVariant.init();
        CardItems.registerAll();
        dev.masterball.api.migrate.LegacyRescue.register(); // ScalperTCG blocks are rescued once their chunk is fully loaded
        LOGGER.info("MasterBall Traders API: {} cards and {} packs from {} sets", CardItems.cardCount(), CardItems.packCount(),
                CardCatalog.sets().size());
    }
}
