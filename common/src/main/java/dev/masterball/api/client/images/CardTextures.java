package dev.masterball.api.client.images;

import dev.masterball.api.card.CardInfo;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;

/**
 * Card and pack textures on the client:
 * <ul>
 *   <li>{@link #orBack}: the image if it exists, otherwise the card back (or the generic pack) from the jar;</li>
 *   <li>memory limit: there are more than 12,500 images and the game never frees a loaded texture. Every time an
 *       API image is used it is recorded (mixin on TextureManager.getTexture) and, if more than {@link #MAX_LOADED}
 *       are loaded or they take more than {@link #MAX_BYTES} of video memory (estimated from each image's size), at the
 *       end of the tick the ones unused the longest are unloaded (they reload on their own if needed again). Anything
 *       drawn in the last 2 s is never unloaded, so a visible grid of any size stays loaded.</li>
 * </ul>
 * 1.4.0: the byte budget (official images are ~6.5 times bigger than the generated original faces, so 384 of them held
 * ~288 MB of VRAM), and a resource reload now frees the textures instead of only forgetting them ({@link #releaseAll}).
 */
public final class CardTextures {
    public static final int MAX_LOADED = 384;
    /** Estimated VRAM budget for card / pack textures (RGBA, no mipmaps): ~128 official images; original faces hit MAX_LOADED first. */
    public static final long MAX_BYTES = 96L * 1024 * 1024;
    /** Estimate for a texture whose size is unknown (e.g. served by another resource pack): a downscaled official card. */
    static final int DEFAULT_BYTES = 367 * ImageResourcePack.MAX_HEIGHT * 4;
    public static final ResourceLocation CARD_BACK = ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "textures/misc/card_back.png");
    public static final ResourceLocation PACK_BACK = ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "textures/misc/pack_back.png");

    private static final Map<ResourceLocation, Boolean> EXISTS = new ConcurrentHashMap<>();
    /** id -> last use, in access order (render thread only). */
    private static final LinkedHashMap<ResourceLocation, Long> LOADED = new LinkedHashMap<>(512, 0.75f, true);
    /** id -> estimated texture bytes (width x height x 4), noted by the image pack when it serves the PNG (any thread). */
    private static final Map<ResourceLocation, Integer> SIZES = new ConcurrentHashMap<>();
    private static long tick;
    /** Estimated bytes of everything in LOADED; recomputed at the end of a tick when {@link #bytesDirty}. */
    private static long loadedBytes;
    private static volatile boolean bytesDirty;
    /** Every card face id the TextureManager was asked for (render thread; ids only, at most one per card). */
    private static final java.util.Set<ResourceLocation> SEEN_FACES = new java.util.HashSet<>();

    private CardTextures() {}

    public static boolean exists(ResourceLocation tex) {
        return EXISTS.computeIfAbsent(tex, t -> {
            String[] k = ImageResourcePack.split(t);
            if (k == null) return false;
            // 2.2.0: generated pack pictures (basic Energy sets; TCG Pocket sets without a photo) always exist
            if ("packs".equals(k[0])) {
                int gen = ImageResourcePack.generatedKind(k[1]);
                if (gen != ImageResourcePack.GEN_NONE) {
                    if (gen == ImageResourcePack.GEN_POCKET) ImageResourcePack.requestOfficial(k[0], k[1]);
                    return true;
                }
            }
            // original art mode: every catalog card has a generated face; the official back is not used
            if (!dev.masterball.api.client.art.CardArt.serves(k[0]))
                return "cards".equals(k[0]) && dev.masterball.api.client.art.OriginalArt.known(k[1]);
            if (ImageSources.has(k[0], k[1])) return true;
            // art: missing on disk. Queue the official art (no-op without consent); packs / products are drawn with their
            // fallback meanwhile, and in official mode a card shows its generated face instead of the card back
            ImageResourcePack.requestOfficial(k[0], k[1]);
            return "cards".equals(k[0]) && dev.masterball.api.client.art.OriginalArt.known(k[1]);
        });
    }

    /**
     * art: a downloaded official image arrived for this texture id (OfficialArt, render thread): forget "exists", the
     * memoized face and the loaded texture, so the next draw reads the new file. Elsewhere it is re-posted to the render thread.
     */
    public static void invalidate(ResourceLocation id) {
        Minecraft client = Minecraft.getInstance();
        if (client == null) return;
        if (!client.isSameThread()) {
            client.execute(() -> invalidate(id));
            return;
        }
        EXISTS.remove(id);
        dev.masterball.api.client.art.CardArt.clearFaceCache();
        if (LOADED.remove(id) != null) bytesDirty = true;
        SEEN_FACES.remove(id);
        client.getTextureManager().release(id);
        released(id);
    }

    public static ResourceLocation orBack(ResourceLocation tex, boolean pack) {
        return exists(tex) ? tex : pack ? PACK_BACK : CARD_BACK;
    }

    /**
     * 1.5.0: {@code tex} if it is loaded or may be loaded this frame, otherwise {@code placeholder} (at most
     * {@link TextureUploadThrottle#PER_FRAME} new texture loads per frame, FIFO). Render thread; elsewhere returns tex.
     */
    public static ResourceLocation throttled(ResourceLocation tex, ResourceLocation placeholder) {
        return TextureUploadThrottle.orPlaceholder(tex, placeholder);
    }

    /** After a download or reload: check again which images exist. */
    public static void clearExistsCache() {
        EXISTS.clear();
        dev.masterball.api.client.art.CardArt.clearFaceCache(); // derived from EXISTS
    }

    /**
     * Is this an id the LRU tracks? Same answer as {@code ImageResourcePack.split(id) != null && !id.equals(CARD_BACK)},
     * without allocating (the mixin calls touch for every masterball texture bind).
     */
    public static boolean tracked(ResourceLocation id) {
        if (!CardInfo.NS.equals(id.getNamespace())) return false;
        String p = id.getPath();
        return (p.startsWith("textures/cards/") || p.startsWith("textures/packs/") || p.startsWith("textures/products/")) && p.endsWith(".png");
    }

    /** Called when a texture is used (TextureManagerMixin). */
    public static void touch(ResourceLocation id) {
        // the card back is drawn all the time; it is not tracked(), so it is never unloaded
        if (!tracked(id) || !Minecraft.getInstance().isSameThread()) return;
        if (LOADED.put(id, tick) == null) {
            bytesDirty = true;
            // every card face in LOADED is also in SEEN_FACES (both are only emptied together, or SEEN_FACES never)
            if (id.getPath().startsWith("textures/cards/")) SEEN_FACES.add(id);
        }
    }

    /** The image pack served a PNG for this texture id: remember its estimated texture size (header only, no decoding). */
    static void noteSize(ResourceLocation id, byte[] png) {
        if (png.length < 24 || png[1] != 'P' || png[2] != 'N' || png[3] != 'G') return;
        long w = ((png[16] & 0xFFL) << 24) | ((png[17] & 0xFF) << 16) | ((png[18] & 0xFF) << 8) | (png[19] & 0xFF);
        long h = ((png[20] & 0xFFL) << 24) | ((png[21] & 0xFF) << 16) | ((png[22] & 0xFF) << 8) | (png[23] & 0xFF);
        long bytes = w * h * 4;
        if (bytes <= 0 || bytes > Integer.MAX_VALUE) return;
        SIZES.put(id, (int) bytes);
        bytesDirty = true;
    }

    /** Estimated bytes of a texture id (the budget and selftests). */
    public static int bytesOf(ResourceLocation id) {
        return SIZES.getOrDefault(id, DEFAULT_BYTES);
    }

    private static void released(ResourceLocation id) {
        SIZES.remove(id);
        bytesDirty = true;
    }

    /** End of client tick: frees the least used ones if there are too many or they take too much memory. */
    public static void endTick(Minecraft client) {
        tick++;
        if (bytesDirty) {
            bytesDirty = false;
            long b = 0;
            for (ResourceLocation id : LOADED.keySet()) b += bytesOf(id);
            loadedBytes = b;
        }
        if (LOADED.size() <= MAX_LOADED && loadedBytes <= MAX_BYTES) return;
        List<ResourceLocation> drop = new ArrayList<>();
        int n = LOADED.size();
        long bytes = loadedBytes;
        Iterator<Map.Entry<ResourceLocation, Long>> it = LOADED.entrySet().iterator();
        while (it.hasNext() && (n > MAX_LOADED * 3 / 4 || bytes > MAX_BYTES * 3 / 4)) {
            Map.Entry<ResourceLocation, Long> e = it.next();
            if (tick - e.getValue() < 40) break; // used less than 2 s ago: leave it
            drop.add(e.getKey());
            n--;
            bytes -= bytesOf(e.getKey());
        }
        for (ResourceLocation id : drop) {
            LOADED.remove(id);
            client.getTextureManager().release(id);
            released(id);
        }
    }

    /**
     * Card art mode changed: frees every loaded card face and the card back, so the next draw reads them again
     * from the image pack (which now serves the other art). Render thread only.
     */
    public static void unloadCardFaces(Minecraft client) {
        // SEEN_FACES covers every face the TextureManager was asked for since the last full release
        List<ResourceLocation> drop = new ArrayList<>(SEEN_FACES);
        for (ResourceLocation id : LOADED.keySet()) {
            String[] k = ImageResourcePack.split(id);
            if (k != null && "cards".equals(k[0])) drop.add(id);
        }
        SEEN_FACES.clear();
        for (ResourceLocation id : drop) {
            LOADED.remove(id);
            client.getTextureManager().release(id);
            released(id);
        }
        client.getTextureManager().release(CARD_BACK);
    }

    /**
     * Resource reload (1.4.0): frees every card / pack texture this class knows about (LOADED and SEEN_FACES; never the
     * card back), so the vanilla reload does not decode them all again and none stays in VRAM out of the LRU's reach.
     * They load again on their next draw, exactly as after an LRU eviction. Render thread (re-posted there otherwise).
     */
    public static void releaseAll(Minecraft client) {
        if (!client.isSameThread()) {
            client.execute(() -> releaseAll(client));
            return;
        }
        java.util.Set<ResourceLocation> drop = new java.util.HashSet<>(LOADED.keySet());
        drop.addAll(SEEN_FACES);
        drop.remove(CARD_BACK);
        LOADED.clear();
        SEEN_FACES.clear();
        for (ResourceLocation id : drop) {
            client.getTextureManager().release(id);
            released(id);
        }
    }

    /** Forgets the LRU without freeing anything (the pre-1.4.0 reload behaviour; kept for API compatibility). */
    public static void forgetLoaded() {
        LOADED.clear();
        bytesDirty = true;
    }

    /** Tracked loaded textures (selftests). */
    public static int loadedCount() {
        return LOADED.size();
    }

    /** Seen card faces (selftests). */
    public static int seenFaceCount() {
        return SEEN_FACES.size();
    }
}
