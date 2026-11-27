package dev.masterball.api;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.fabricmc.loader.api.FabricLoader;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/**
 * config/masterball-api.json
 * <ul>
 *   <li>manifestUrl: address of the image manifest (JSON listing the zips to download, see tools/build_image_bundles.py).
 *       Empty = use {@link #DEFAULT_MANIFEST_URL}.</li>
 *   <li>officialArtPrompt: answer to "download the official card art?" (asked on the first title screen):
 *       "ask" (default, ask again), "yes" (agreed: an interrupted download resumes on the next launch) or "no".</li>
 *   <li>autoDownload: ignored since 0.2.1 (the art is only downloaded after the player agrees); kept so old files load.</li>
 *   <li>imageFolder: folder with images already downloaded by hand (cards/&lt;set&gt;/&lt;leaf&gt;.png and packs/&lt;set&gt;/...).
 *       Empty = look for "masterball/images" and "PNGS POKEMOMN" inside the game folder. The downloaded art
 *       (resourcepacks/PKMNTCGART) is always read first.</li>
 *   <li>useScalperResourcePacks: if an image is missing, look for it in the CobbleTCG_ResourcePack*.zip files in the resourcepacks folder.</li>
 *   <li>showCardsInCreativeAndRecipeViewers: show the 12,500+ cards in the creative menu ("Cards" tab and search)
 *       and in recipe viewers (REI, JEI, EMI). Default false: that many cards make the game stutter,
 *       so they are hidden and can only be obtained by playing or via command. Packs are always shown.</li>
 *   <li>cardArt: "original" (default) or "official" card faces and back on this client (see client.art.CardArt).</li>
 * </ul>
 */
public final class ApiConfig {
    /** Latest GitHub release with manifest.json and the zips (relative bundle urls resolve to the same release). */
    public static final String DEFAULT_MANIFEST_URL = "https://github.com/T4V00/pkmn-tcg-art/releases/latest/download/manifest.json";

    public String manifestUrl = "";
    /** "ask" | "yes" | "no" (client.images.ImageDownloader). Old configs without it get "ask". */
    public String officialArtPrompt = "ask";
    /** Ignored since 0.2.1: nothing is downloaded without the player's consent. */
    public boolean autoDownload = true;
    public String imageFolder = "";
    public boolean useScalperResourcePacks = true;
    public boolean showCardsInCreativeAndRecipeViewers = false;
    /**
     * Card art on this client: "original" (default, procedural original faces and the jar's card back) or "official"
     * (the downloaded art in resourcepacks/PKMNTCGART or the image folder, and the official back if present).
     * Set to "official" when the official art download finishes.
     * Changed in game from MasterBall Traders Co.'s options screen (client.art.CardArt).
     */
    public String cardArt = "original";

    public static ApiConfig INSTANCE = new ApiConfig();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static Path file() {
        return FabricLoader.getInstance().getConfigDir().resolve("masterball-api.json");
    }

    public static void load() {
        Path f = file();
        try {
            if (Files.exists(f)) INSTANCE = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), ApiConfig.class);
            if (INSTANCE == null) INSTANCE = new ApiConfig();
            Files.writeString(f, GSON.toJson(INSTANCE), StandardCharsets.UTF_8); // adds new options with their default value
        } catch (Exception e) {
            MasterballApi.LOGGER.warn("config/masterball-api.json is invalid, using default values", e);
            INSTANCE = new ApiConfig();
        }
    }

    /** Writes the current values (e.g. after the card art option changes in game). */
    public static void save() {
        try {
            Files.writeString(file(), GSON.toJson(INSTANCE), StandardCharsets.UTF_8);
        } catch (Exception e) {
            MasterballApi.LOGGER.warn("Could not save config/masterball-api.json", e);
        }
    }

    /** true = cards do not appear in the creative menu or in REI/JEI/EMI (default option). */
    public static boolean cardsHidden() {
        return INSTANCE == null || !INSTANCE.showCardsInCreativeAndRecipeViewers;
    }

    public String manifest() {
        return manifestUrl == null || manifestUrl.isBlank() ? DEFAULT_MANIFEST_URL : manifestUrl.trim();
    }
}
