package dev.masterball.api.card;

import java.util.EnumSet;
import java.util.Set;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * Which cards are "full art": the illustration covers the whole card instead of sitting in a framed window.
 * Decided only from the per-card rarity data (data/masterball/rarity/cards.json, see {@link RarityData}), the same on
 * client and server. A card is full art when ANY of these holds:
 *
 * <ol>
 *   <li><b>Art tag.</b> The card has an art tag ("a": full_art, alternate_art, texture or gold). tools/gen_rarity_data.py
 *       sets it from the TCGplayer name ("(Full Art)", "(Alternate Full Art)", "(Texture Full Art)", "(Secret)" golds).</li>
 *   <li><b>Rarity that is always full art</b> ({@link #ALWAYS}): Illustration Rare, Pikachu Rare, Special Illustration
 *       Rare, Shiny Ultra Rare, Mega Attack Rare, Futuristic Rare, Hyper Rare, Mega Hyper Rare, RGB Rare, Black White Rare,
 *       Rainbow Rare, Trainer Gallery, Galarian Gallery, and the Shiny Vault GX / V / VMAX (Hidden Fates, Shining Fates).</li>
 *   <li><b>Ultra Rare or Secret Rare from {@value #FULL_ART_ERA} onwards</b> (Black &amp; White, when the TCG introduced full
 *       arts). From then on every Ultra Rare without a mechanic of its own (Scarlet &amp; Violet ex / supporters, Mega
 *       Evolution megas, the untagged GX / EX full arts of the SM and XY sets) and every numbered Secret Rare is full art.
 *       Before that year those rarities are LEGEND halves, Lv.X, Rotom "RT" cards and crystal / shining secrets, which are
 *       framed cards.</li>
 * </ol>
 * Never full art: Common/Uncommon, Rare/Holo, Promo, Classic Collection, the mechanic rarities (EX, GX, V, VMAX, VSTAR,
 * BREAK, Lv.X, Prime, LEGEND, Prism Star, ACE SPEC, Double Rare), Radiant, Amazing, Gold Star and the regular Shiny Rares
 * ("baby shinies" of Hidden Fates, Shining Fates and Paldean Fates).
 */
public final class FullArt {
    /** First year of full-art Ultra Rares and Secret Rares (Black &amp; White, 2011). */
    public static final int FULL_ART_ERA = 2011;

    /** Rarities whose every card is full art, regardless of the art tag or the era. */
    public static final Set<Rarity> ALWAYS = java.util.Collections.unmodifiableSet(EnumSet.of(
            Rarity.ILLUSTRATION_RARE, Rarity.PIKACHU_RARE, Rarity.SPECIAL_ILLUSTRATION_RARE, Rarity.SHINY_ULTRA_RARE,
            Rarity.MEGA_ATTACK_RARE, Rarity.FUTURISTIC_RARE, Rarity.HYPER_RARE, Rarity.MEGA_HYPER_RARE, Rarity.RGB_RARE,
            Rarity.BLACK_WHITE_RARE, Rarity.RAINBOW_RARE, Rarity.TRAINER_GALLERY, Rarity.GALARIAN_GALLERY,
            Rarity.SHINY_RARE_GX, Rarity.SHINY_RARE_V, Rarity.SHINY_RARE_VMAX));

    private FullArt() {}

    public static boolean isFullArt(ItemStack stack) {
        return CardInfo.isCard(stack) && isFullArt(CardInfo.id(stack));
    }

    public static boolean isFullArt(ResourceLocation id) {
        RarityData.CardData c = RarityData.card(id);
        Rarity r = c.rarity();
        if (r == Rarity.PROMO || r == Rarity.UNKNOWN) return false;
        if (c.art() != null) return true;
        if (ALWAYS.contains(r)) return true;
        if (r == Rarity.ULTRA_RARE || r == Rarity.SECRET_RARE) {
            RarityData.SetData s = RarityData.set(CardInfo.setId(id));
            return s == null || s.year() >= FULL_ART_ERA;
        }
        return false;
    }
}
