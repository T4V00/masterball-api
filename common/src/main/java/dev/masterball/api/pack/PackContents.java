package dev.masterball.api.pack;

import dev.masterball.api.card.CardCatalog;
import dev.masterball.api.card.CardInfo;
import dev.masterball.api.card.FullArt;
import dev.masterball.api.card.PrintVariant;
import dev.masterball.api.card.Rarity;
import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;

/**
 * What each pack contains. Always 5 cards (as in ScalperTCG, to leave the economy untouched) drawn from the set by official
 * rarity family. If the set lacks a family (e.g. old sets without Double Rares) its weight goes to the set's plain Rares
 * (else its Rares/Holos, else the commons), never to the rarer families: that way an old set with a few Secret Rares does
 * not hand them out in every pack. A set without Commons/Uncommons (e.g. Celebrations) fills those slots with its lowest
 * rarity.
 *
 * <h2>Pull odds vs pricing odds</h2>
 * Two sets of tables. The PULL tables below are what {@link #rollTier} and {@link #open} actually use. The PRICING
 * reference tables are the original, far more generous odds (normal 96 % / demigod 3 % / god 1 %; luck slot Double 83 ·
 * Ultra 9 · Illustration 4.6 · Special Illustration 1.9 · Hyper 0.9; MID 10 % Double Rare) and are only used by
 * {@link #expectedValue}, which MasterBall Traders Co. builds pack and box prices on. Keeping them apart means prices did
 * not drop when hits got rarer, so a whole booster box (36 packs) only rarely beats its price: calibrated by simulation
 * (MasterBall Traders Co. selftest step "box_odds") to a typical P(profit) of ~5-10 % and at most ~25 % for any set
 * (0.3.1: with the 1 % Special Illustration / Hyper / god pack odds, ~25 % typical for content-priced modern sets and
 * ~45 % at most).
 *
 * <pre>
 * Sealed -> opened (pull): normal 98.2 %, demigod 0.8 % (1 in 125), god 1 % (1 in 100).
 * Normal:     3 × (Common 63 · Uncommon 31 · plain Rare 6)
 *             1 × (Common/Uncommon 76 · plain Rare 18 · Double Rare and mechanics 6)
 *             1 × luck slot: plain Rare ~25.9 · Holo Rare 14 · Double 44 · Ultra 9 · Illustration 5.2 ·
 *                 Special Illustration ~0.91 · Hyper ~0.97   (missing families: plain Rares)
 *             (0.3.1: the Special Illustration and Hyper weights are derived from {@link #SIR_PACK_CHANCE} and
 *             {@link #HYPER_PACK_CHANCE}, so that a sealed pack gives at least one of each with 1 % chance counting
 *             normal + demigod packs; god packs are their own 1 %. The plain Rare weight absorbs the difference.)
 * Demigod:    3 × like normal + 2 × (Double 50 · Ultra 25 · Illustration 15 · Special Illustration 7 · Hyper 3)
 * God:        5 × FULL ART ONLY (Ultra 35 · Illustration 30 · Special Illustration 22 · Hyper 13)
 * </pre>
 *
 * <h2>God packs</h2>
 * Every card of a god pack is full art ({@link FullArt#isFullArt}), with no exceptions, whenever the set has at least
 * one full-art card. The slot weights are the ones above, applied to the full-art cards of each family only (e.g. in a
 * Sword &amp; Shield set the "Ultra" bucket holds the Full Art / Alternate Art V, Trainer Gallery and Galarian Gallery cards,
 * never Radiant or Amazing Rares); a family with no full-art card in the set is dropped and the rest keep their relative
 * weights. Within a bucket every card is equally likely.
 * <p>
 * Fallback for sets that predate full arts (WotC, e-Card, EX, DP/Platinum, HGSS: no full-art card at all): the god pack
 * draws uniformly from the set's "chase" cards, which are the holo-or-better rarities ({@link Rarity#tier} &ge; 1, no promos)
 * taken from the highest {@link Rarity#rank} down until there are at least {@value #FALLBACK_MIN_CARDS} different cards.
 * E.g. Base Set: its 16 Holo Rares; Skyridge: its 6 Secret Rares; Rising Rivals: Secret Rares + Lv.X / Rotom Ultra Rares;
 * Mysterious Treasures: its single Ultra Rare + its Lv.X + its Holo Rares.
 * <p>
 * Each card can come out with a print variant ({@link PrintVariant#roll}). Promos do not appear in packs.
 */
