package dev.masterball.api;

import dev.masterball.api.card.CardCatalog;
import dev.masterball.api.card.PrintVariant;
import dev.masterball.api.item.CardItems;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * MasterBall Traders API: Pokémon TCG cards and packs as items (12,500+ cards from 72 sets), their catalog,
 * official rarities, print variants, pack contents and images (downloaded or local). It is the foundation
 * MasterBall Traders Co. needs. (Converting old ScalperTCG worlds is a separate, optional Fabric add-on since 0.4.0.)
 */
public class MasterballApi {
    public static final String MOD_ID = "masterball";
    public static final Logger LOGGER = LoggerFactory.getLogger("MasterBall Traders API");

    /** Shared init, called by the loader entry point (fabric / neoforge). */
    public static void init() {
        ApiConfig.load();
        PrintVariant.init();
        CardItems.registerAll();
        // 0.4.0: read-only registry consistency check (holes / duplicate ids that break Fabric registry sync), logged once per server start
        dev.masterball.api.platform.event.ServerEvents.STARTED.register(server -> dev.masterball.api.diag.RegistryAudit.runLogged("server"));
        LOGGER.info("MasterBall Traders API: {} cards and {} packs from {} sets", CardItems.cardCount(), CardItems.packCount(),
                CardCatalog.sets().size());
    }
}
