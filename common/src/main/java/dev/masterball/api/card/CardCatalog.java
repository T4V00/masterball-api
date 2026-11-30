package dev.masterball.api.card;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.masterball.api.MasterballApi;
import org.jetbrains.annotations.Nullable;

import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Collection;
import java.util.Collections;
import java.util.LinkedHashMap;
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
     * Since 0.9 TCG Pocket sets are not loaded (see {@link #REMOVED_SETS}), so pocket is always false;
     * the field is kept so as not to break anyone reading it.
     */
    public record SetInfo(String id, String code, String name, String pack, boolean pocket, Map<String, CardDef> cards) {}

    /**
     * TCG Pocket sets (digital-only game) removed in 0.9: only cards sold physically remain. Their items are no longer
     * registered, and anything saved with those ids (masterball:&lt;set&gt;/..., plus any namespace an add-on registers with
     * RemovedItems.registerRemovedNamespace) is discarded without flooding the error log (mixin.ItemStackMixin).
     */
    public static final Set<String> REMOVED_SETS = Set.of("gapex", "misland", "mrising", "cblaze");

    private static Map<String, SetInfo> sets;

    private CardCatalog() {}

    private static synchronized void load() {
        if (sets != null) return;
        Map<String, SetInfo> out = new LinkedHashMap<>();
        try (InputStream in = CardCatalog.class.getClassLoader().getResourceAsStream("data/masterball/cards/catalog.json")) {
            if (in == null) throw new IllegalStateException("missing data/masterball/cards/catalog.json");
            JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
            for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("sets").entrySet()) {
                JsonObject s = e.getValue().getAsJsonObject();
                // TCG Pocket excluded: even if a catalog regeneration adds them back, their items are not created
                if (REMOVED_SETS.contains(e.getKey()) || s.has("pocket") && s.get("pocket").getAsBoolean()) continue;
                Map<String, CardDef> cards = new LinkedHashMap<>();
                for (Map.Entry<String, JsonElement> c : s.getAsJsonObject("cards").entrySet()) {
                    JsonObject o = c.getValue().getAsJsonObject();
                    String name = o.has("n") && !o.get("n").isJsonNull() ? o.get("n").getAsString() : c.getKey();
                    cards.put(c.getKey(), new CardDef(e.getKey(), c.getKey(), name, o.has("no") ? o.get("no").getAsString() : ""));
                }
                out.put(e.getKey(), new SetInfo(e.getKey(), s.get("code").getAsString(), s.get("name").getAsString(),
                        s.has("pack") ? s.get("pack").getAsString() : e.getKey(), s.has("pocket") && s.get("pocket").getAsBoolean(),
                        Collections.unmodifiableMap(cards)));
            }
        } catch (Exception e) {
            MasterballApi.LOGGER.error("Could not read the card catalog", e);
        }
        sets = Collections.unmodifiableMap(out);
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

    @Nullable
    public static CardDef card(String set, String leaf) {
        SetInfo s = set(set);
        return s == null ? null : s.cards().get(leaf);
    }

    /**
     * Is this a card or pack id from a removed set (TCG Pocket)? Only "masterball:" ids, plus any namespace an add-on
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
