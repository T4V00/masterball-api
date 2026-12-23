package dev.masterball.api.client.images;

import dev.masterball.api.MasterballApi;
import dev.masterball.api.card.ArtSources;
import dev.masterball.api.card.CardInfo;
import java.io.InputStream;
import java.net.URI;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

/**
 * art: 2.0 official sealed-product images (art_contract.md 3.5, row PACKS). A product photo (or logo) downloaded by
 * {@link OfficialArt} lives at &lt;game&gt;/masterball/art/products/&lt;set&gt;/&lt;key&gt;.png and is served by the image pack as
 * {@code masterball:textures/products/<set>/<key>.png}. key = catalog product key (etb, tin, booster_box...).
 * Renderers call {@link #ifPresent} every frame: it is O(1) and, when the player opted in and the image is not on disk
 * yet, queues it (throttled) and returns null so the caller keeps its generated model.
 */
public final class ProductArt {
    /** art: file listing the product keys of a set whose image is a logo (written by PackArt on the worker thread). */
    static final String LOGO_FILE = ".logos";
    private static final float DEFAULT_ASPECT = 0.75f;
    private static final long REQUEST_EVERY_MS = 20_000L;
    private static final Map<String, ResourceLocation> TEX = new ConcurrentHashMap<>();
    private static final Map<String, Float> ASPECT = new ConcurrentHashMap<>();
    private static final Map<String, Long> REQUESTED = new ConcurrentHashMap<>();
    /** art: set -> product keys stored as logos (loaded lazily from LOGO_FILE). */
    private static final Map<String, Set<String>> LOGOS = new ConcurrentHashMap<>();
    /** art: "set/key" -> every data-file entry of the product is a logo (memo; the data file never changes at runtime). */
    private static final Map<String, Boolean> DATA_LOGO = new ConcurrentHashMap<>();

    private ProductArt() {}

    /** art: masterball:textures/products/&lt;set&gt;/&lt;key&gt;.png (memoized). */
    public static ResourceLocation texture(String set, String key) {
        return TEX.computeIfAbsent(set + "/" + key, k -> ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "textures/products/" + k + ".png"));
    }

    /**
     * art: the product texture if the player opted in for the set and the image is on disk now; otherwise null (and the
     * image is queued for download when art is enabled for the set). Any thread, never blocks.
     */
    @Nullable
    public static ResourceLocation ifPresent(String set, String key) {
        if (set == null || key == null || set.isEmpty() || key.isEmpty()) return null;
        try {
            if (!OfficialArt.enabledFor(set)) return null;
            // art: on disk AND already in the image pack's listing (the texture can be served), never a missing texture
            if (OfficialArt.has(OfficialArt.Kind.PRODUCT, set, key) && ImageSources.findFile("products", set + "/" + key + ".png") != null) {
                OfficialArt.touchServed(set); // art: a set on screen is never evicted by the cache cap
                return texture(set, key);
            }
            long now = System.currentTimeMillis();
            String k = set + "/" + key;
            Long last = REQUESTED.get(k);
            if (last == null || now - last >= REQUEST_EVERY_MS) {
                REQUESTED.put(k, now);
                OfficialArt.request(OfficialArt.Kind.PRODUCT, set, key);
            }
        } catch (Throwable t) {
            MasterballApi.LOGGER.debug("[art] product lookup failed for {}/{}: {}", set, key, t.toString());
        }
        return null;
    }

    /** art: width / height of the stored image (PNG header, cached); 0.75 when unknown. */
    public static float aspect(String set, String key) {
        String k = set + "/" + key;
        Float a = ASPECT.get(k);
        if (a != null) return a;
        Path p = file(set, key);
        try (InputStream in = Files.newInputStream(p)) {
            byte[] h = in.readNBytes(24);
            if (h.length == 24 && h[1] == 'P' && h[2] == 'N' && h[3] == 'G') {
                long w = ((h[16] & 0xFFL) << 24) | ((h[17] & 0xFF) << 16) | ((h[18] & 0xFF) << 8) | (h[19] & 0xFF);
                long hh = ((h[20] & 0xFFL) << 24) | ((h[21] & 0xFF) << 16) | ((h[22] & 0xFF) << 8) | (h[23] & 0xFF);
                if (w > 0 && hh > 0) {
                    float v = (float) w / hh;
                    ASPECT.put(k, v);
                    return v;
                }
            }
        } catch (Exception ignored) {} // not on disk (yet)
        return DEFAULT_ASPECT;
    }

    /**
     * art: is the stored image of this product a set logo (no product photo exists)? Logos are drawn as a sticker, never
     * stretched over a whole face. Known from what PackArt stored; before that, from the data file (logo-only list).
     */
    public static boolean isLogo(String set, String key) {
        if (logos(set).contains(key)) return true;
        return DATA_LOGO.computeIfAbsent(set + "/" + key, k -> {
            try {
                List<URI> urls = ArtSources.product(set, key);
                if (urls.isEmpty()) return false;
                for (URI u : urls) if (!ArtSources.isLogo(set, u)) return false;
                return true;
            } catch (Throwable t) {
                return false;
            }
        });
    }

    /** art: the player deleted art (one set, or all with null): forget cached sizes and logo flags. */
    public static void forget(@Nullable String set) {
        if (set == null) {
            ASPECT.clear();
            LOGOS.clear();
            REQUESTED.clear();
            return;
        }
        ASPECT.keySet().removeIf(k -> k.startsWith(set + "/"));
        REQUESTED.keySet().removeIf(k -> k.startsWith(set + "/"));
        LOGOS.remove(set);
    }

    /** art: called by PackArt (worker thread) when it stores a product image: remembers whether it is a logo. */
    static void markLogo(String set, String key, boolean logo) {
        Set<String> s = logos(set);
        boolean changed = logo ? s.add(key) : s.remove(key);
        ASPECT.remove(set + "/" + key);
        if (!changed) return;
        try {
            Path f = OfficialArt.cacheDir().resolve("products").resolve(set).resolve(LOGO_FILE);
            Files.createDirectories(f.getParent());
            Files.writeString(f, String.join("\n", s), StandardCharsets.UTF_8);
        } catch (Exception e) {
            MasterballApi.LOGGER.debug("[art] could not save the logo list of {}: {}", set, e.toString());
        }
    }

    private static Set<String> logos(String set) {
        return LOGOS.computeIfAbsent(set, s -> {
            Set<String> out = ConcurrentHashMap.newKeySet();
            try {
                Path f = OfficialArt.cacheDir().resolve("products").resolve(s).resolve(LOGO_FILE);
                if (Files.isRegularFile(f))
                    for (String line : Files.readAllLines(f, StandardCharsets.UTF_8)) if (!line.isBlank()) out.add(line.trim());
            } catch (Exception ignored) {}
            return out;
        });
    }

    private static Path file(String set, String key) {
        return OfficialArt.cacheDir().resolve("products").resolve(set).resolve(key + ".png");
    }
}
