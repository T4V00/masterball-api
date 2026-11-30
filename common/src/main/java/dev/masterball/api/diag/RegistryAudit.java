package dev.masterball.api.diag;

import dev.masterball.api.ApiConfig;
import dev.masterball.api.MasterballApi;
import dev.masterball.api.platform.Platform;
import net.minecraft.core.DefaultedRegistry;
import net.minecraft.core.Registry;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.AbstractMap;
import java.util.ArrayList;
import java.util.BitSet;
import java.util.HashMap;
import java.util.IdentityHashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeSet;

/**
 * 0.4.0: read-only consistency check of every built-in registry ({@link BuiltInRegistries#REGISTRY}), run once when a
 * server starts and once on the client after the game has loaded (config {@code registryAudit}, default on).
 * <p>
 * Why: a client crashed on leaving a server with an NPE in Fabric's registry sync ({@code SimpleRegistry.remap} from
 * {@code unmap}): after joining, a synced registry had an empty raw-id slot, i.e. the host's sync map skipped an id.
 * That happens when some mod registers the same value under two ids, the same key twice, or a value whose
 * {@code getKey} is null. This audit names every such registry and the namespaces involved in latest.log, so the
 * culprit mod can be found. It never changes a registry (no remap / unmap fix: on purpose, until the culprit is known).
 * <p>
 * Problems found (ERROR lines; a single INFO line "all N registries consistent" when clean). Each defect is counted
 * once, under the kind that names its cause: an empty slot that is also missing from the sync map is one HOLE (tagged
 * on its line), one value under several ids is one DUPLICATE_VALUE (not also a DUPLICATE_KEY). If the audit itself
 * throws on a registry it is logged as a WARN ({@link Kind#AUDIT_FAILED}), never as a registry problem.
 * <ul>
 *   <li><b>empty raw ids</b>: a raw id below the registry's top id with no value (with the keys on both sides);</li>
 *   <li><b>same value under several ids</b>: one object registered under two keys, or a raw id whose value reports
 *       a different raw id of its own;</li>
 *   <li><b>same key several times</b>: two raw ids whose values report the same key;</li>
 *   <li><b>getKey == null</b>: a value (listed by the registry) that the registry cannot name;</li>
 *   <li><b>left out of the sync map</b> (only where the loader syncs raw ids, see {@link Platform#registryIdsSynced}):
 *       the exact map Fabric's RegistrySyncManager would build (iterate the registry, skip null keys, key -&gt; raw id)
 *       is missing raw ids, so a joining client gets an empty slot there.</li>
 * </ul>
 * The checks work on a {@link View} so selftests can feed synthetic broken registries.
 */
public final class RegistryAudit {
    /** Detail lines logged per problem kind and registry (the count is always exact). */
    public static final int MAX_DETAILS = 12;

    private RegistryAudit() {}

    /** Problem kinds, in log order. */
    public enum Kind {
        HOLE("empty raw ids"),
        DUPLICATE_VALUE("same value under several ids"),
        DUPLICATE_KEY("same key several times"),
        NULL_KEY("getKey == null"),
        MISSING_FROM_SYNC("raw ids left out of the client sync map"),
        /** Not a registry problem: the audit itself threw on this registry (logged as a WARN, never as inconsistent). */
        AUDIT_FAILED("audit failed on this registry");

        public final String label;

        Kind(String label) { this.label = label; }
    }

    /** Read-only access to one registry's raw ids: a real {@link Registry} ({@link #of}) or a synthetic one (selftests). */
    public interface View {
        /** Number of entries (Registry.size()). */
        int size();

        /** Value at a raw id, or null (may also throw for a broken slot: treated as empty). */
        @Nullable Object byId(int rawId);

        /** The raw id the registry gives this value (-1 = unknown). */
        int idOf(Object value);

        /** The key the registry gives this value, or null. */
        @Nullable ResourceLocation keyOf(Object value);