public final class PackContents {
    /** ACTUAL pull odds of a sealed pack: semi-god and god chance used by {@link #rollTier} (1 in 125 and, since 0.3.1, 1 in 100). */
    public static final double SEMIGOD_CHANCE = 0.008, GOD_CHANCE = 0.01;
    /**
     * 0.3.1 pull targets: chance that one opened sealed pack (any type: normal, demigod or god) holds at least one
     * Special Illustration Rare / one Hyper Rare. The luck-slot weights are solved from these (see {@link #luckWeight}).
     */
    public static final double SIR_PACK_CHANCE = 0.01, HYPER_PACK_CHANCE = 0.01;
    /**
     * PRICING reference odds used by {@link #expectedValue} (what pack and box prices are built from). They are the
     * original, generous odds and are deliberately kept apart from the pull odds: prices stay put while hits got rarer,
     * so opening a whole booster box only rarely pays for itself (selftest step "box_odds" in MasterBall Traders Co.).
     */
    public static final double PRICING_SEMIGOD_CHANCE = 0.03, PRICING_GOD_CHANCE = 0.01;
    /** Fallback god pool (sets without full arts): minimum number of different cards before stopping at a lower rarity. */
    public static final int FALLBACK_MIN_CARDS = 5;

    /** Pseudo-pools of the pull tables: the plain (non-holo, tier 0) Rares and the holo-or-better Rare family cards. */
    private enum Pool { PLAIN_RARE, HOLO_RARE }

    /**
     * Where the weight of a pool the set lacks goes. RARE_FAMILY: the set's Rare family (pricing tables, as before);
     * PLAIN: its plain Rares (else the Rare family); LOWEST: its lowest rarity (a set without Commons, e.g. Celebrations,
     * fills its common slots with its cheapest rarity instead of any Rare).
     */
    private enum Fallback { RARE_FAMILY, PLAIN, LOWEST }

    private record W(Object pool, double weight, Fallback fallback) {}

