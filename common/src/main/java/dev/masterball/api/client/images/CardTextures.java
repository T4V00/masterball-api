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
 *       are loaded, at the end of the tick the ones unused the longest are unloaded (they reload on their own if
 *       needed again).</li>
 * </ul>
 */
public final class CardTextures {
    public static final int MAX_LOADED = 384;
    public static final ResourceLocation CARD_BACK = ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "textures/misc/card_back.png");
    public static final ResourceLocation PACK_BACK = ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "textures/misc/pack_back.png");

    private static final Map<ResourceLocation, Boolean> EXISTS = new ConcurrentHashMap<>();
    /** id -> last use, in access order (render thread only). */
    private static final LinkedHashMap<ResourceLocation, Long> LOADED = new LinkedHashMap<>(512, 0.75f, true);
    private static long tick;
    /** Every card face id the TextureManager was asked for (render thread; ids only, at most one per card). */
    private static final java.util.Set<ResourceLocation> SEEN_FACES = new java.util.HashSet<>();

    private CardTextures() {}

    public static boolean exists(ResourceLocation tex) {
        return EXISTS.computeIfAbsent(tex, t -> {
            String[] k = ImageResourcePack.split(t);
            if (k == null) return false;
            // original art mode: every catalog card has a generated face; the official back is not used
            if (!dev.masterball.api.client.art.CardArt.serves(k[0]))
                return "cards".equals(k[0]) && dev.masterball.api.client.art.OriginalArt.known(k[1]);
            return ImageSources.has(k[0], k[1]);
        });
    }

    public static ResourceLocation orBack(ResourceLocation tex, boolean pack) {
        return exists(tex) ? tex : pack ? PACK_BACK : CARD_BACK;
    }

    /** After a download or reload: check again which images exist. */
    public static void clearExistsCache() {
        EXISTS.clear();
    }

    /** Called when a texture is used (TextureManagerMixin). */
    public static void touch(ResourceLocation id) {
        // the card back is drawn all the time; keep it out of the LRU so it is never unloaded
        if (id.equals(CARD_BACK) || ImageResourcePack.split(id) == null || !Minecraft.getInstance().isSameThread()) return;
        LOADED.put(id, tick);
        if (id.getPath().startsWith("textures/cards/")) SEEN_FACES.add(id);
    }

    /** End of client tick: frees the least used ones if there are too many. */
    public static void endTick(Minecraft client) {
        tick++;
        if (LOADED.size() <= MAX_LOADED) return;
        List<ResourceLocation> drop = new ArrayList<>();
        Iterator<Map.Entry<ResourceLocation, Long>> it = LOADED.entrySet().iterator();
        while (it.hasNext() && LOADED.size() - drop.size() > MAX_LOADED * 3 / 4) {
            Map.Entry<ResourceLocation, Long> e = it.next();
            if (tick - e.getValue() < 40) break; // used less than 2 s ago: leave it
            drop.add(e.getKey());
        }
        for (ResourceLocation id : drop) {
            LOADED.remove(id);
            client.getTextureManager().release(id);
        }
    }

    /**
     * Card art mode changed: frees every loaded card face and the card back, so the next draw reads them again
     * from the image pack (which now serves the other art). Render thread only.
     */
    public static void unloadCardFaces(Minecraft client) {
        // SEEN_FACES also covers faces loaded before a resource reload (which empties LOADED but keeps the textures)
        List<ResourceLocation> drop = new ArrayList<>(SEEN_FACES);
        for (ResourceLocation id : LOADED.keySet()) {
            String[] k = ImageResourcePack.split(id);
            if (k != null && "cards".equals(k[0])) drop.add(id);
        }
        SEEN_FACES.clear();
        for (ResourceLocation id : drop) {
            LOADED.remove(id);
            client.getTextureManager().release(id);
        }
        client.getTextureManager().release(CARD_BACK);
    }

    public static void forgetLoaded() {
        LOADED.clear();
    }
}