        /** Key -&gt; value pairs as the registry lists them. */
        Iterable<Map.Entry<ResourceLocation, Object>> entries();

        /** Values in the registry's own iteration order (what Fabric's sync map iterates; may throw). */
        Iterable<?> iterationOrder();

        /** The default value of a defaulted registry (an empty raw id reads as this value there), else null. */
        @Nullable Object defaultValue();
    }

    /** The result for one registry. */
    public static final class Report {
        public final String registry;
        public final boolean synced;
        public final int[] counts = new int[Kind.values().length];
        public final Map<Kind, List<String>> details = new LinkedHashMap<>();
        /** Namespaces of the keys directly involved in a problem. */
        public final TreeSet<String> namespaces = new TreeSet<>();
        /** Namespaces of the keys next to empty / unsynced raw ids (usually the mod that registered around there). */
        public final TreeSet<String> nearby = new TreeSet<>();
        public int checkedIds;

        Report(String registry, boolean synced) {
            this.registry = registry;
            this.synced = synced;
        }

        public int count(Kind k) { return counts[k.ordinal()]; }

        /** Registry problems found (each defect is counted once, under one kind; {@link Kind#AUDIT_FAILED} excluded). */
        public int issues() {
            int n = 0;
            for (Kind k : Kind.values()) if (k != Kind.AUDIT_FAILED) n += counts[k.ordinal()];
            return n;
        }

        /** True when the audit itself threw on this registry (its problem counts are then incomplete). */
        public boolean failed() { return count(Kind.AUDIT_FAILED) > 0; }

        public boolean clean() { return issues() == 0 && !failed(); }

        void add(Kind k, String detail) {
            counts[k.ordinal()]++;
            List<String> l = details.computeIfAbsent(k, x -> new ArrayList<>());
            if (l.size() < MAX_DETAILS) l.add(detail);
        }

        void involve(@Nullable ResourceLocation key) {
            if (key != null) namespaces.add(key.getNamespace());
        }

        void near(@Nullable ResourceLocation key) {
            if (key != null) nearby.add(key.getNamespace());
        }
    }

    /** The result of a whole run. */
    public record Summary(String side, int registries, List<Report> problems) {
        public boolean clean() { return problems.isEmpty(); }
    }

    // ------------------------------------------------------------------ entry points

    /**
     * Runs the audit over every built-in registry and logs it (respects config {@code registryAudit}). Never throws:
     * a diagnostic must not break the game.
     *
     * @param side "server" or "client" (only for the log lines)
     */
    public static void runLogged(String side) {
        if (ApiConfig.INSTANCE != null && !ApiConfig.INSTANCE.registryAudit) return;
        try {
            long t0 = System.nanoTime();
            Summary s = auditAll(side);
            log(s, (System.nanoTime() - t0) / 1_000_000L);
        } catch (Throwable t) {
            MasterballApi.LOGGER.warn("Registry audit ({}) could not run", side, t);
        }
    }

    /** Audits every registry in {@link BuiltInRegistries#REGISTRY} (read-only, no logging). */
    public static Summary auditAll(String side) {
        List<Report> problems = new ArrayList<>();
        int n = 0;
        for (Registry<?> reg : BuiltInRegistries.REGISTRY) {
            n++;
            ResourceKey<? extends Registry<?>> key = reg.key();
            boolean synced;
            try {
                synced = Platform.INSTANCE.registryIdsSynced(key);
            } catch (Throwable t) {
                synced = false;
            }
            Report r;
            try {
                r = audit(key.location().toString(), of(reg), synced);
            } catch (Throwable t) {
                r = new Report(key.location().toString(), synced);
                r.add(Kind.AUDIT_FAILED, "the audit itself threw on this registry (not a registry problem): " + t);
            }
            if (!r.clean()) problems.add(r);
        }
        return new Summary(side, n, problems);
    }