    // ---- actual pull tables (open): hits much rarer than the pricing reference
    private static final W[] BASIC = {w(Rarity.COMMON, 63, Fallback.LOWEST), w(Rarity.UNCOMMON, 31, Fallback.LOWEST), w(Pool.PLAIN_RARE, 6, Fallback.PLAIN)};
    private static final W[] MID = {w(Rarity.Family.COMMON, 76, Fallback.LOWEST), w(Pool.PLAIN_RARE, 18, Fallback.PLAIN), w(Rarity.Family.DOUBLE_RARE, 6, Fallback.PLAIN)};
    /** Demigod slot weights (out of 100) of the two chase families; also used to solve the luck-slot weights. */
    private static final double SEMI_SIR = 7, SEMI_HYPER = 3;
    /** God slot weights per family (out of GOD_TOTAL); also used to solve the luck-slot weights. */
    private static final double GOD_UR = 35, GOD_IR = 30, GOD_SIR = 22, GOD_HYPER = 13, GOD_TOTAL = GOD_UR + GOD_IR + GOD_SIR + GOD_HYPER;
    private static final W[] SEMIGOD = {w(Rarity.Family.DOUBLE_RARE, 50, Fallback.PLAIN), w(Rarity.Family.ULTRA_RARE, 25, Fallback.PLAIN),
            w(Rarity.Family.ILLUSTRATION_RARE, 15, Fallback.PLAIN), w(Rarity.Family.SPECIAL_ILLUSTRATION_RARE, SEMI_SIR, Fallback.PLAIN),
            w(Rarity.Family.HYPER_RARE, SEMI_HYPER, Fallback.PLAIN)};
    /** Luck-slot weights (out of 100) of Special Illustration and Hyper Rares, solved from the per-pack targets. */
    public static final double LUCK_SIR = luckWeight(SIR_PACK_CHANCE, SEMI_SIR, GOD_SIR), LUCK_HYPER = luckWeight(HYPER_PACK_CHANCE, SEMI_HYPER, GOD_HYPER);
    private static final W[] LUCK = {w(Pool.PLAIN_RARE, 100 - 14 - 44 - 9 - 5.2 - LUCK_SIR - LUCK_HYPER, Fallback.PLAIN), w(Pool.HOLO_RARE, 14, Fallback.PLAIN),
            w(Rarity.Family.DOUBLE_RARE, 44, Fallback.PLAIN), w(Rarity.Family.ULTRA_RARE, 9, Fallback.PLAIN), w(Rarity.Family.ILLUSTRATION_RARE, 5.2, Fallback.PLAIN),
            w(Rarity.Family.SPECIAL_ILLUSTRATION_RARE, LUCK_SIR, Fallback.PLAIN), w(Rarity.Family.HYPER_RARE, LUCK_HYPER, Fallback.PLAIN)};
    // ---- pricing reference tables (expectedValue): the original odds, never used to open a pack
    private static final W[] PRICING_BASIC = {w(Rarity.COMMON, 60), w(Rarity.UNCOMMON, 30), w(Rarity.Family.RARE, 10)};
    private static final W[] PRICING_MID = {w(Rarity.Family.COMMON, 70), w(Rarity.Family.RARE, 20), w(Rarity.Family.DOUBLE_RARE, 10)};
    private static final W[] PRICING_LUCK = {w(Rarity.Family.DOUBLE_RARE, 83), w(Rarity.Family.ULTRA_RARE, 9), w(Rarity.Family.ILLUSTRATION_RARE, 4.6),
            w(Rarity.Family.SPECIAL_ILLUSTRATION_RARE, 1.9), w(Rarity.Family.HYPER_RARE, 0.9)};
    private static final W[] PRICING_SEMIGOD = {w(Rarity.Family.DOUBLE_RARE, 35), w(Rarity.Family.ULTRA_RARE, 30), w(Rarity.Family.ILLUSTRATION_RARE, 20),
            w(Rarity.Family.SPECIAL_ILLUSTRATION_RARE, 10), w(Rarity.Family.HYPER_RARE, 5)};
    /** God slot weights per family (pull and pricing alike); only the FULL-ART cards of each family are drawn (see the class doc). */
    private static final W[] GOD = {w(Rarity.Family.ULTRA_RARE, GOD_UR), w(Rarity.Family.ILLUSTRATION_RARE, GOD_IR),
            w(Rarity.Family.SPECIAL_ILLUSTRATION_RARE, GOD_SIR), w(Rarity.Family.HYPER_RARE, GOD_HYPER)};

    private static W w(Object pool, double weight) { return new W(pool, weight, Fallback.RARE_FAMILY); }

    /**
     * Luck-slot weight (out of 100) that makes P(at least one card of a family in a sealed pack) = target, counting a
     * normal pack (one luck slot), a demigod pack (two slots of weight semiWeight) and a god pack (five full-art slots
     * of weight godWeight / GOD_TOTAL), i.e. every opened pack.
     * target = normal · x + semi · (1 - (1 - semiWeight/100)^2) + god · (1 - (1 - godWeight/GOD_TOTAL)^5)  ->  x.
     */
    private static double luckWeight(double target, double semiWeight, double godWeight) {
        double normal = 1 - SEMIGOD_CHANCE - GOD_CHANCE, semi = SEMIGOD_CHANCE * (1 - Math.pow(1 - semiWeight / 100, 2));
        double god = GOD_CHANCE * (1 - Math.pow(1 - godWeight / GOD_TOTAL, 5));
        return Math.max(0, (target - semi - god) / normal * 100);
    }

    /**
     * Exact chance (0-1) that one SEALED pack of a set with every family holds at least one card of that family under
     * the pull odds, with god packs (all full art) included or not. Diagnostics and selftests.
     */
    public static double packHitChance(Rarity.Family family, boolean includeGod) {
        double luck = 0, semi = 0, god = 0, godTotal = 0;
        for (W x : LUCK) if (x.pool == family) luck += x.weight / 100;
        for (W x : SEMIGOD) if (x.pool == family) semi += x.weight / 100;
        for (W x : GOD) { godTotal += x.weight; if (x.pool == family) god += x.weight; }
        double p = (1 - SEMIGOD_CHANCE - GOD_CHANCE) * luck + SEMIGOD_CHANCE * (1 - Math.pow(1 - semi, 2));
        if (includeGod) p += GOD_CHANCE * (1 - Math.pow(1 - god / godTotal, 5));
        return p;
    }

