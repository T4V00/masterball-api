package dev.masterball.api.card;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.masterball.api.MasterballApi;
import org.jetbrains.annotations.Nullable;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.time.LocalDate;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Which cards and packs exist: data/masterball/cards/catalog.json (tools/gen_card_catalog.py). Read from the jar itself,
 * the same on client and server, before the items are registered.
 */
public final class CardCatalog {
    public record CardDef(String set, String leaf, String name, String number) {}

    /**
     * pack = name of the set's packs (sealed_&lt;pack&gt;, riped2_&lt;pack&gt;...); pocket = TCG Pocket set.
     * API 1.0: TCG Pocket sets are loaded again as collectibles under new ids (tcgp_a1, tcgp_b2a, ...); only the old
     * 0.8 ids in {@link #REMOVED_SETS} stay purged. series = era key (see {@link #series()}; empty when the catalog
     * has none), release = ISO date "yyyy-MM-dd" (empty when unknown).
     */
    public record SetInfo(String id, String code, String name, String pack, boolean pocket, Map<String, CardDef> cards,
                          String series, String release, List<String> products) {
        /** Pre-1.0 shape (no series / release), kept for callers built against API 0.x. */
        public SetInfo(String id, String code, String name, String pack, boolean pocket, Map<String, CardDef> cards) {
            this(id, code, name, pack, pocket, cards, "", "", List.of());
        }

        /**
         * API 1.0: does this sealed product really exist for the set (catalog "products": booster_pack, booster_box,
         * etb, tin, ...)? A set whose catalog lists no products at all is treated as having every product.
         */
        public boolean hasProduct(String product) {
            return products.isEmpty() || products.contains(product);
        }

        /**
         * API 1.0: series key for grouping, never empty: a missing or unknown series counts as "pocket" for Pocket sets
         * and "other" for the rest.
         */
        public String seriesKey() {
            return SERIES.contains(series) ? series : pocket ? "pocket" : "other";
        }

        /** 2.2.0 (API 1.2.0): what this set's pack item really is (booster pack, trainer kit, promo, energy bundle). */
        public ProductKind kind() { return ProductKind.of(id()); }
    }

    /**
     * API 1.0: series keys in display order (binder headers, creative tabs). Translation: masterball.series.&lt;key&gt;.
     */
    public static final List<String> SERIES = List.of("wotc", "ecard", "ex", "dp", "pt", "hgss", "col", "bw", "xy", "sm", "swsh",
            "sv", "me", "promo", "mcd", "pop", "kits", "pocket", "other");

    /**
     * TCG Pocket sets (digital-only game) removed in 0.9: only cards sold physically remain. Their items are no longer
     * registered, and anything saved with those ids (masterball:&lt;set&gt;/..., plus any namespace an add-on registers with
     * RemovedItems.registerRemovedNamespace) is discarded without flooding the error log (mixin.ItemStackMixin).
     */
    public static final Set<String> REMOVED_SETS = Set.of("gapex", "misland", "mrising", "cblaze");

    private static Map<String, SetInfo> sets;
    /**
     * 1.2.1: set id -&gt; alias leaf -&gt; its card (catalog "alias": "&lt;target leaf&gt;"). An alias is an old id of a card that
     * another leaf of the set now holds (tools/fix_card_numbering.py): its item stays registered so saves keep it, but it
     * is not in {@link SetInfo#cards()} (no pack pulls, no binder slot) and turns into the target card in an inventory.
     */
    private static Map<String, Map<String, CardDef>> aliases;
    /** 1.2.1: set id -&gt; alias leaf -&gt; target leaf. */
    private static Map<String, Map<String, String>> aliasTargets;
    /** API 1.0: set id -> first day it is obtainable (catalog "hidden_until"); sets without it are always obtainable. */
    private static Map<String, LocalDate> hiddenUntil;

    private CardCatalog() {}

