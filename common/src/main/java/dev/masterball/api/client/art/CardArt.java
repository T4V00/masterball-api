package dev.masterball.api.client.art;

import dev.masterball.api.ApiConfig;
import dev.masterball.api.card.CardInfo;
import dev.masterball.api.client.images.CardTextures;
import dev.masterball.api.client.images.ImageResourcePack;
import dev.masterball.api.client.images.ImageSources;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;

/**
 * Which card art is shown on this client (config/masterball-api.json, "cardArt"):
 * <ul>
 *   <li>{@link Mode#ORIGINAL} (default): procedural original faces ({@link OriginalArt}) and the jar's own card back;</li>
 *   <li>{@link Mode#OFFICIAL}: the images from the player's folder / download (ImageSources) and, if present,
 *       the official back from &lt;image folder&gt;/back of cards/card_back.png.</li>
 * </ul>
 * The texture ids are the same in both modes ({@link #texture}, {@link #back}): the image pack decides what to serve
 * for them ({@link #serves}), so every renderer (items, display cases, screens of other mods) follows the mode without
 * changes. Switching the mode frees the loaded card textures so they are read again.
 */
public final class CardArt {
    public enum Mode {
        ORIGINAL("original"), OFFICIAL("official");

        public final String key;

        Mode(String key) { this.key = key; }

        public static Mode byKey(String key) {
            return "official".equalsIgnoreCase(key) ? OFFICIAL : ORIGINAL;
        }
    }

    private static final List<Runnable> LISTENERS = new CopyOnWriteArrayList<>();

    private CardArt() {}

    public static Mode mode() {
        return ApiConfig.INSTANCE == null ? Mode.ORIGINAL : Mode.byKey(ApiConfig.INSTANCE.cardArt);
    }

    public static boolean original() {
        return mode() == Mode.ORIGINAL;
    }

    /** Texture of a card's face in the current mode (the one function every card drawer should use). */
    public static ResourceLocation texture(ResourceLocation cardId) {
        return CardInfo.texture(cardId);
    }

    /**
     * faceOrBack per card id (1.4.0: every card item draw asks for it). It only depends on CardTextures.exists, so it is
     * cleared together with that cache ({@link CardTextures#clearExistsCache}: reloads, downloads, art mode changes). The
     * generation counter drops an answer computed while a clear was running.
     */
    private static final java.util.concurrent.ConcurrentHashMap<ResourceLocation, ResourceLocation> FACE = new java.util.concurrent.ConcurrentHashMap<>();
    private static final java.util.concurrent.atomic.AtomicInteger FACE_GEN = new java.util.concurrent.atomic.AtomicInteger();

    /** Face texture, or the card back if there is no picture for it in the current mode. */
    public static ResourceLocation faceOrBack(ResourceLocation cardId) {
        ResourceLocation r = FACE.get(cardId);
        if (r != null) return r;
        int gen = FACE_GEN.get();
        r = faceOrBackUncached(cardId);
        if (FACE.size() < 65536 && FACE.putIfAbsent(cardId, r) == null && FACE_GEN.get() != gen) FACE.remove(cardId, r);
        return r;
    }

    /** {@link #faceOrBack} without the memo (selftests compare the two). */
    public static ResourceLocation faceOrBackUncached(ResourceLocation cardId) {
        return CardTextures.orBack(texture(cardId), false);
    }

    /** Called by {@link CardTextures#clearExistsCache}. */
    public static void clearFaceCache() {
        FACE_GEN.incrementAndGet();
        FACE.clear();
    }

    /** Memoized faceOrBack answers (selftests). */
    public static int faceCacheSize() {
        return FACE.size();
    }

    /** Card back in the current mode (jar back in original mode; official back in official mode when present). */
    public static ResourceLocation back() {
        return CardTextures.CARD_BACK;
    }

    /**
     * Does the player have the official card back (resourcepacks/PKMNTCGART/assets/masterball/textures/misc/card_back.png
     * from the download, or &lt;image folder&gt;/back of cards/card_back.png)?
     */
    public static boolean officialBackPresent() {
        return ImageSources.has(ImageResourcePack.BACK_FOLDER, ImageResourcePack.BACK_FILE);
    }

    /**
     * Should the image pack serve the player's official file for this kind ("cards", "packs" or the back folder)?
     * In original mode card faces are generated instead and the official back is not used; packs never change.
     */
    public static boolean serves(String kind) {
        if (!original()) return true;
        return !"cards".equals(kind) && !ImageResourcePack.BACK_FOLDER.equals(kind);
    }

    /** Called (on the render thread) after the mode changes: e.g. to clear "does this texture exist" caches. */
    public static void addListener(Runnable r) {
        LISTENERS.add(r);
    }

    /** Changes and saves the mode, then makes every card texture reload with the new art. Render thread only. */
    public static void setMode(Mode m) {
        if (m == mode()) return;
        ApiConfig.INSTANCE.cardArt = m.key;
        ApiConfig.save();
        refresh();
    }

    /** Forgets every cached card picture (used after a mode change). */
    public static void refresh() {
        OriginalArt.clearCache();
        CardTextures.clearExistsCache();
        Minecraft client = Minecraft.getInstance();
        if (client != null) CardTextures.unloadCardFaces(client);
        dev.masterball.api.client.images.ImagePrewarmer.startOriginal(); // original mode: fill the faces' disk cache
        for (Runnable r : LISTENERS) {
            try {
                r.run();
            } catch (Exception e) {
                dev.masterball.api.MasterballApi.LOGGER.warn("Card art listener failed", e);
            }
        }
    }
}
