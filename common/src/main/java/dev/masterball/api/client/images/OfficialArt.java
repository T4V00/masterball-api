package dev.masterball.api.client.images;

import com.mojang.blaze3d.platform.NativeImage;
import dev.masterball.api.ApiConfig;
import dev.masterball.api.MasterballApi;
import dev.masterball.api.card.ArtSources;
import dev.masterball.api.card.CardCatalog;
import dev.masterball.api.card.CardInfo;
import dev.masterball.api.client.art.CardArt;
import dev.masterball.api.platform.Platform;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentLinkedQueue;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * art: official card / pack / sealed-product art, downloaded at the player's option (opt-in, default off) from the
 * public image CDNs listed in {@link ArtSources} (data/masterball/cards/art_sources.json), lazily per set, and cached in
 * &lt;game&gt;/masterball/art (2.0 art contract, section 3.3). The mod ships and re-hosts no image.
 * <ul>
 *   <li>{@link #request} (any thread, O(1)): the image pack asks for an image it does not have; the generated art is served
 *       meanwhile. That image is queued at high priority and the rest of its set at low priority;</li>
 *   <li>downloads run on the "MasterBall art" daemon threads ({@link ArtFetcher}), decoding with {@link ArtDecoder},
 *       writing PNGs at most 512 px tall through {@link ArtCache};</li>
 *   <li>each new file is registered on the render thread, a few per tick ({@link #clientTick}): the folder listing of
 *       {@link ImageSources} is updated and the texture released ({@link CardTextures#invalidate}), so the next draw
 *       shows the official image. No full reload.</li>
 * </ul>
 */
public final class OfficialArt {
    public enum Consent {
        ASK("ask"), ALL("all"), SETS("sets"), OFF("off");

        public final String key;

        Consent(String key) { this.key = key; }

        public static Consent byKey(@Nullable String k) {
            if (k != null) for (Consent c : values()) if (c.key.equalsIgnoreCase(k.trim())) return c;
            return ASK;
        }
    }

    /** Folders cards/, packs/, products/. */
    public enum Kind {
        CARD("cards"), PACK("packs"), PRODUCT("products");

        public final String folder;

        Kind(String folder) { this.folder = folder; }

        @Nullable
        public static Kind byFolder(String folder) {
            for (Kind k : values()) if (k.folder.equals(folder)) return k;
            return null;
        }
    }

    public record SetStatus(int have, int total, long bytes, boolean queued, boolean running, int failed, boolean complete) {}

    /** Post-processing hook for PACK/PRODUCT images before they are written (PACKS registers PackArt here). */
    public interface PostProcessor {
        List<Out> process(Kind kind, String set, String key, NativeImage img, boolean logo);
    }

    /** rel under the kind folder, e.g. "mew151/sealed_mew151.png". */
    public record Out(String rel, NativeImage image) {}

    /** Product key of the booster pack item art. */
    public static final String BOOSTER_PACK = "booster_pack";
    public static final int MAX_HEIGHT = ImageResourcePack.MAX_HEIGHT;
    /** Free space needed before a set starts downloading. */
    public static final long MIN_FREE_BYTES = 256L << 20;
    /** A key whose every URL failed is not tried again for this long. */
    public static final long FAILED_RETRY_MS = 24L * 3600_000;
    private static final long SESSION_RETRY_MS = 10 * 60_000;
    /** New files registered per client tick (each releases one texture). */
    private static final int REGISTER_PER_TICK = 24;
    private static final String K = "masterball.art.official.";

    @Nullable private static volatile ArtCache cache;
    @Nullable private static volatile ArtFetcher fetcher;
    @Nullable private static volatile PostProcessor post;
    /** Sets planned (whole set queued) this session. */
    private static final Set<String> planned = ConcurrentHashMap.newKeySet();
    /** Sets that got at least one new file this session (toast once complete). */
    private static final Set<String> downloadedNow = ConcurrentHashMap.newKeySet();
    private static final Set<String> toasted = ConcurrentHashMap.newKeySet();
    /** kind/set/key -> retry after (network-only failures, this session only). */
    private static final Map<String, Long> sessionFailed = new ConcurrentHashMap<>();
    /** {folder, rel} of new files, registered on the render thread. */
    private static final ConcurrentLinkedQueue<String[]> added = new ConcurrentLinkedQueue<>();
    private static volatile boolean promptedThisSession, diskFull, writeFailureLogged;
    @Nullable private static volatile Set<String> chosenSets;

    private OfficialArt() {}

    // ------------------------------------------------------------------ setup

    public static Path cacheDir() {
        return Platform.INSTANCE.gameDir().resolve("masterball").resolve("art");
    }

    /** Client start: creates the cache and engine (no download happens until something is requested with consent). */
    public static void init() {
        engine();
    }

    private static synchronized ArtFetcher engine() {
        ArtFetcher f = fetcher;
        if (f != null) return f;
        ArtCache c = new ArtCache(cacheDir(), System::currentTimeMillis);
        cache = c;
        f = new ArtFetcher(ArtSources.ALLOWED_HOSTS, ArtFetcher.httpTransport(ArtSources.ALLOWED_HOSTS, userAgent()), new Handler(),
                System::currentTimeMillis, "MasterBall art");
        fetcher = f;
        // first task on the art thread: the URL list and the index (before any job is dispatched)
        f.submit(() -> {
            ArtSources.load();
            c.load(ArtSources.version());
            int refreshed = refreshChangedCards(c);
            int corrupt = c.scanAll();
            c.save();
            if (refreshed > 0) {
                MasterballApi.LOGGER.info("Official art: {} corrected card(s), their old pictures were removed and download again", refreshed);
                Minecraft.getInstance().execute(ImageSources::refresh);
            }
            if (corrupt > 0) {
                // art: empty / truncated files (crash mid-write) were deleted: they are downloaded again on demand
                MasterballApi.LOGGER.warn("Official art: removed {} damaged image file(s) from the cache", corrupt);
                Minecraft.getInstance().execute(ImageSources::refresh);
            }
        });
        return f;
    }

    /**
     * 1.2.1: the URL list is newer than this cache and corrected some cards (ArtSources#refreshedSince: e.g. Perfect
     * Order por073-por125 showed other cards): deletes the pictures saved for them in the art cache, the downscaled
     * copy (&lt;game&gt;/masterball/cache) and the API's own old bundle / download folders, so the right picture is
     * fetched again. The player's own image folders are never touched. Art thread. Returns the cards affected.
     */
    private static int refreshChangedCards(ArtCache c) {
        String prev = c.previousSources();
        if (prev == null) return 0;
        java.util.Set<String> keys = ArtSources.refreshedSince(prev);
        int n = 0;
        for (String k : keys) {
            int slash = k.indexOf('/');
            if (slash <= 0) continue;
            String set = k.substring(0, slash), leaf = k.substring(slash + 1);
            if (!ArtCache.safeName(set) || !ArtCache.safeName(leaf)) continue;
            boolean any = c.deleteCard(set, leaf);
            String rel = set + "/" + leaf + ".png";
            for (Path p : new Path[]{ImageSources.cachedPath("cards", rel), ImageSources.artPackTextures().resolve("cards").resolve(rel),
                    ImageSources.cacheDir().resolve("cards").resolve(rel)}) {
                try {
                    any |= java.nio.file.Files.deleteIfExists(p);
                } catch (Exception ignored) {}
            }
            if (any) n++;
        }
        return n;
    }

    private static ArtCache cache() {
        engine();
        return cache;
    }

    /** Generic User-Agent: the API name and version only. */
    public static String userAgent() {
        return "MasterBallTradersAPI/" + apiVersion();
    }

    private static String apiVersion() {
        for (String file : new String[]{"fabric.mod.json", "META-INF/neoforge.mods.toml"}) {
            try {
                var p = Platform.INSTANCE.modFile(MasterballApi.MOD_ID, file);
                if (p.isEmpty()) continue;
                String text = java.nio.file.Files.readString(p.get());
                var m = java.util.regex.Pattern.compile("version\"?\\s*[:=]\\s*\"(\\d[^\"]*)\"").matcher(text);
                if (m.find()) return m.group(1).replaceAll("[^0-9A-Za-z.+-]", "");
            } catch (Exception ignored) {}
        }
        return "1";
    }

    public static void setPostProcessor(PostProcessor p) {
        post = p;
    }

    // ------------------------------------------------------------------ consent

    public static Consent consent() {
        return ApiConfig.INSTANCE == null ? Consent.ASK : Consent.byKey(ApiConfig.INSTANCE.officialArt);
    }

    /** Saves the answer and switches the card art mode with it (official when on, original when off). Render thread. */
    public static void setConsent(Consent c) {
        Consent before = consent();
        ApiConfig.INSTANCE.officialArt = c.key;
        ApiConfig.save();
        chosenSets = null;
        planned.clear();
        if (c == Consent.ALL || c == Consent.SETS) {
            ArtFetcher f = engine();
            f.resume();
            diskFull = false;
            CardArt.setMode(CardArt.Mode.OFFICIAL);
        } else if (c == Consent.OFF) {
            ArtFetcher f = fetcher;
            if (f != null) f.cancel(null);
            if (before == Consent.ALL || before == Consent.SETS) CardArt.setMode(CardArt.Mode.ORIGINAL);
        }
        CardTextures.clearExistsCache(); // packs answered "missing" before are asked for again
    }

    public static boolean enabled() {
        Consent c = consent();
        return c == Consent.ALL || c == Consent.SETS;
    }

    public static boolean enabledFor(String set) {
        Consent c = consent();
        if (c == Consent.ALL) return true;
        if (c != Consent.SETS) return false;
        Set<String> s = chosenSets;
        if (s == null) {
            List<String> l = ApiConfig.INSTANCE.officialArtSets;
            s = l == null ? Set.of() : Set.copyOf(l);
            chosenSets = s;
        }
        return s.contains(set);
    }

    /** Adds / removes a set from officialArtSets (the "chosen sets" mode). Render thread. */
    public static void enableSet(String set, boolean on) {
        List<String> l = ApiConfig.INSTANCE.officialArtSets;
        if (l == null) l = ApiConfig.INSTANCE.officialArtSets = new ArrayList<>();
        if (on ? !l.contains(set) && l.add(set) : l.remove(set)) {
            ApiConfig.save();
            chosenSets = null;
            if (!on) {
                ArtFetcher f = fetcher;
                if (f != null) f.cancel(set);
                planned.remove(set);
            }
            CardTextures.clearExistsCache();
        }
    }

    public static boolean productsEnabled() {
        return ApiConfig.INSTANCE == null || ApiConfig.INSTANCE.officialArtProducts;
    }

    public static long capBytes() {
        int mb = ApiConfig.INSTANCE == null ? 2048 : ApiConfig.INSTANCE.officialArtCacheMB;
        return mb <= 0 ? 0 : mb * 1024L * 1024L;
    }

    /** 1.2.2: does the player have this image in another folder (see {@link ImageSources#hasElsewhere})? */
    private static boolean owned(Kind kind, String set, String key) {
        if (kind != Kind.PACK) return ImageSources.hasElsewhere(kind.folder, set + "/" + key + ".png");
        CardCatalog.SetInfo s = CardCatalog.set(set);
        String pack = s == null ? set : s.pack();
        return ImageSources.hasElsewhere("packs", set + "/sealed_" + pack + ".png") && ImageSources.hasElsewhere("packs", set + "/riped_" + pack + ".png");
    }

    /**
     * Opens the consent question once (consent still "ask", not yet shown this session). It opens after {@code current}
     * finished initializing and returns to it. True if it will open.
     */
    public static boolean promptIfNeeded(Screen current) {
        if (promptedThisSession || consent() != Consent.ASK) return false;
        promptedThisSession = true;
        Minecraft mc = Minecraft.getInstance();
        mc.tell(() -> {
            if (mc.screen == current) mc.setScreen(new OfficialArtConsentScreen(current));
        });
        return true;
    }

    /** "Not now": stays "ask", asked again next session at most. */
    static void askedThisSession() {
        promptedThisSession = true;
    }

    public static Screen settingsScreen(@Nullable Screen parent) {
        return new OfficialArtScreen(parent);
    }

    // ------------------------------------------------------------------ requests (any thread, O(1))

    /** An image is missing (the generated one is shown): queue it at high priority and its set at low. No-op unless enabled. */
    public static void request(Kind kind, String set, String key) {
        if (kind == null || set == null || key == null || !enabledFor(set)) return;
        if (kind != Kind.CARD && !productsEnabled()) return;
        String pk = kind == Kind.PACK ? BOOSTER_PACK : key; // any pack file (sealed_ / riped_) = the booster_pack art
        Kind k = kind;
        engine().submit(() -> {
            plan(k, set, pk, true);
            if (!ArtCache.nearCap(cache.totalBytes(), capBytes()) && planned.add(set)) planSet(set);
        });
    }

    /** The whole set at low priority (binder opened on it, "Download now"). Clears its past failures. */
    public static void requestSet(String set) {
        if (set == null || !enabledFor(set)) return;
        engine().resetHosts(); // art: a host marked down (429 burst...) gets another chance
        engine().submit(() -> {
            cache.clearFailed(set);
            sessionFailed.keySet().removeIf(id -> id.contains("/" + set + "/"));
            planned.add(set);
            planSet(set);
        });
    }

    /** Art thread. */
    private static void plan(Kind kind, String set, String key, boolean high) {
        ArtCache c = cache;
        ArtFetcher f = fetcher;
        if (c == null || f == null || CardCatalog.set(set) == null || !ArtCache.safeName(set) || !ArtCache.safeName(key)) return;
        if (has(kind, set, key) || owned(kind, set, key)) return;
        if (kind != Kind.CARD && c.isLogo(set, key)) return; // resolved from a logo that produced no file (forgotten when the URL list changes)
        String id = kind.folder + "/" + set + "/" + key;
        Long retry = sessionFailed.get(id);
        long now = System.currentTimeMillis();
        if (retry != null && retry > now) return;
        if (c.failedUntil(set, key) > now) return;
        if (diskFull) return;
        List<URI> urls = kind == Kind.CARD ? ArtSources.card(set, key) : ArtSources.product(set, key);
        if (urls.isEmpty()) return;
        f.enqueue(kind.folder, set, key, urls, high);
    }

    /** Art thread: every card, the pack and the products of a set that are not on disk yet. */
    private static void planSet(String set) {
        ArtCache c = cache;
        CardCatalog.SetInfo s = CardCatalog.set(set);
        if (c == null || s == null) return;
        long free = c.freeSpace();
        if (free >= 0 && free < MIN_FREE_BYTES) {
            diskFull = true;
            MasterballApi.LOGGER.warn("Official art: less than {} MB free, downloads paused", MIN_FREE_BYTES >> 20);
            return;
        }
        diskFull = false;
        c.touch(set);
        for (String leaf : s.cards().keySet()) plan(Kind.CARD, set, leaf, false);
        if (productsEnabled()) {
            plan(Kind.PACK, set, BOOSTER_PACK, false);
            for (String key : ArtSources.productKeys(set)) if (!BOOSTER_PACK.equals(key)) plan(Kind.PRODUCT, set, key, false);
        }
        ArtFetcher f = fetcher;
        if (f != null && f.setCounts(set)[0] == 0) setIdle(set);
    }

    // ------------------------------------------------------------------ disk state (any thread)

    /** File name of an image in its kind folder. */
    static String fileName(Kind kind, String set, String key) {
        return switch (kind) {
            case CARD -> key + ".png";
            case PACK -> {
                CardCatalog.SetInfo s = CardCatalog.set(set);
                yield "sealed_" + (s == null ? set : s.pack()) + ".png";
            }
            case PRODUCT -> key + ".png";
        };
    }

    /** Is the image on disk now (cached listing)? PACK: any key = the set's sealed pack art. */
    public static boolean has(Kind kind, String set, String key) {
        return cache().has(kind.folder, set, fileName(kind, set, key));
    }

    /** {width, height} of a downloaded PACK/PRODUCT image (from the index), or null. */
    @Nullable
    public static int[] imageSize(Kind kind, String set, String key) {
        return cache().dims(set, kind.folder + "/" + (kind == Kind.PACK ? BOOSTER_PACK : key));
    }

    /** Was this PACK/PRODUCT image made from a set logo (no product photo)? */
    public static boolean isLogo(Kind kind, String set, String key) {
        return cache().isLogo(set, kind == Kind.PACK ? BOOSTER_PACK : key);
    }

    public static SetStatus status(String set) {
        ArtCache c = cache();
        int total = ArtSources.cardCount(set);
        int have = c.count(Kind.CARD.folder, set);
        CardCatalog.SetInfo info = CardCatalog.set(set);
        if (info != null && have < total) for (String leaf : info.cards().keySet())
            if (!c.has(Kind.CARD.folder, set, leaf + ".png") && owned(Kind.CARD, set, leaf)) have++;
        have = Math.min(total, have);
        if (productsEnabled()) {
            Set<String> keys = ArtSources.productKeys(set);
            total += keys.size();
            for (String k : keys) if (has(BOOSTER_PACK.equals(k) ? Kind.PACK : Kind.PRODUCT, set, k) || c.isLogo(set, k)
                    || owned(BOOSTER_PACK.equals(k) ? Kind.PACK : Kind.PRODUCT, set, k)) have++;
        }
        ArtFetcher f = fetcher;
        int[] counts = f == null ? new int[2] : f.setCounts(set);
        return new SetStatus(Math.min(have, total), total, c.bytes(set), counts[0] > 0, counts[1] > 0, c.failedCount(set),
                total > 0 && have >= total);
    }

    /**
     * 1.2.0: the overall download state over every enabled set ({@code allSets}: nothing is enabled, so these are the
     * totals of every set, i.e. what "download everything" would fetch). Not cheap (one status per set): callers cache it.
     */
    public record Totals(int have, int total, long bytes, int queued, int running, int failed, int setsDone, int sets, boolean allSets) {}

    public static Totals totals() {
        boolean any = false;
        List<CardCatalog.SetInfo> all = CardCatalog.setsInDisplayOrder();
        if (enabled()) for (CardCatalog.SetInfo s : all) if (enabledFor(s.id())) { any = true; break; }
        ArtCache c = cache();
        int have = 0, total = 0, failed = 0, done = 0, sets = 0;
        long bytes = 0;
        for (CardCatalog.SetInfo s : all) {
            if (any && !enabledFor(s.id())) continue;
            SetStatus st = status(s.id());
            if (st.total() <= 0) continue;
            sets++;
            have += st.have();
            total += st.total();
            bytes += st.bytes();
            failed += st.failed();
            if (st.complete()) done++;
        }
        ArtFetcher f = fetcher;
        int[] q = f == null ? new int[2] : f.totalCounts();
        return new Totals(have, total, bytes, Math.max(0, q[0] - q[1]), q[1], failed, done, sets, !any);
    }

    /** 1.2.0: changes whenever the queue, the files on disk or the choice of sets changes (cheap; the art screen polls it). */
    public static long changeStamp() {
        ArtFetcher f = fetcher;
        long h = consent().ordinal() * 31L + (productsEnabled() ? 1 : 0);
        h = h * 31 + System.identityHashCode(chosenSets);
        h = h * 31 + cacheBytes();
        if (f != null) {
            int[] q = f.totalCounts();
            h = h * 31 + f.storedCount();
            h = h * 31 + f.failedCount();
            h = h * 31 + q[0];
            h = h * 31 + q[1];
        }
        return h;
    }

    public static boolean busy() {
        ArtFetcher f = fetcher;
        return f != null && f.busy();
    }

    /** 0..1 of the current batch. */
    public static float progress() {
        ArtFetcher f = fetcher;
        return f == null ? 0 : f.progress();
    }

    public static boolean offline() {
        ArtFetcher f = fetcher;
        return f != null && f.offline();
    }

    public static boolean diskFull() {
        return diskFull;
    }

    /** "Official art: Base Set 45/102" while downloading, "offline" / "disk full" when paused, empty otherwise. */
    public static Component overlayLine() {
        ArtFetcher f = fetcher;
        if (diskFull) return Component.translatable(K + "status.disk_full");
        if (f == null) return Component.empty();
        if (f.offline()) return Component.translatable(K + "status.offline");
        if (!f.busy()) return Component.empty();
        String set = f.currentSet();
        CardCatalog.SetInfo s = CardCatalog.set(set);
        if (s == null) {
            int[] b = f.batch();
            return Component.translatable(K + "overlay.batch", b[0], b[1]);
        }
        SetStatus st = status(set);
        return Component.translatable(K + "overlay", s.name(), st.have(), st.total());
    }

    public static long cacheBytes() {
        return cache().totalBytes();
    }

    /** Deletes a set's art (queued work for it is dropped). Render thread; the deletion runs on the art thread. */
    public static void deleteSet(String set) {
        ArtFetcher f = engine();
        f.cancel(set);
        planned.remove(set);
        f.submit(() -> {
            cache.deleteSet(set);
            cache.save();
            ProductArt.forget(set);
            Minecraft.getInstance().execute(OfficialArt::afterDelete);
        });
    }

    /** Deletes every downloaded image (only &lt;game&gt;/masterball/art). */
    public static void deleteAll() {
        ArtFetcher f = engine();
        f.cancel(null);
        planned.clear();
        f.submit(() -> {
            cache.deleteAll();
            ProductArt.forget(null);
            Minecraft.getInstance().execute(OfficialArt::afterDelete);
        });
    }

    private static void afterDelete() {
        ImageSources.refresh();
        CardTextures.releaseAll(Minecraft.getInstance());
        fireChanged();
    }

    /** Render-thread listeners told when official images were added or deleted (mods clear their "texture missing" caches). */
    private static final List<Runnable> changeListeners = new java.util.concurrent.CopyOnWriteArrayList<>();

    public static void addChangeListener(Runnable r) {
        if (r != null) changeListeners.add(r);
    }

    private static void fireChanged() {
        for (Runnable r : changeListeners) {
            try {
                r.run();
            } catch (RuntimeException e) {
                MasterballApi.LOGGER.warn("Official art change listener failed", e);
            }
        }
    }

    // ------------------------------------------------------------------ render thread

    /** End of client tick: registers a few new files (listing + texture release) and saves the index now and then. */
    public static void clientTick(Minecraft mc) {
        String[] a;
        int n = 0;
        boolean nonCard = false;
        while (n < REGISTER_PER_TICK && (a = added.poll()) != null) {
            n++;
            if (!Kind.CARD.folder.equals(a[0])) nonCard = true;
            ImageSources.noteAdded(a[0], a[1]);
            CardTextures.invalidate(ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "textures/" + a[0] + "/" + a[1]));
        }
        if (nonCard) fireChanged(); // pack / product files: callers drop cached "missing" answers
        retryExpired();
    }

    private static long nextRetryCheck;

    /**
     * art: images that failed for network reasons (offline, CDN outage, local write failure) are kept out for
     * SESSION_RETRY_MS; nothing on screen asks for them again (their generated face is loaded and memoized). Once a
     * minute, the sets with an expired entry are planned again, so the art recovers in the same session.
     */
    private static void retryExpired() {
        long now = System.currentTimeMillis();
        if (now < nextRetryCheck || sessionFailed.isEmpty()) return;
        nextRetryCheck = now + 60_000;
        ArtFetcher f = fetcher;
        if (f == null || !enabled() || f.offline()) return;
        Set<String> sets = new java.util.HashSet<>();
        sessionFailed.entrySet().removeIf(e -> {
            if (e.getValue() > now) return false;
            String[] p = e.getKey().split("/", 3); // kind/set/key
            if (p.length == 3) sets.add(p[1]);
            return true;
        });
        for (String set : sets) {
            if (!enabledFor(set)) continue;
            f.submit(() -> {
                planned.add(set);
                planSet(set);
            });
        }
    }

    /** art: per-set throttle of {@link #touchServed}. */
    private static final Map<String, Long> lastTouch = new ConcurrentHashMap<>();

    /**
     * art: an official image of the set was served or drawn: the set is in use, so the cap eviction keeps it this session
     * and its lastUsed moves (at most every 30 s per set). Any thread, O(1).
     */
    public static void touchServed(String set) {
        ArtCache c = cache;
        if (c == null || set == null) return;
        long now = System.currentTimeMillis();
        Long last = lastTouch.get(set);
        if (last != null && now - last < 30_000) return;
        lastTouch.put(set, now);
        c.touchIfKnown(set);
    }

    /** After a resource reload: listings are read again. */
    public static void onReload() {
        ArtCache c = cache;
        if (c != null) c.forgetListings();
    }

    // ------------------------------------------------------------------ the fetcher's handler (art threads)

    private static final class Handler implements ArtFetcher.Handler {
        @Override
        public boolean skip(ArtFetcher.Job job, URI url) {
            ArtCache c = cache;
            if (c != null && c.isDead(job.set, job.key, url.toString())) return true;
            String p = url.getPath().toLowerCase(Locale.ROOT);
            return p.endsWith(".webp") && !ArtDecoder.webpSupported();
        }

        @Override
        public boolean store(ArtFetcher.Job job, URI url, byte[] data) throws Exception {
            Kind kind = Kind.byFolder(job.kind);
            if (kind == null) return false;
            ArtFetcher.Format fmt = ArtFetcher.sniff(data);
            if (fmt == ArtFetcher.Format.UNKNOWN || fmt == ArtFetcher.Format.WEBP && !ArtDecoder.webpSupported()) return false;
            boolean logo = kind != Kind.CARD && ArtSources.isLogo(job.set, url);
            NativeImage img = ArtDecoder.decode(data, kind == Kind.CARD ? ArtDecoder.MIN_SIDE : 16);
            Map<NativeImage, Boolean> open = new IdentityHashMap<>();
            open.put(img, true);
            try {
                if (kind == Kind.CARD) {
                    NativeImage t = img;
                    if ("tcgplayer-cdn.tcgplayer.com".equalsIgnoreCase(url.getHost())) t = ArtDecoder.trim(img, 245);
                    open.put(t, true);
                    NativeImage s = ArtDecoder.fitHeight(t, MAX_HEIGHT);
                    open.put(s, true);
                    write(Kind.CARD, job.set, job.key + ".png", s);
                    return true;
                }
                List<Out> outs;
                PostProcessor p = post;
                if (p != null) {
                    try {
                        outs = p.process(kind, job.set, job.key, img, logo);
                    } catch (RuntimeException e) {
                        MasterballApi.LOGGER.warn("Official art post-processing failed for {}", job.id, e);
                        outs = null;
                    }
                    if (outs == null) outs = defaultOuts(kind, job.set, job.key, img, logo);
                } else {
                    outs = defaultOuts(kind, job.set, job.key, img, logo);
                }
                for (Out o : outs) if (o != null && o.image() != null) open.put(o.image(), true);
                cache.logo(job.set, job.key, logo);
                int[] dims = null;
                for (Out o : outs) {
                    if (o == null || o.image() == null) continue;
                    int slash = o.rel().indexOf('/');
                    if (slash <= 0) continue;
                    String set = o.rel().substring(0, slash), name = o.rel().substring(slash + 1);
                    if (!set.equals(job.set) || !name.endsWith(".png")) continue; // a post-processor may only write its own set
                    NativeImage s = ArtDecoder.fitHeight(o.image(), MAX_HEIGHT);
                    open.put(s, true);
                    write(kind, set, name, s);
                    if (dims == null) dims = new int[]{s.getWidth(), s.getHeight()};
                }
                if (dims != null) cache.dims(job.set, kind.folder + "/" + job.key, dims[0], dims[1]);
                return true; // a logo with nothing written is still resolved (cache.logo), so it is not fetched again
            } finally {
                for (NativeImage i : open.keySet()) {
                    try {
                        i.close();
                    } catch (Exception ignored) {}
                }
            }
        }

        /** Without a post-processor: packs use the photo as both wrappers (a logo is not stretched); products as they are. */
        private static List<Out> defaultOuts(Kind kind, String set, String key, NativeImage img, boolean logo) {
            if (kind == Kind.PRODUCT) return List.of(new Out(set + "/" + key + ".png", img));
            if (logo) return List.of();
            CardCatalog.SetInfo s = CardCatalog.set(set);
            String pack = s == null ? set : s.pack();
            return List.of(new Out(set + "/sealed_" + pack + ".png", img), new Out(set + "/riped_" + pack + ".png", img));
        }

        private static void write(Kind kind, String set, String name, NativeImage img) throws ArtFetcher.LocalFailure {
            ArtCache c = cache;
            try {
                c.write(kind.folder, set, name, img::writeToFile);
            } catch (IOException e) {
                // art: a local failure (disk full, file locked by an antivirus, permissions), not a bad image: the URL
                // stays usable and nothing persistent is recorded (ArtFetcher pauses and ends the job as temporary)
                long free = c.freeSpace();
                if (free >= 0 && free < MIN_FREE_BYTES) diskFull = true;
                if (!writeFailureLogged) {
                    writeFailureLogged = true;
                    MasterballApi.LOGGER.warn("Official art: could not write {}/{}/{} in {} ({}); downloads paused for {} s",
                            kind.folder, set, name, c.root(), e.toString(), ArtFetcher.LOCAL_PAUSE_MS / 1000);
                }
                throw new ArtFetcher.LocalFailure(kind.folder + "/" + set + "/" + name, e);
            }
            writeFailureLogged = false;
            downloadedNow.add(set);
            String rel = set + "/" + name;
            // art: the image pack's listing learns about the file now (concurrent sets), so a renderer that sees it on
            // disk never binds a texture the pack cannot serve yet; clientTick still releases the old texture
            ImageSources.noteAdded(kind.folder, rel, false);
            added.add(new String[]{kind.folder, rel});
        }

        @Override
        public void dead(ArtFetcher.Job job, URI url) {
            ArtCache c = cache;
            if (c != null) c.dead(job.set, job.key, url.toString());
        }

        @Override
        public void done(ArtFetcher.Job job, boolean ok, boolean temporary) {
            ArtCache c = cache;
            if (c == null) return;
            if (!ok) {
                long now = System.currentTimeMillis();
                if (temporary) sessionFailed.put(job.id, now + SESSION_RETRY_MS);
                else c.failed(job.set, job.key, now + FAILED_RETRY_MS);
            }
            c.saveSoon();
            ArtFetcher f = fetcher;
            if (f != null && f.setCounts(job.set)[0] == 0) setIdle(job.set);
        }
    }

    /** Art thread: nothing left queued for the set: completion flag, cap, toast. */
    private static void setIdle(String set) {
        ArtCache c = cache;
        if (c == null) return;
        SetStatus st = status(set);
        c.complete(set, st.complete());
        List<String> evicted = c.evict(capBytes());
        if (!evicted.isEmpty()) {
            MasterballApi.LOGGER.info("Official art cache over {} MB: removed {}", capBytes() >> 20, evicted);
            // art: listings and "exists" answers are rebuilt, and mods drop their cached "texture exists" answers
            Minecraft.getInstance().execute(() -> {
                ImageSources.refresh();
                fireChanged();
            });
        }
        c.save();
        if (st.complete() && downloadedNow.contains(set) && toasted.add(set)) {
            CardCatalog.SetInfo s = CardCatalog.set(set);
            String name = s == null ? set : s.name();
            Minecraft mc = Minecraft.getInstance();
            mc.execute(() -> SystemToast.addOrUpdate(mc.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                    Component.translatable(K + "toast.title"), Component.translatable(K + "toast.set", name)));
        }
    }

    /** Selftests / debug: the sets planned this session. */
    public static Set<String> plannedSets() {
        return Collections.unmodifiableSet(planned);
    }
}