    /** A read-only {@link View} of a real registry. */
    @SuppressWarnings("unchecked")
    public static <T> View of(Registry<T> reg) {
        Object def = null;
        if (reg instanceof DefaultedRegistry<T> d) def = reg.get(d.getDefaultKey());
        final Object defaultValue = def;
        return new View() {
            @Override public int size() { return reg.size(); }

            @Override public @Nullable Object byId(int rawId) { return reg.byId(rawId); }

            @Override public int idOf(Object value) { return reg.getId((T) value); }

            @Override public @Nullable ResourceLocation keyOf(Object value) { return reg.getKey((T) value); }

            @Override public Iterable<Map.Entry<ResourceLocation, Object>> entries() {
                return () -> {
                    Iterator<Map.Entry<ResourceKey<T>, T>> it = reg.entrySet().iterator();
                    return new Iterator<>() {
                        @Override public boolean hasNext() { return it.hasNext(); }

                        @Override public Map.Entry<ResourceLocation, Object> next() {
                            Map.Entry<ResourceKey<T>, T> e = it.next();
                            return new AbstractMap.SimpleImmutableEntry<>(e.getKey().location(), e.getValue());
                        }
                    };
                };
            }

            @Override public Iterable<?> iterationOrder() { return reg; }

            @Override public @Nullable Object defaultValue() { return defaultValue; }
        };
    }

    // ------------------------------------------------------------------ the checks