    private static W w(Object pool, double weight, Fallback fallback) { return new W(pool, weight, fallback); }

    /**
     * The set's cards grouped by exact rarity and by family (no promos), plus the precomputed god slot:
     * god = bucket -> weight; godFullArt = whether every bucket holds only full-art cards (false = old-set fallback).
     */
    private record Pools(Map<Rarity, List<Item>> byRarity, Map<Rarity.Family, List<Item>> byFamily, List<Item> all,
                         Map<List<Item>, Double> god, boolean godFullArt, List<Item> godCards,
                         Map<W[], Map<List<Item>, Double>> weightCache) {}

    private static final Map<String, Pools> POOLS = new HashMap<>();

    private PackContents() {}

    /** Opened pack type when tearing a sealed one: 1 normal, 2 demigod, 3 god. */
    public static int rollTier(RandomSource r) {
        double x = r.nextDouble();
        return x < GOD_CHANCE ? 3 : x < GOD_CHANCE + SEMIGOD_CHANCE ? 2 : 1;
    }

    /** The 5 cards of an opened pack of that set and type (1-3), with their print variant. */
    public static List<ItemStack> open(String set, int tier, RandomSource r) {
        Pools p = pools(set);
        List<ItemStack> out = new ArrayList<>();
        if (p == null || p.all.isEmpty()) return out;
        List<Map<List<Item>, Double>> slots = switch (tier) {
            case 3 -> Collections.nCopies(5, p.god);
            case 2 -> {
                Map<List<Item>, Double> basic = weights(p, BASIC), semi = weights(p, SEMIGOD);
                yield List.of(basic, basic, basic, semi, semi);
            }
            default -> {
                Map<List<Item>, Double> basic = weights(p, BASIC);
                yield List.of(basic, basic, basic, weights(p, MID), weights(p, LUCK));
            }
        };
        for (Map<List<Item>, Double> slot : slots) {
            Item it = pick(slot, r);
            ItemStack st = new ItemStack(it);
            out.add(PrintVariant.apply(st, PrintVariant.roll(r, CardInfo.id(st))));
        }
        return out;
    }

    /**
     * Do the set's god packs contain only full-art cards? False only for sets with no full-art card at all, which use
     * the documented fallback (their highest rarities). Also false if the set does not exist.
     */
    public static boolean godIsFullArt(String set) {
        Pools p = pools(set);
        return p != null && p.godFullArt;
    }

    /** Every card a god pack of that set can contain (empty if the set does not exist). */
    public static List<Item> godCards(String set) {
        Pools p = pools(set);
        return p == null ? List.of() : p.godCards;
    }

    /**
     * Effective slot weights in that set: the weight of missing families goes to the fallback one. Cached per set and
     * table (arrays hash by identity), since the result never changes once the set's pools are built.
     */
    private static Map<List<Item>, Double> weights(Pools p, W[] slot) {
        return p.weightCache.computeIfAbsent(slot, s -> Collections.unmodifiableMap(computeWeights(p, s)));
    }

    private static Map<List<Item>, Double> computeWeights(Pools p, W[] slot) {
        Map<List<Item>, Double> out = new LinkedHashMap<>();
        List<Item> rareFamily = !p.byFamily.getOrDefault(Rarity.Family.RARE, List.of()).isEmpty() ? p.byFamily.get(Rarity.Family.RARE)
                : !p.byFamily.getOrDefault(Rarity.Family.COMMON, List.of()).isEmpty() ? p.byFamily.get(Rarity.Family.COMMON) : p.all;
        for (W w : slot) {
            List<Item> l = list(p, w.pool);
            if (l.isEmpty()) l = switch (w.fallback) {
                case RARE_FAMILY -> rareFamily;
                case PLAIN -> !p.byRarity.getOrDefault(Rarity.RARE, List.of()).isEmpty() ? p.byRarity.get(Rarity.RARE) : rareFamily;
                case LOWEST -> lowest(p);
            };
            out.merge(l, w.weight, Double::sum);
        }
        return out;
    }

