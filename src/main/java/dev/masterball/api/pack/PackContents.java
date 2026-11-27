package dev.masterball.api.pack;

import dev.masterball.api.card.CardCatalog;
import dev.masterball.api.card.CardInfo;
import dev.masterball.api.card.FullArt;
import dev.masterball.api.card.PrintVariant;
import dev.masterball.api.card.Rarity;
import net.minecraft.item.Item;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Identifier;
import net.minecraft.util.math.random.Random;

import java.util.ArrayList;
import java.util.Collections;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * What each pack contains. Always 5 cards (as in ScalperTCG, to leave the economy untouched) drawn from the set by official
 * rarity family. If the set lacks a family (e.g. old sets without Double Rares) its weight goes to the set's Rares/Holos
 * (and, if there are none either, to the commons), never to the rarer families: that way an old set with a few
 * Secret Rares does not hand them out in every pack.
 *
 * <pre>
 * Sealed -> opened: normal 96 %, demigod 3 %, god 1 %.
 * Normal:     3 × (Common 60 · Uncommon 30 · Rare/Holo 10)
 *             1 × (Common/Uncommon/Rare 90 · Double Rare and mechanics 10)
 *             1 × luck slot: Double 83 · Ultra 9 · Illustration 4.6 · Special Illustration 1.9 · Hyper 0.9
 *             (no Double Rares in the set: Rares/Holos)
 * Demigod:    3 × like normal + 2 × (Double 35 · Ultra 30 · Illustration 20 · Special Illustration 10 · Hyper 5)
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
    public static final double SEMIGOD_CHANCE = 0.03, GOD_CHANCE = 0.01;
    /** Fallback god pool (sets without full arts): minimum number of different cards before stopping at a lower rarity. */
    public static final int FALLBACK_MIN_CARDS = 5;

    private record W(Object pool, double weight) {}

    private static final W[] BASIC = {w(Rarity.COMMON, 60), w(Rarity.UNCOMMON, 30), w(Rarity.Family.RARE, 10)};
    private static final W[] MID = {w(Rarity.Family.COMMON, 70), w(Rarity.Family.RARE, 20), w(Rarity.Family.DOUBLE_RARE, 10)};
    private static final W[] LUCK = {w(Rarity.Family.DOUBLE_RARE, 83), w(Rarity.Family.ULTRA_RARE, 9), w(Rarity.Family.ILLUSTRATION_RARE, 4.6),
            w(Rarity.Family.SPECIAL_ILLUSTRATION_RARE, 1.9), w(Rarity.Family.HYPER_RARE, 0.9)};
    private static final W[] SEMIGOD = {w(Rarity.Family.DOUBLE_RARE, 35), w(Rarity.Family.ULTRA_RARE, 30), w(Rarity.Family.ILLUSTRATION_RARE, 20),
            w(Rarity.Family.SPECIAL_ILLUSTRATION_RARE, 10), w(Rarity.Family.HYPER_RARE, 5)};
    /** God slot weights per family; only the FULL-ART cards of each family are drawn (see the class doc). */
    private static final W[] GOD = {w(Rarity.Family.ULTRA_RARE, 35), w(Rarity.Family.ILLUSTRATION_RARE, 30),
            w(Rarity.Family.SPECIAL_ILLUSTRATION_RARE, 22), w(Rarity.Family.HYPER_RARE, 13)};

    private static W w(Object pool, double weight) { return new W(pool, weight); }

    /**
     * The set's cards grouped by exact rarity and by family (no promos), plus the precomputed god slot:
     * god = bucket -> weight; godFullArt = whether every bucket holds only full-art cards (false = old-set fallback).
     */
    private record Pools(Map<Rarity, List<Item>> byRarity, Map<Rarity.Family, List<Item>> byFamily, List<Item> all,
                         Map<List<Item>, Double> god, boolean godFullArt, List<Item> godCards) {}

    private static final Map<String, Pools> POOLS = new HashMap<>();

    private PackContents() {}

    /** Opened pack type when tearing a sealed one: 1 normal, 2 demigod, 3 god. */
    public static int rollTier(Random r) {
        double x = r.nextDouble();
        return x < GOD_CHANCE ? 3 : x < GOD_CHANCE + SEMIGOD_CHANCE ? 2 : 1;
    }

    /** The 5 cards of an opened pack of that set and type (1-3), with their print variant. */
    public static List<ItemStack> open(String set, int tier, Random r) {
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

    /** Effective slot weights in that set: the weight of missing families goes to the fallback one. */
    private static Map<List<Item>, Double> weights(Pools p, W[] slot) {
        Map<List<Item>, Double> out = new LinkedHashMap<>();
        List<Item> fallback = !p.byFamily.getOrDefault(Rarity.Family.RARE, List.of()).isEmpty() ? p.byFamily.get(Rarity.Family.RARE)
                : !p.byFamily.getOrDefault(Rarity.Family.COMMON, List.of()).isEmpty() ? p.byFamily.get(Rarity.Family.COMMON) : p.all;
        for (W w : slot) {
            List<Item> l = list(p, w.pool);
            out.merge(l.isEmpty() ? fallback : l, w.weight, Double::sum);
        }
        return out;
    }

    private static Item pick(Map<List<Item>, Double> ws, Random r) {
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
     * Average value (in whatever usd returns for each card) of a SEALED pack of that set: normal 96 %, demigod 3 %,
     * god 1 %, with the same weights as {@link #open} (god = full-art composition, or the fallback for old sets).
     * No print variants. 0 if the set does not exist.
     */
    public static double expectedValue(String set, java.util.function.ToDoubleFunction<Identifier> usd) {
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
                    for (Item it : l) sum += usd.applyAsDouble(net.minecraft.registry.Registries.ITEM.getId(it));
                    return sum / l.size();
                });
                v += e.getValue() / total * m;
            }
            return v;
        };
        double basic = slotValue.apply(weights(p, BASIC));
        double normal = 3 * basic + slotValue.apply(weights(p, MID)) + slotValue.apply(weights(p, LUCK));
        double semi = 3 * basic + 2 * slotValue.apply(weights(p, SEMIGOD));
        double god = 5 * slotValue.apply(p.god);
        return (1 - SEMIGOD_CHANCE - GOD_CHANCE) * normal + SEMIGOD_CHANCE * semi + GOD_CHANCE * god;
    }

    private static List<Item> list(Pools p, Object pool) {
        if (pool instanceof Rarity r) return p.byRarity.getOrDefault(r, List.of());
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
                Identifier id = Identifier.of(CardInfo.NS, s + "/cards/" + leaf);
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
            return new Pools(byR, byF, all, god, godFullArt, Collections.unmodifiableList(godCards));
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