    /** Audits one registry view (pure: no logging, no changes). */
    public static Report audit(String name, View v, boolean synced) {
        Report rep = new Report(name, synced);
        Object def = v.defaultValue();
        int defaultId = def == null ? -1 : safeId(v, def);

        // 1) the listed entries: one object under several keys, getKey null or pointing elsewhere. Grouped by value
        // first, so one value under N keys is ONE problem (not one per extra key plus one for the key it reports).
        IdentityHashMap<Object, List<ResourceLocation>> keysOfValue = new IdentityHashMap<>();
        List<Object> listedValues = new ArrayList<>();
        int maxRaw = -1;
        for (Map.Entry<ResourceLocation, Object> e : v.entries()) {
            ResourceLocation k = e.getKey();
            Object val = e.getValue();
            if (val == null) {
                rep.add(Kind.NULL_KEY, k + " is listed without a value");
                rep.involve(k);
                continue;
            }
            List<ResourceLocation> ks = keysOfValue.get(val);
            if (ks == null) {
                keysOfValue.put(val, ks = new ArrayList<>(1));
                listedValues.add(val);
            }
            ks.add(k);
            int raw = safeId(v, val);
            if (raw > maxRaw) maxRaw = raw;
        }
        // values already reported as "same value under several ids": the raw-id pass does not report them again
        IdentityHashMap<Object, Boolean> duplicateValues = new IdentityHashMap<>();
        for (Object val : listedValues) {
            List<ResourceLocation> ks = keysOfValue.get(val);
            int raw = safeId(v, val);
            ResourceLocation own = safeKey(v, val);
            if (ks.size() > 1) {
                rep.add(Kind.DUPLICATE_VALUE, "the same " + cls(val) + " is registered as " + ks
                        + " (the registry names it " + (own == null ? "nothing" : own) + ", raw id " + raw + ")");
                for (ResourceLocation k : ks) rep.involve(k);
                rep.involve(own);
                duplicateValues.put(val, Boolean.TRUE);
            } else if (own == null) {
                rep.add(Kind.NULL_KEY, "entry " + ks.get(0) + " (" + cls(val) + ", raw id " + raw + "): getKey returns null");
                rep.involve(ks.get(0));
            } else if (!own.equals(ks.get(0))) {
                rep.add(Kind.DUPLICATE_VALUE, "entry " + ks.get(0) + " holds a " + cls(val) + " the registry names " + own
                        + " (one value under two ids)");
                rep.involve(ks.get(0));
                rep.involve(own);
                duplicateValues.put(val, Boolean.TRUE);
            }
        }

        // 2) every raw id from 0 to the top id: empty slots, keys seen twice, values whose own raw id differs
        int upper = Math.max(v.size(), maxRaw + 1);
        rep.checkedIds = upper;
        ResourceLocation[] keyAt = new ResourceLocation[upper];
        boolean[] empty = new boolean[upper];
        Object[] valueAt = new Object[upper];
        for (int r = 0; r < upper; r++) {
            Object val = safeById(v, r);
            if (val == null || (def != null && val == def && r != defaultId)) {
                empty[r] = true;
                continue;
            }
            valueAt[r] = val;
            keyAt[r] = safeKey(v, val);
        }
        // the sync map exactly as fabric-registry-sync builds it (iterate, skip null keys, key -> raw id)
        Map<ResourceLocation, Integer> idMap = new LinkedHashMap<>();
        BitSet sent = new BitSet(upper);
        if (synced) {
            String iterationError = null;
            try {
                for (Object o : v.iterationOrder()) {
                    ResourceLocation k = o == null ? null : safeKey(v, o);
                    if (k == null) continue;
                    idMap.put(k, safeId(v, o));
                }
            } catch (Throwable t) {
                iterationError = t.toString();
            }
            if (iterationError != null) {
                rep.add(Kind.MISSING_FROM_SYNC, "iterating the registry fails (" + iterationError
                        + "): the sync map cannot be built");
            }
            for (int raw : idMap.values()) if (raw >= 0 && raw < upper) sent.set(raw);
        }

        Map<ResourceLocation, Integer> firstRawOfKey = new HashMap<>();
        for (int r = 0; r < upper; r++) {
            if (empty[r]) {
                ResourceLocation before = neighbour(keyAt, empty, r, -1), after = neighbour(keyAt, empty, r, 1);
                // an empty slot of a synced registry is never in the sync map: noted here, not counted again below
                rep.add(Kind.HOLE, "raw id " + r + " is empty (after " + (before == null ? "-" : before)
                        + ", before " + (after == null ? "-" : after) + ")"
                        + (synced && !sent.get(r) ? "; also missing from the sync map (joining clients get an empty slot here)" : ""));
                rep.near(before);
                rep.near(after);
                continue;
            }
            Object val = valueAt[r];
            ResourceLocation k = keyAt[r];
            if (k == null) {
                if (!keysOfValue.containsKey(val)) { // not listed by entries(): not reported above
                    rep.add(Kind.NULL_KEY, "raw id " + r + " holds a " + cls(val) + " the registry cannot name (getKey == null)");
                    rep.near(neighbour(keyAt, empty, r, -1));
                    rep.near(neighbour(keyAt, empty, r, 1));
                }
                continue;
            }
            Integer prev = firstRawOfKey.putIfAbsent(k, r);
            // the same object at both raw ids is one value under several raw ids (reported as such), not two values
            // claiming one key
            if (prev != null && valueAt[prev] != val) {
                rep.add(Kind.DUPLICATE_KEY, k + " is at raw ids " + prev + " and " + r);
                rep.involve(k);
            }
            int own = safeId(v, val);
            if (own != r && duplicateValues.put(val, Boolean.TRUE) == null) {
                rep.add(Kind.DUPLICATE_VALUE, "raw id " + r + " holds " + k + ", whose own raw id is " + own
                        + " (one value under several raw ids)");
                rep.involve(k);
            }
        }

        // 3) raw ids holding a value but missing from the sync map become client holes (empty slots: noted on the HOLE line)
        if (synced) {
            for (int r = 0; r < upper; r++) {
                if (sent.get(r) || empty[r]) continue;
                ResourceLocation k = keyAt[r];
                String why = k == null ? "getKey == null"
                        : idMap.containsKey(k) ? k + " is sent with raw id " + idMap.get(k) + " instead" : k + " is not sent";
                rep.add(Kind.MISSING_FROM_SYNC, "raw id " + r + " is not in the sync map (" + why + "): joining clients get an empty slot here");
                if (k != null) rep.involve(k);
                rep.near(neighbour(keyAt, empty, r, -1));
                rep.near(neighbour(keyAt, empty, r, 1));
            }
        }
        return rep;
    }