    /** The set's lowest rarity by rank (no promos or unknowns); the whole set if there is none. */
    private static List<Item> lowest(Pools p) {
        Rarity best = null;
        for (Rarity r : p.byRarity.keySet())
            if (r != Rarity.PROMO && r != Rarity.UNKNOWN && !p.byRarity.get(r).isEmpty() && (best == null || r.rank < best.rank)) best = r;
        return best == null ? p.all : p.byRarity.get(best);
    }

    private static Item pick(Map<List<Item>, Double> ws, RandomSource r) {
        double total = 0;
        for (double v : ws.values()) total += v;
        double x = r.nextDouble() * total;
        for (Map.Entry<List<Item>, Double> e : ws.entrySet()) {
            x -= e.getValue();
            if (x < 0 || e.getValue() == total) return e.getKey().get(r.nextInt(e.getKey().size()));
        }
        List<Item> last = ws.keySet().iterator().next();
        return last.get(r.nextInt(last.size()));
    }

    /**
     * PRICING reference: average value (in whatever usd returns for each card) of a SEALED pack of that set under the
     * pricing reference odds ({@link #PRICING_SEMIGOD_CHANCE}, {@link #PRICING_GOD_CHANCE} and the PRICING_* slot tables:
     * normal 96 %, demigod 3 %, god 1 %), NOT the actual pull odds of {@link #open}. Pack and box prices are built on
     * this, so they do not drop when the pull odds get harsher. God = full-art composition, or the fallback for old sets.
     * No print variants. 0 if the set does not exist.
     */
    public static double expectedValue(String set, java.util.function.ToDoubleFunction<ResourceLocation> usd) {
        return expectedValue(set, usd, PRICING_BASIC, PRICING_MID, PRICING_LUCK, PRICING_SEMIGOD, PRICING_SEMIGOD_CHANCE, PRICING_GOD_CHANCE);
    }

    /**
     * Average value of a SEALED pack of that set under the ACTUAL pull odds ({@link #rollTier} + {@link #open}), without
     * print variants. Always below {@link #expectedValue} (diagnostics and selftests; prices never use it).
     */
    public static double pullExpectedValue(String set, java.util.function.ToDoubleFunction<ResourceLocation> usd) {
        return expectedValue(set, usd, BASIC, MID, LUCK, SEMIGOD, SEMIGOD_CHANCE, GOD_CHANCE);
    }

    private static double expectedValue(String set, java.util.function.ToDoubleFunction<ResourceLocation> usd,
                                        W[] basicT, W[] midT, W[] luckT, W[] semiT, double semiChance, double godChance) {
        Pools p = pools(set);
        if (p == null || p.all.isEmpty()) return 0;
        Map<List<Item>, Double> mean = new HashMap<>();
        java.util.function.Function<Map<List<Item>, Double>, Double> slotValue = ws -> {
            double total = 0, v = 0;
            for (double x : ws.values()) total += x;
            if (total <= 0) return 0.0;
            for (Map.Entry<List<Item>, Double> e : ws.entrySet()) {
                double m = mean.computeIfAbsent(e.getKey(), l -> {
                    double sum = 0;
                    for (Item it : l) sum += usd.applyAsDouble(net.minecraft.core.registries.BuiltInRegistries.ITEM.getKey(it));
                    return sum / l.size();
                });
                v += e.getValue() / total * m;
            }
            return v;
        };
        double basic = slotValue.apply(weights(p, basicT));
        double normal = 3 * basic + slotValue.apply(weights(p, midT)) + slotValue.apply(weights(p, luckT));
        double semi = 3 * basic + 2 * slotValue.apply(weights(p, semiT));
        double god = 5 * slotValue.apply(p.god);
        return (1 - semiChance - godChance) * normal + semiChance * semi + godChance * god;
    }

