package dev.masterball.api.diag;

import dev.masterball.api.card.CardCatalog;
import dev.masterball.api.card.CardInfo;
import dev.masterball.api.card.Rarity;
import dev.masterball.api.item.CardItems;
import dev.masterball.api.item.PackItem;
import dev.masterball.api.pack.PackContents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

/**
 * API 1.0: headless self-check of the 2.0 card data, run after the items are registered (MasterBall Traders Co.
 * selftest step "masterball_api" calls {@link #run()}; it throws IllegalStateException on any failure and returns a
 * one-line summary otherwise).
 * <ol>
 *   <li>every catalog set has its 4 pack items (sealed_, riped2_, riped3_, riped4_ + pack name, as {@link PackItem}s of
 *       that set and tier) and one item per card;</li>
 *   <li>every Pocket rarity maps to a family, the Pocket pull tables load (with their fallback table), and the cards of
 *       Pocket sets are counted by whether they carry a Pocket rarity;</li>
 *   <li>a Monte-Carlo of {@link #OPENINGS} sealed openings per Pocket set ({@link PackContents#rollTier(String, RandomSource)}
 *       + {@link PackContents#openPocketItems}) matches the embedded table: pack-type frequencies, per-slot rarities of
 *       regular packs and rarities per pack, each within &plusmn;5 % of the expected count (or 4.5 sigma when 5 % is
 *       below the statistical noise, i.e. for the rarest outcomes).</li>
 * </ol>
 * The expected numbers come from {@link PackContents#pocketSlots}: the table after moving the weight of rarities the set
 * has no card of (identical to pocket_rates.json whenever the set has every rarity its table lists).
 */
public final class CatalogSelfTest {
    public static final int OPENINGS = 200_000;
    private static final double REL_TOL = 0.05, SIGMAS = 4.5;

    private CatalogSelfTest() {}

    public static String run() {
        return run(OPENINGS, 20261217L);
    }

