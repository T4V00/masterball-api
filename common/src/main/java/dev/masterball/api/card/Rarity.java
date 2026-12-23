package dev.masterball.api.card;

import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;

/**
 * Official TCG rarities (the card's symbol), from Base Set 1999 to 2026. Each card has its own in
 * data/masterball/rarity/cards.json (tools/fetch_rarities.py + tools/gen_rarity_data.py, from TCGplayer).
 *
 * <ul>
 *   <li>{@link #family}: broad group for tabs, filters, achievements and mystery boxes.</li>
 *   <li>{@link #tier}: visual effects (0 none, 1 shine, 2 holo + particles, 3 celebration).</li>
 *   <li>{@link #rank}: reveal and sort order (higher = rarer).</li>
 *   <li>{@link #scarcity} (R) and {@link #art} (B): factor into the graded value (GradeModel).</li>
 *   <li>{@link #baseUsd}: last price fallback if the card has neither a real price nor its set's median.</li>
 * </ul>
 * The ungraded price is that card's real one; the rarity also decides how much each print variant is worth
 * when there is no real price for that variant ({@link PrintVariant}) and the value jump with a Grade.
 */
public enum Rarity {
    // ------------------------------------------------------------------ standard (since Base Set 1999)
    COMMON("common", Family.COMMON, 0, 0, 0xFFB8C0CC, 0.00, 0.10, 0.25),
    UNCOMMON("uncommon", Family.COMMON, 0, 1, 0xFF9CD3A0, 0.05, 0.10, 0.30),
    RARE("rare", Family.RARE, 0, 2, 0xFFE0E0E0, 0.10, 0.15, 0.60),
    HOLO_RARE("holo_rare", Family.RARE, 1, 3, 0xFFB0E0FF, 0.20, 0.25, 1.50),
    PROMO("promo", Family.RARE, 1, 3, 0xFF8A8AFF, 0.15, 0.25, 2.00),
    CLASSIC_COLLECTION("classic_collection", Family.RARE, 1, 4, 0xFFFFD27F, 0.30, 0.40, 3.00),
    // ------------------------------------------------------------------ EX / DP / HGSS / BW era
    POKEMON_EX("pokemon_ex", Family.DOUBLE_RARE, 1, 6, 0xFF5FB4FF, 0.30, 0.35, 6.00),
    GOLD_STAR("gold_star", Family.HYPER_RARE, 3, 19, 0xFFFFD700, 1.00, 0.90, 300.0),
    LV_X("lv_x", Family.DOUBLE_RARE, 1, 6, 0xFF7FA8FF, 0.30, 0.35, 4.00),
    PRIME("prime", Family.RARE, 1, 5, 0xFFB8A0FF, 0.25, 0.30, 2.50),
    LEGEND("legend", Family.DOUBLE_RARE, 2, 7, 0xFFFFB0E0, 0.35, 0.40, 4.00),
    ACE_SPEC_BW("ace_spec_bw", Family.DOUBLE_RARE, 1, 6, 0xFFFF4FD8, 0.30, 0.20, 5.00),
    // ------------------------------------------------------------------ XY / SM / SWSH
    RARE_HOLO_EX("rare_holo_ex", Family.DOUBLE_RARE, 1, 6, 0xFF5FB4FF, 0.25, 0.30, 2.50),
    RARE_HOLO_GX("rare_holo_gx", Family.DOUBLE_RARE, 1, 6, 0xFF5FB4FF, 0.25, 0.30, 2.00),
    RARE_HOLO_V("rare_holo_v", Family.DOUBLE_RARE, 1, 6, 0xFF5FB4FF, 0.25, 0.30, 1.20),
    RARE_HOLO_VMAX("rare_holo_vmax", Family.DOUBLE_RARE, 1, 7, 0xFF5FB4FF, 0.30, 0.35, 1.80),
    RARE_HOLO_VSTAR("rare_holo_vstar", Family.DOUBLE_RARE, 1, 7, 0xFF5FB4FF, 0.30, 0.35, 1.50),
    RARE_BREAK("rare_break", Family.DOUBLE_RARE, 1, 6, 0xFFE8C060, 0.30, 0.35, 1.50),
    PRISM_STAR("prism_star", Family.DOUBLE_RARE, 2, 8, 0xFFFF9FE0, 0.40, 0.40, 2.50),
    RADIANT_RARE("radiant_rare", Family.ULTRA_RARE, 2, 9, 0xFFFFE9A0, 0.45, 0.60, 3.00),
    AMAZING_RARE("amazing_rare", Family.ULTRA_RARE, 2, 10, 0xFFFF8FD0, 0.50, 0.65, 6.00),
    ULTRA_RARE("ultra_rare", Family.ULTRA_RARE, 2, 11, 0xFFC77DFF, 0.60, 0.75, 6.00),
    TRAINER_GALLERY("trainer_gallery", Family.ULTRA_RARE, 2, 11, 0xFF9FD8FF, 0.50, 0.80, 4.00),
    GALARIAN_GALLERY("galarian_gallery", Family.ULTRA_RARE, 2, 12, 0xFF9FD8FF, 0.55, 0.85, 8.00),
    SHINY_RARE_GX("shiny_rare_gx", Family.ULTRA_RARE, 2, 13, 0xFFFFE066, 0.70, 0.70, 12.0),
    SHINY_RARE_V("shiny_rare_v", Family.ULTRA_RARE, 2, 12, 0xFFFFE066, 0.60, 0.65, 6.00),
    SHINY_RARE_VMAX("shiny_rare_vmax", Family.ULTRA_RARE, 2, 13, 0xFFFFE066, 0.65, 0.70, 8.00),
    RAINBOW_RARE("rainbow_rare", Family.HYPER_RARE, 3, 15, 0xFFFF7FBF, 0.80, 0.60, 10.0),
    SECRET_RARE("secret_rare", Family.HYPER_RARE, 3, 15, 0xFFFFD34D, 0.80, 0.55, 8.00),
    // ------------------------------------------------------------------ Scarlet & Violet / Mega Evolution
    DOUBLE_RARE("double_rare", Family.DOUBLE_RARE, 1, 6, 0xFF5FB4FF, 0.25, 0.35, 0.96),
    ACE_SPEC("ace_spec", Family.DOUBLE_RARE, 1, 7, 0xFFFF4FD8, 0.30, 0.20, 1.20),
    ILLUSTRATION_RARE("illustration_rare", Family.ILLUSTRATION_RARE, 2, 12, 0xFF4DE6B8, 0.50, 0.85, 4.08),
    SHINY_RARE("shiny_rare", Family.ULTRA_RARE, 2, 10, 0xFFFFE066, 0.45, 0.55, 1.50),
    SHINY_ULTRA_RARE("shiny_ultra_rare", Family.SPECIAL_ILLUSTRATION_RARE, 3, 14, 0xFFFFE066, 0.75, 0.70, 12.0),
    PIKACHU_RARE("pikachu_rare", Family.ILLUSTRATION_RARE, 2, 12, 0xFFFFE14D, 0.55, 0.80, 8.00),
    SPECIAL_ILLUSTRATION_RARE("special_illustration_rare", Family.SPECIAL_ILLUSTRATION_RARE, 3, 16, 0xFFFFB347, 1.00, 1.00, 17.86),
    MEGA_ATTACK_RARE("mega_attack_rare", Family.SPECIAL_ILLUSTRATION_RARE, 3, 16, 0xFFFF6FB0, 0.95, 0.95, 20.0),
    FUTURISTIC_RARE("futuristic_rare", Family.SPECIAL_ILLUSTRATION_RARE, 3, 17, 0xFFB57BFF, 1.00, 0.95, 30.0),
    RGB_RARE("rgb_rare", Family.HYPER_RARE, 3, 18, 0xFFFF5050, 1.00, 0.90, 60.0),
    BLACK_WHITE_RARE("black_white_rare", Family.HYPER_RARE, 3, 17, 0xFFF2F2F2, 0.95, 0.85, 40.0),
    HYPER_RARE("hyper_rare", Family.HYPER_RARE, 3, 18, 0xFFFFE066, 0.85, 0.55, 10.39),
    MEGA_HYPER_RARE("mega_hyper_rare", Family.HYPER_RARE, 3, 19, 0xFFFFC21A, 1.00, 0.70, 60.0),
    // ------------------------------------------------------------------ API 1.0: old-era specials (Neo/Legendary "Rare Shining", e-Card Crystal)
    SHINING("shining", Family.ULTRA_RARE, 2, 12, 0xFFFFF2A8, 0.70, 0.70, 25.0),
    CRYSTAL("crystal", Family.ULTRA_RARE, 2, 13, 0xFF9FF0FF, 0.80, 0.75, 40.0),
    // ------------------------------------------------------------------ API 1.0: TCG Pocket (collectibles; baseUsd is synthetic, no real market)
    POCKET_DIAMOND_1("pocket_diamond_1", Family.COMMON, 0, 0, 0xFFB8C0CC, 0.00, 0.10, 0.05),
    POCKET_DIAMOND_2("pocket_diamond_2", Family.COMMON, 0, 1, 0xFF9CD3A0, 0.05, 0.10, 0.10),
    POCKET_DIAMOND_3("pocket_diamond_3", Family.RARE, 0, 2, 0xFFE0E0E0, 0.10, 0.15, 0.35),
    POCKET_DIAMOND_4("pocket_diamond_4", Family.DOUBLE_RARE, 1, 6, 0xFF5FB4FF, 0.25, 0.35, 1.50),
    POCKET_STAR_1("pocket_star_1", Family.ILLUSTRATION_RARE, 2, 12, 0xFF4DE6B8, 0.45, 0.85, 4.00),
    POCKET_STAR_2("pocket_star_2", Family.SPECIAL_ILLUSTRATION_RARE, 3, 15, 0xFFFFB347, 0.70, 0.95, 12.0),
    POCKET_STAR_3("pocket_star_3", Family.SPECIAL_ILLUSTRATION_RARE, 3, 17, 0xFFB57BFF, 0.90, 1.00, 30.0),
    POCKET_SHINY_1("pocket_shiny_1", Family.ULTRA_RARE, 2, 10, 0xFFFFE066, 0.55, 0.60, 6.00),
    POCKET_SHINY_2("pocket_shiny_2", Family.ULTRA_RARE, 2, 13, 0xFFFFE066, 0.75, 0.70, 15.0),
    POCKET_CROWN("pocket_crown", Family.HYPER_RARE, 3, 19, 0xFFFFD700, 1.00, 0.90, 60.0),
    UNKNOWN("unknown", Family.COMMON, 0, -1, 0xFFFFFFFF, 0.10, 0.15, 0.84);