    // ------------------------------------------------------------------ logging

    private static void log(Summary s, long ms) {
        if (s.clean()) {
            MasterballApi.LOGGER.info("Registry audit ({}): all {} registries consistent ({} ms)", s.side(), s.registries(), ms);
            return;
        }
        TreeSet<String> all = new TreeSet<>();
        int inconsistent = 0;
        for (Report r : s.problems()) {
            if (r.failed()) {
                for (String d : r.details.getOrDefault(Kind.AUDIT_FAILED, List.of()))
                    MasterballApi.LOGGER.warn("Registry audit ({}): registry {} could not be fully checked: {}", s.side(), r.registry, d);
                if (r.issues() == 0) continue;
            }
            inconsistent++;
            all.addAll(r.namespaces);
            StringBuilder kinds = new StringBuilder();
            for (Kind k : Kind.values()) {
                if (k == Kind.AUDIT_FAILED || r.count(k) == 0) continue;
                if (!kinds.isEmpty()) kinds.append(", ");
                kinds.append(r.count(k)).append(' ').append(k.label);
            }
            MasterballApi.LOGGER.error("Registry audit ({}): registry {} [{} raw ids, {}] has {} problem(s): {}; namespaces involved: {}{}",
                    s.side(), r.registry, r.checkedIds, r.synced ? "synced to clients by raw id" : "not synced by raw id",
                    r.issues(), kinds, r.namespaces.isEmpty() ? "-" : String.join(", ", r.namespaces),
                    r.nearby.isEmpty() ? "" : " (next to the empty/unsynced ids: " + String.join(", ", r.nearby) + ")");
            for (Map.Entry<Kind, List<String>> e : r.details.entrySet()) {
                if (e.getKey() == Kind.AUDIT_FAILED) continue;
                for (String d : e.getValue()) MasterballApi.LOGGER.error("Registry audit ({}):   {} - {}", s.side(), r.registry, d);
                int more = r.count(e.getKey()) - e.getValue().size();
                if (more > 0) MasterballApi.LOGGER.error("Registry audit ({}):   {} - ... and {} more ({})", s.side(), r.registry, more, e.getKey().label);
            }
        }
        if (inconsistent == 0) {
            MasterballApi.LOGGER.info("Registry audit ({}): no inconsistencies found in {} registries ({} ms; see the warnings above "
                    + "for registries that could not be checked)", s.side(), s.registries(), ms);
            return;
        }
        MasterballApi.LOGGER.error("Registry audit ({}): {} of {} registries are inconsistent; namespaces involved: {}. "
                        + "A synced registry with problems can crash clients that join and leave this server (loader registry sync).",
                s.side(), inconsistent, s.registries(), all.isEmpty() ? "-" : String.join(", ", all));
    }

    // ------------------------------------------------------------------ helpers

    private static @Nullable ResourceLocation neighbour(ResourceLocation[] keyAt, boolean[] empty, int r, int dir) {
        for (int i = r + dir, steps = 0; i >= 0 && i < keyAt.length && steps < 64; i += dir, steps++)
            if (!empty[i] && keyAt[i] != null) return keyAt[i];
        return null;
    }

    private static @Nullable Object safeById(View v, int r) {
        try {
            return v.byId(r);
        } catch (RuntimeException e) {
            return null; // a broken slot (e.g. a null holder) reads as empty
        }
    }

    private static int safeId(View v, Object val) {
        try {
            return v.idOf(val);
        } catch (RuntimeException e) {
            return -1;
        }
    }

    private static @Nullable ResourceLocation safeKey(View v, Object val) {
        try {
            return v.keyOf(val);
        } catch (RuntimeException e) {
            return null;
        }
    }

    private static String cls(Object val) {
        return val.getClass().getName();
    }
}