    public static String run(int openings, long seed) {
        List<String> errors = new ArrayList<>();
        // ---- 1. pack items and card items for every set
        int sets = 0, pocketSets = 0, cards = 0;
        for (CardCatalog.SetInfo s : CardCatalog.sets()) {
            sets++;
            if (s.pocket()) pocketSets++;
            String[] packs = {"sealed_", "riped2_", "riped3_", "riped4_"};
            for (int tier = 0; tier < 4; tier++) {
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath(CardInfo.NS, s.id() + "/" + packs[tier] + s.pack());
                Item it = BuiltInRegistries.ITEM.getOptional(id).orElse(null);
                if (!(it instanceof PackItem pi) || !pi.set.equals(s.id()) || pi.tier != tier) errors.add("pack item " + id + ": " + it);
            }
            for (String leaf : s.cards().keySet()) {
                cards++;
                if (!BuiltInRegistries.ITEM.containsKey(ResourceLocation.fromNamespaceAndPath(CardInfo.NS, s.id() + "/cards/" + leaf)))
                    errors.add("card item " + s.id() + "/cards/" + leaf);
            }
            if (CardItems.cards(s.id()).size() != s.cards().size()) errors.add("CardItems.cards(" + s.id() + ") size");
        }
        if (CardItems.cardCount() != cards) errors.add("CardItems " + CardItems.cardCount() + " vs catalog " + cards);
        // 1.2.1: alias leaves: registered items (saves keep them), target in the set, never listed as set cards
        int aliases = 0;
        for (String set : CardCatalog.setsWithAliases()) {
            CardCatalog.SetInfo s = CardCatalog.set(set);
            for (String leaf : CardCatalog.aliases(set).keySet()) {
                aliases++;
                String target = CardCatalog.aliasTarget(set, leaf);
                if (s == null || target == null || !s.cards().containsKey(target)) errors.add("alias " + set + "/" + leaf + " -> " + target);
                if (s != null && s.cards().containsKey(leaf)) errors.add("alias listed as a set card: " + set + "/" + leaf);
                if (!BuiltInRegistries.ITEM.containsKey(ResourceLocation.fromNamespaceAndPath(CardInfo.NS, set + "/cards/" + leaf)))
                    errors.add("alias item " + set + "/cards/" + leaf);
                if (CardCatalog.card(set, leaf) == null) errors.add("CardCatalog.card(alias) " + set + "/" + leaf);
            }
        }
        if (CardItems.aliasCards().size() != aliases) errors.add("alias items " + CardItems.aliasCards().size() + " vs " + aliases);
        if (CardItems.packCount() != 4 * sets) errors.add("pack items " + CardItems.packCount() + " vs 4 x " + sets + " sets");

        // ---- 2. Pocket rarities and tables
        int pocketRarities = 0;
        for (Rarity r : Rarity.values()) {
            if (!r.isPocket()) continue;
            pocketRarities++;
            if (r.family == null) errors.add("Pocket rarity without family: " + r.key);
        }
        if (pocketRarities != 10) errors.add("expected 10 Pocket rarities, found " + pocketRarities);
        Map<String, Map<String, PackContents.PocketPackTable>> tables = PackContents.pocketTables();
        if (tables.isEmpty()) errors.add("no Pocket pull tables loaded");
        if (!tables.containsKey(PackContents.pocketFallbackCode())) errors.add("missing fallback table " + PackContents.pocketFallbackCode());
        Map<Item, Rarity> rarityOf = new IdentityHashMap<>();
        int pocketCards = 0, nonPocketRarity = 0;
        for (CardCatalog.SetInfo s : CardCatalog.sets()) {
            if (!s.pocket()) continue;
            for (Item it : CardItems.cards(s.id())) {
                Rarity r = Rarity.of(BuiltInRegistries.ITEM.getKey(it));
                rarityOf.put(it, r);
                pocketCards++;
                if (!r.isPocket()) nonPocketRarity++;
            }
        }
        // a few odd cards (e.g. SP1 anomalies mapped to a physical rarity) are fine; most without one = missing rarity data
        if (nonPocketRarity * 10 > pocketCards) errors.add(nonPocketRarity + " of " + pocketCards + " Pocket cards have no Pocket rarity (rarity/cards.json)");

        // ---- 3. Monte-Carlo per Pocket set
        RandomSource rnd = RandomSource.create(seed);
        int fallbackSets = 0, adjustedSets = 0;
        for (CardCatalog.SetInfo s : CardCatalog.sets()) {
            if (!s.pocket() || s.cards().isEmpty()) continue;
            String code = PackContents.pocketTableCode(s.id());
            if (code == null) { errors.add(s.id() + ": no table"); continue; }
            if (!tables.containsKey(code)) { errors.add(s.id() + ": table " + code + " missing"); continue; }
            if (!code.equalsIgnoreCase(s.code()) && !("tcgp_" + code.toLowerCase(java.util.Locale.ROOT)).equals(s.id())) fallbackSets++;
            Map<String, Double> typeRates = PackContents.pocketTypeRates(s.id());
            if (typeRates.isEmpty()) { errors.add(s.id() + ": no pack types"); continue; }
            if (!PackContents.pocketSlots(s.id(), "regular").equals(tables.get(code).get("regular").slots())) adjustedSets++;
            double total = 0;
            for (double v : typeRates.values()) total += v;
            double pGod = (typeRates.getOrDefault("rare", 0.0) + typeRates.getOrDefault("themed_rare", 0.0)) / total;
            double pPlus = typeRates.getOrDefault("plus1", 0.0) / total, pReg = typeRates.getOrDefault("regular", 0.0) / total;
            // expected rarities per opened sealed pack and per regular-pack slot
            Map<Rarity, Double> expPack = new EnumMap<>(Rarity.class);
            for (Map.Entry<String, Double> t : typeRates.entrySet())
                for (Map<Rarity, Double> slot : PackContents.pocketSlots(s.id(), t.getKey())) addSlot(expPack, slot, t.getValue() / total);
            List<Map<Rarity, Double>> regSlots = PackContents.pocketSlots(s.id(), "regular");

            int[] tiers = new int[4];
            Map<Rarity, Integer> gotPack = new EnumMap<>(Rarity.class);
            List<Map<Rarity, Integer>> gotSlot = new ArrayList<>();
            for (int i = 0; i < regSlots.size(); i++) gotSlot.add(new EnumMap<>(Rarity.class));
            for (int k = 0; k < openings; k++) {
                int tier = PackContents.rollTier(s.id(), rnd);
                tiers[tier]++;
                List<Item> got = PackContents.openPocketItems(s.id(), tier, rnd);
                if (tier == 1 && got.size() != regSlots.size()) { errors.add(s.id() + ": regular pack of " + got.size() + " cards"); break; }
                for (int i = 0; i < got.size(); i++) {
                    Item it = got.get(i);
                    Rarity r = rarityOf.computeIfAbsent(it, x -> Rarity.of(BuiltInRegistries.ITEM.getKey(x)));
                    if (!CardInfo.setId(BuiltInRegistries.ITEM.getKey(it)).equals(s.id())) errors.add(s.id() + ": card from another set " + BuiltInRegistries.ITEM.getKey(it));
                    gotPack.merge(r, 1, Integer::sum);
                    if (tier == 1) gotSlot.get(i).merge(r, 1, Integer::sum);
                }
            }
            check(errors, s.id() + " regular packs", tiers[1], openings, pReg);
            check(errors, s.id() + " +1 packs", tiers[2], openings, pPlus);
            check(errors, s.id() + " rare packs", tiers[3], openings, pGod);
            for (Map.Entry<Rarity, Double> e : expPack.entrySet())
                check(errors, s.id() + " " + e.getKey().key + " per pack", gotPack.getOrDefault(e.getKey(), 0), openings, e.getValue());
            for (Rarity r : gotPack.keySet())
                if (!expPack.containsKey(r)) errors.add(s.id() + ": unexpected rarity " + r.key + " x" + gotPack.get(r));
            for (int i = 0; i < regSlots.size(); i++) {
                Map<Rarity, Double> slot = regSlots.get(i);
                double st = 0;
                for (double v : slot.values()) st += v;
                for (Map.Entry<Rarity, Double> e : slot.entrySet())
                    check(errors, s.id() + " regular slot " + (i + 1) + " " + e.getKey().key, gotSlot.get(i).getOrDefault(e.getKey(), 0), tiers[1], e.getValue() / st);
            }
            if (errors.size() > 40) break;
        }
        if (!errors.isEmpty())
            throw new IllegalStateException(errors.size() + " problem(s): " + String.join("; ", errors.subList(0, Math.min(errors.size(), 25))));
        return String.format("%d sets (%d Pocket), %d cards, %d pack items; %d Pocket cards (%d without a Pocket rarity); "
                        + "%d Pocket tables, %d sets on fallback %s, %d with adjusted odds; %,d openings per Pocket set within +-5%%",
                sets, pocketSets, cards, CardItems.packCount(), pocketCards, nonPocketRarity, tables.size(), fallbackSets,
                PackContents.pocketFallbackCode(), adjustedSets, openings);
    }

    private static void addSlot(Map<Rarity, Double> into, Map<Rarity, Double> slot, double weight) {
        double st = 0;
        for (double v : slot.values()) st += v;
        if (st <= 0) return;
        for (Map.Entry<Rarity, Double> e : slot.entrySet()) into.merge(e.getKey(), weight * e.getValue() / st, Double::sum);
    }

    /**
     * Observed count vs n trials of mean p per trial: within 5 % of the expectation, or 4.5 sigma (+1) when 5 % is below
     * the binomial noise. p may exceed 1 for per-pack counts (several cards of a rarity in one pack); the variance is then
     * approximated as Poisson.
     */
    private static void check(List<String> errors, String what, int observed, int n, double p) {
        double exp = n * p;
        double sd = Math.sqrt(exp * Math.max(0, p < 1 ? 1 - p : 1));
        double tol = Math.max(REL_TOL * exp, SIGMAS * sd + 1);
        if (Math.abs(observed - exp) > tol)
            errors.add(String.format("%s: %d vs expected %.1f (tolerance %.1f)", what, observed, exp, tol));
    }
}