    private static synchronized void load() {
        if (sets != null) return;
        Map<String, SetInfo> out = new LinkedHashMap<>();
        Map<String, LocalDate> hidden = new HashMap<>();
        Map<String, Map<String, CardDef>> al = new HashMap<>();
        Map<String, Map<String, String>> alTargets = new HashMap<>();
        try (InputStream in = CardCatalog.class.getClassLoader().getResourceAsStream("data/masterball/cards/catalog.json")) {
            if (in == null) throw new IllegalStateException("missing data/masterball/cards/catalog.json");
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("sets").entrySet()) {
                JsonObject s = e.getValue().getAsJsonObject();
                // API 1.0: TCG Pocket sets load again (new tcgp_* ids); only the purged 0.8 ids stay skipped
                if (REMOVED_SETS.contains(e.getKey())) continue;
                Map<String, CardDef> cards = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> c : s.getAsJsonObject("cards").entrySet()) {
                    JsonObject o = c.getValue().getAsJsonObject();
                    String name = o.has("n") && !o.get("n").isJsonNull() ? o.get("n").getAsString() : c.getKey();
                    CardDef def = new CardDef(e.getKey(), c.getKey(), name, o.has("no") ? o.get("no").getAsString() : "");
                    String target = o.has("alias") && !o.get("alias").isJsonNull() ? o.get("alias").getAsString() : "";
                    if (!target.isEmpty()) {
                        al.computeIfAbsent(e.getKey(), k -> new LinkedHashMap<>()).put(c.getKey(), def);
                        alTargets.computeIfAbsent(e.getKey(), k -> new HashMap<>()).put(c.getKey(), target);
                    } else cards.put(c.getKey(), def);
                }
                out.put(e.getKey(), new SetInfo(e.getKey(), s.get("code").getAsString(), s.get("name").getAsString(),
                        s.has("pack") ? s.get("pack").getAsString() : e.getKey(), s.has("pocket") && s.get("pocket").getAsBoolean(),
                        Collections.unmodifiableMap(cards), str(s, "series"), str(s, "release"), strings(s, "products")));
                String hu = str(s, "hidden_until");
                if (!hu.isEmpty()) {
                    try {
                        hidden.put(e.getKey(), LocalDate.parse(hu));
                    } catch (Exception bad) {
                        MasterballApi.LOGGER.warn("Catalog set {}: bad hidden_until '{}'", e.getKey(), hu);
                    }
                }
            }
        } catch (Exception e) {
            MasterballApi.LOGGER.error("Could not read the card catalog", e);
        }
        hiddenUntil = Collections.unmodifiableMap(hidden);
        // 1.2.1: an alias whose target is missing is dropped from the alias tables (its item would point nowhere)
        alTargets.forEach((set, m) -> m.entrySet().removeIf(x -> out.get(set) == null || !out.get(set).cards().containsKey(x.getValue())));
        al.forEach((set, m) -> m.keySet().removeIf(leaf -> !alTargets.getOrDefault(set, Map.of()).containsKey(leaf)));
        Map<String, Map<String, CardDef>> alOut = new HashMap<>();
        al.forEach((set, m) -> { if (!m.isEmpty()) alOut.put(set, Collections.unmodifiableMap(m)); });
        Map<String, Map<String, String>> tOut = new HashMap<>();
        alTargets.forEach((set, m) -> { if (!m.isEmpty()) tOut.put(set, Collections.unmodifiableMap(m)); });
        aliases = Collections.unmodifiableMap(alOut);
        aliasTargets = Collections.unmodifiableMap(tOut);
        sets = Collections.unmodifiableMap(out);
    }

    private static List<String> strings(JsonObject o, String key) {
        if (!o.has(key) || !o.get(key).isJsonArray()) return List.of();
        List<String> out = new java.util.ArrayList<>();
        for (JsonElement e : o.getAsJsonArray(key)) if (e.isJsonPrimitive()) out.add(e.getAsString());
        return List.copyOf(out);
    }

    private static String str(JsonObject o, String key) {
        return o.has(key) && !o.get(key).isJsonNull() ? o.get(key).getAsString() : "";
    }

    /** API 1.0: series keys in display order (same as {@link #SERIES}). */
    public static List<String> series() {
        return SERIES;
    }

    /** API 1.0: position of a series key in the display order; unknown keys sort with "other". */
    public static int seriesOrder(String key) {
        int i = SERIES.indexOf(key);
        return i < 0 ? SERIES.indexOf("other") : i;
    }

    private static final Comparator<SetInfo> DISPLAY_ORDER = Comparator.<SetInfo>comparingInt(s -> seriesOrder(s.seriesKey()))
            .thenComparing(s -> s.release().isEmpty() ? "9999" : s.release()).thenComparing(SetInfo::id);

    /** API 1.0: every set sorted for display: by series ({@link #SERIES} order), then release date, then id. */
    public static List<SetInfo> setsInDisplayOrder() {
        load();
        List<SetInfo> l = new ArrayList<>(sets.values());
        l.sort(DISPLAY_ORDER);
        return l;
    }

    /** API 1.0: the sets of one series in display order (unknown / missing series count as "other"). */
    public static List<SetInfo> sets(String series) {
        load();
        List<SetInfo> l = new ArrayList<>();
        for (SetInfo s : sets.values()) if (s.seriesKey().equals(series)) l.add(s);
        l.sort(DISPLAY_ORDER);
        return l;
    }

    /** API 1.0: first day the set is obtainable (catalog "hidden_until"), or null when it has no such date. */
    @Nullable
    public static LocalDate hiddenUntil(String setId) {
        load();
        return hiddenUntil.get(setId);
    }

    /**
     * API 1.0: may this set be sold, dropped or opened on that date? False for unknown and removed sets and before the
     * set's "hidden_until" date (e.g. a pre-added expansion). Its items are registered either way, so saves keep them.
     */
    public static boolean isObtainable(String setId, LocalDate today) {
        load();
        if (!sets.containsKey(setId)) return false;
        LocalDate from = hiddenUntil.get(setId);
        return from == null || !today.isBefore(from);
    }

    /** API 1.0: {@link #isObtainable(String, LocalDate)} for the current local date. */
    public static boolean isObtainable(String setId) {
        return isObtainable(setId, LocalDate.now());
    }

    public static Collection<SetInfo> sets() {
        load();
        return sets.values();
    }

    @Nullable
    public static SetInfo set(String id) {
        load();
        return sets.get(id);
    }

    /** The card of a leaf; 1.2.1: an alias leaf gives its own entry (same card data as its target). */
    @Nullable
    public static CardDef card(String set, String leaf) {
        SetInfo s = set(set);
        if (s == null) return null;
        CardDef d = s.cards().get(leaf);
        return d != null ? d : aliases.getOrDefault(set, Map.of()).get(leaf);
    }

    /** 1.2.1: alias leaves of a set (not in {@link SetInfo#cards()}), leaf -&gt; card; empty for most sets. */
    public static Map<String, CardDef> aliases(String set) {
        load();
        return aliases.getOrDefault(set, Map.of());
    }

    /** 1.2.1: every set id that has alias leaves. */
    public static Set<String> setsWithAliases() {
        load();
        return aliases.keySet();
    }

    /** 1.2.1: the leaf an alias stands for (same set), or null when the leaf is not an alias. */
    @Nullable
    public static String aliasTarget(String set, String leaf) {
        load();
        return aliasTargets.getOrDefault(set, Map.of()).get(leaf);
    }

    /**
     * Is this a card or pack id from a removed set (the 0.8 TCG Pocket ids; API 1.0's tcgp_* sets are not removed)? Only "masterball:" ids, plus any namespace an add-on
     * registered with {@link dev.masterball.api.migrate.RemovedItems#registerRemovedNamespace} (the API never acts on
     * another mod's items by itself).
     */
    public static boolean isRemovedId(@Nullable String id) {
        if (id == null) return false;
        int colon = id.indexOf(':');
        if (colon < 0) return false;
        String ns = id.substring(0, colon);
        if (!CardInfo.NS.equals(ns) && !dev.masterball.api.migrate.RemovedItems.isRemovedNamespace(ns)) return false;
        int slash = id.indexOf('/', colon + 1);
        return slash > colon + 1 && REMOVED_SETS.contains(id.substring(colon + 1, slash));
    }

    public static boolean isRemoved(@Nullable net.minecraft.resources.ResourceLocation id) {
        return id != null && isRemovedId(id.toString());
    }

    public static int cardCount() {
        load();
        int n = 0;
        for (SetInfo s : sets.values()) n += s.cards().size();
        return n;
    }
}
