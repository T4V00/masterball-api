package dev.masterball.legacy;

import dev.masterball.api.card.CardInfo;
import dev.masterball.api.migrate.RemovedItems;
import net.fabricmc.api.ModInitializer;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resources.ResourceLocation;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * MasterBall Traders ScalperTCG Migration: optional add-on for MasterBall Traders API (Fabric), only needed to open
 * old worlds that used ScalperTCG / CobbleTCG. It does what the API itself did up to 0.3.x:
 * <ul>
 *   <li>item registry lookups of "cobbletcg:&lt;path&gt;" resolve to "masterball:&lt;path&gt;" (mixin.SimpleRegistryMixin,
 *       mixin.SimpleDefaultedRegistryMixin), so cards and packs saved with the old ids load as the API's items;</li>
 *   <li>the contents of placed ScalperTCG albums and pack boxes are rescued into barrels (LegacyRescue,
 *       mixin.WorldChunkMixin, mixin.ChunkSerializerMixin);</li>
 *   <li>saved cobbletcg: items from the removed TCG Pocket sets are discarded like masterball: ones
 *       (RemovedItems.registerRemovedNamespace).</li>
 * </ul>
 * It declares no conflicts. If ScalperTCG itself is installed, the mixins are not applied (LegacyMixinPlugin) and
 * nothing is converted: the migration is only meant for worlds where ScalperTCG has been removed.
 * <p>
 * This class is also loaded by the registry mixins during bootstrap: keep its static state to plain constants.
 */
public final class MasterballLegacy implements ModInitializer {
    public static final String MOD_ID = "masterball_legacy";
    public static final Logger LOGGER = LoggerFactory.getLogger("MasterBall Traders ScalperTCG Migration");
    /** Namespace of the old ScalperTCG / CobbleTCG items and blocks. */
    public static final String SCALPER_NS = "cobbletcg";
    /** Mod id of ScalperTCG / CobbleTCG (when it is installed, nothing is converted). */
    public static final String SCALPER_MOD_ID = "cobbletcg";

    /** "cobbletcg:x" -> "masterball:x"; any other id is returned unchanged. */
    public static ResourceLocation migrate(ResourceLocation id) {
        return SCALPER_NS.equals(id.getNamespace()) ? ResourceLocation.fromNamespaceAndPath(CardInfo.NS, id.getPath()) : id;
    }

    /** Is the conversion active (ScalperTCG not installed)? */
    public static boolean active() {
        return !FabricLoader.getInstance().isModLoaded(SCALPER_MOD_ID);
    }

    @Override
    public void onInitialize() {
        if (!active()) {
            LOGGER.warn("ScalperTCG (cobbletcg) is installed: the ScalperTCG migration stays inactive. Remove ScalperTCG to convert an old world.");
            return;
        }
        // saved cobbletcg:<TCG Pocket set>/... items are discarded like masterball: ones (the API alone only handles masterball:)
        RemovedItems.registerRemovedNamespace(SCALPER_NS);
        LegacyRescue.register(); // ScalperTCG blocks are rescued once their chunk is fully loaded
        LOGGER.info("ScalperTCG migration active: cobbletcg: items load as masterball: items, placed albums and pack boxes are rescued into barrels");
    }
}