    private static List<Item> list(Pools p, Object pool) {
        if (pool instanceof Rarity r) return p.byRarity.getOrDefault(r, List.of());
        if (pool == Pool.PLAIN_RARE) return p.byRarity.getOrDefault(Rarity.RARE, List.of());
        if (pool == Pool.HOLO_RARE) {
            List<Item> out = new ArrayList<>();
            for (Map.Entry<Rarity, List<Item>> e : p.byRarity.entrySet())
                if (e.getKey().family == Rarity.Family.RARE && e.getKey().tier >= 1 && e.getKey() != Rarity.PROMO) out.addAll(e.getValue());
            return out;
        }
        return p.byFamily.getOrDefault((Rarity.Family) pool, List.of());
    }

    private static synchronized Pools pools(String set) {
        return POOLS.computeIfAbsent(set, s -> {
            CardCatalog.SetInfo info = CardCatalog.set(s);
            if (info == null) return null;
            Map<Rarity, List<Item>> byR = new EnumMap<>(Rarity.class);
            Map<Rarity.Family, List<Item>> byF = new EnumMap<>(Rarity.Family.class);
            Map<Rarity.Family, List<Item>> fullArt = new EnumMap<>(Rarity.Family.class);
            List<Item> all = new ArrayList<>();
            for (String leaf : info.cards().keySet()) {
                ResourceLocation id = ResourceLocation.fromNamespaceAndPath(CardInfo.NS, s + "/cards/" + leaf);
                Item it = CardInfo.item(id);
                if (it == null) continue;
                Rarity r = Rarity.of(id);
                if (r == Rarity.PROMO) continue;
                byR.computeIfAbsent(r, k -> new ArrayList<>()).add(it);
                byF.computeIfAbsent(r.family, k -> new ArrayList<>()).add(it);
                all.add(it);
                if (FullArt.isFullArt(id)) fullArt.computeIfAbsent(godBucket(r.family), k -> new ArrayList<>()).add(it);
            }
            // god slot: full-art cards of each family with the GOD weights; families without full arts are dropped
            Map<List<Item>, Double> god = new LinkedHashMap<>();
            for (W w : GOD) {
                List<Item> l = fullArt.get((Rarity.Family) w.pool);
                if (l != null && !l.isEmpty()) god.merge(l, w.weight, Double::sum);
            }
            boolean godFullArt = !god.isEmpty();
            if (!godFullArt && !all.isEmpty()) god.put(fallbackGodPool(byR, byF, all), 1.0);
            List<Item> godCards = new ArrayList<>();
            for (List<Item> l : god.keySet()) godCards.addAll(l);
            return new Pools(byR, byF, all, god, godFullArt, Collections.unmodifiableList(godCards), new java.util.concurrent.ConcurrentHashMap<>());
        });
    }

    /**
     * God bucket of a full-art card: its own family when it is one of the four god families; a full-art card of a lower
     * family (only possible through an art tag on an unusual rarity) counts as Ultra.
     */
    private static Rarity.Family godBucket(Rarity.Family f) {
        return switch (f) {
            case ILLUSTRATION_RARE, SPECIAL_ILLUSTRATION_RARE, HYPER_RARE -> f;
            default -> Rarity.Family.ULTRA_RARE;
        };
    }

    /**
     * God pool of a set without full-art cards: holo-or-better rarities (tier &ge; 1) from the highest rank down until
     * {@link #FALLBACK_MIN_CARDS} different cards are reached (whole rarities are taken, so a rank is never split).
     * No such rarity: the Rare family, else the whole set.
     */
    private static List<Item> fallbackGodPool(Map<Rarity, List<Item>> byR, Map<Rarity.Family, List<Item>> byF, List<Item> all) {
        List<Rarity> rarities = new ArrayList<>();
        for (Rarity r : byR.keySet()) if (r.tier >= 1 && r != Rarity.PROMO && r != Rarity.UNKNOWN) rarities.add(r);
        rarities.sort((a, b) -> Integer.compare(b.rank, a.rank));
        List<Item> out = new ArrayList<>();
        int i = 0;
        while (i < rarities.size() && out.size() < FALLBACK_MIN_CARDS) {
            int rank = rarities.get(i).rank;
            while (i < rarities.size() && rarities.get(i).rank == rank) out.addAll(byR.get(rarities.get(i++)));
        }
        if (!out.isEmpty()) return out;
        List<Item> rare = byF.getOrDefault(Rarity.Family.RARE, List.of());
        return rare.isEmpty() ? all : rare;
    }
}
