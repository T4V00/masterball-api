package dev.masterball.api.card;

import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

/**
 * 2.2.0 (API 1.2.0): what a set's "pack" item really is, from the catalog's "products" list. Every set registers the same
 * sealed_ / riped2-4_ items, but only some of them are booster packs: a trainer kit is a boxed deck, a promo set is single
 * sleeved promos and the basic-energy sets are energy bundles. Add-ons use this to decide how an item opens (a pack-opening
 * screen only for {@link #PACK}) and how it is drawn. Pure catalog data: the same on client and server.
 * <ul>
 *  <li>{@link #ENERGY}: "sve", "mee", or any set whose every card name ends with " Energy";</li>
 *  <li>{@link #PACK}: products contains "booster_pack" (or the set has no catalog entry: unknown sets keep the old behaviour);</li>
 *  <li>{@link #KIT}: products contains "deck" (trainer kits, theme decks) or "collection" (boxed collections), but no booster pack;</li>
 *  <li>{@link #PROMO}: products is empty (black star promos, McDonald's-style promo sets, TCG Pocket promo sets).</li>
 * </ul>
 * Translation of the kind names: masterball.kind.&lt;key&gt; (and ".desc" for the one-line tooltip).
 */
public enum ProductKind {
    /** A real booster pack: opened with the pack-opening screen. */
    PACK("pack"),
    /** Trainer kit / theme deck / boxed collection: unboxed into its card list, no pack screen. */
    KIT("kit"),
    /** Promo-only set: one sleeved promo card, no pack screen. */
    PROMO("promo"),
    /** Basic-energy set: a bundle of basic energy cards, no pack screen. */
    ENERGY("energy");

    /** Lowercase key for lang files and data ("pack", "kit", "promo", "energy"). */
    public final String key;

    ProductKind(String key) {
        this.key = key;
    }

    /** Sets that are basic-energy bundles whatever their card names say. */
    private static final List<String> ENERGY_SETS = List.of("sve", "mee");
    private static final Map<String, ProductKind> MEMO = new ConcurrentHashMap<>();

    /** Kind of a set id (memoized; an unknown or removed set is {@link #PACK}, the pre-1.2 behaviour). */
    public static ProductKind of(String setId) {
        if (setId == null || setId.isEmpty()) return PACK;
        ProductKind k = MEMO.get(setId);
        if (k != null) return k;
        k = compute(CardCatalog.set(setId));
        MEMO.put(setId, k);
        return k;
    }

    /** Kind of a pack item (sealed or opened, any tier), or null when the stack is not a MasterBall pack at all. */
    @Nullable
    public static ProductKind of(ItemStack stack) {
        if (stack == null || !CardInfo.isPack(stack)) return null;
        return of(CardInfo.setId(CardInfo.id(stack)));
    }

    /** Is this stack a real booster pack (the only kind that may open with a pack-opening screen)? */
    public static boolean isRealPack(ItemStack stack) {
        return stack != null && CardInfo.isPack(stack) && of(stack) == PACK;
    }

    /** Pure classification of one catalog entry (selftests call it with real entries). */
    public static ProductKind compute(@Nullable CardCatalog.SetInfo s) {
        if (s == null) return PACK;
        if (ENERGY_SETS.contains(s.id().toLowerCase(Locale.ROOT)) || allEnergy(s)) return ENERGY;
        List<String> p = s.products();
        if (p.contains("booster_pack")) return PACK;
        if (p.contains("deck") || p.contains("collection")) return KIT;
        if (p.isEmpty()) return PROMO;
        return KIT; // any other sealed product without booster packs (tins, boxes of singles...) unboxes like a kit
    }

    private static boolean allEnergy(CardCatalog.SetInfo s) {
        if (s.cards().isEmpty()) return false;
        for (CardCatalog.CardDef c : s.cards().values()) if (c.name() == null || !c.name().endsWith(" Energy")) return false;
        return true;
    }

    /** Lang key of the kind's name ("masterball.kind.kit"). */
    public String nameKey() {
        return "masterball.kind." + key;
    }

    /** Lang key of the one-line tooltip ("masterball.kind.kit.desc"). */
    public String descKey() {
        return "masterball.kind." + key + ".desc";
    }
}