    /** Broad rarity group (Binder tabs, filters, achievements). The keys are the ones from previous versions. */
    public enum Family {
        COMMON("common", 0xFFB8C0CC), RARE("rare", 0xFFB0E0FF), DOUBLE_RARE("double_rare", 0xFF5FB4FF), ULTRA_RARE("ultra_rare", 0xFFC77DFF),
        ILLUSTRATION_RARE("illustration_rare", 0xFF4DE6B8), SPECIAL_ILLUSTRATION_RARE("special_illustration_rare", 0xFFFFB347),
        HYPER_RARE("hyper_rare", 0xFFFFE066);

        public final String key;
        public final int color;
        Family(String key, int color) { this.key = key; this.color = color; }

        public Component displayName() { return Component.translatable("masterball.rarity.family." + key); }
        public Component shortName() { return Component.translatable("masterball.rarity.short." + key); }
    }

    public final String key;
    public final Family family;
    public final int tier;
    public final int rank;
    /** ARGB color used for glows, borders and text. */
    public final int color;
    public final double scarcity;
    public final double art;
    public final double baseUsd;

    Rarity(String key, Family family, int tier, int rank, int color, double scarcity, double art, double baseUsd) {
        this.key = key;
        this.family = family;
        this.tier = tier;
        this.rank = rank;
        this.color = color;
        this.scarcity = scarcity;
        this.art = art;
        this.baseUsd = baseUsd;
    }

    public Component displayName() {
        return Component.translatable("masterball.rarity." + key);
    }

    /** Rarity symbol and description (Shift tooltip and phone). */
    public Component description() {
        return Component.translatable("masterball.rarity.desc." + key);
    }

    /** API 1.0: a TCG Pocket rarity (diamond / star / shiny / crown)? */
    public boolean isPocket() {
        return key.startsWith("pocket_");
    }

    public static Rarity byKey(String key) {
        for (Rarity r : values()) if (r.key.equals(key)) return r;
        return UNKNOWN;
    }

    public static Rarity of(ItemStack stack) {
        if (!CardInfo.isCard(stack)) return UNKNOWN;
        return of(CardInfo.id(stack));
    }

    public static Rarity of(ResourceLocation id) {
        return RarityData.rarity(id);
    }
}
