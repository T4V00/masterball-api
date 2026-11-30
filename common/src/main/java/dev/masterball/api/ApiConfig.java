package dev.masterball.api;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import dev.masterball.api.platform.Platform;

import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;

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
 *       so they are hidden and can only be obtained by playing or via command.</li>
 *   <li>showPacksInCreativeAndRecipeViewers (0.4.0): show the booster packs (the API packs and the packs other mods
 *       register in item.PackVisibility) in the creative menu and in recipe viewers. Default false: packs are hidden
 *       and are obtained by playing or via command (they still work).</li>
 *   <li>cardArt: "original" (default) or "official" card faces and back on this client (see client.art.CardArt).</li>
 *   <li>registryAudit (0.4.0): run the read-only registry consistency check (diag.RegistryAudit) once on server start
 *       and once on the client after loading, logging registries with empty / duplicate raw ids. Default true.</li>
 * </ul>
 * {@code _help} (0.4.0) explains each option inside the file; it is rewritten on every load.
 */
public final class ApiConfig {
    /** Latest GitHub release with manifest.json and the zips (relative bundle urls resolve to the same release). */
    public static final String DEFAULT_MANIFEST_URL = "https://github.com/T4V00/pkmn-tcg-art/releases/latest/download/manifest.json";

    public Map<String, String> _help = new LinkedHashMap<>();
    public String manifestUrl = "";
    /** "ask" | "yes" | "no" (client.images.ImageDownloader). Old configs without it get "ask". */
    public String officialArtPrompt = "ask";
    /** Ignored since 0.2.1: nothing is downloaded without the player's consent. */
    public boolean autoDownload = true;
    public String imageFolder = "";
    public boolean useScalperResourcePacks = true;
    public boolean showCardsInCreativeAndRecipeViewers = false;
    /** 0.4.0: false (default) = booster packs are hidden from the creative menu and REI/JEI/EMI (item.PackVisibility). */
    public boolean showPacksInCreativeAndRecipeViewers = false;
    /**
     * Card art on this client: "original" (default, procedural original faces and the jar's card back) or "official"
     * (the downloaded art in resourcepacks/PKMNTCGART or the image folder, and the official back if present).
     * Set to "official" when the official art download finishes.
     * Changed in game from MasterBall Traders Co.'s options screen (client.art.CardArt).
     */
    public String cardArt = "original";
    /** 0.4.0: true (default) = diag.RegistryAudit logs registry holes / duplicate ids once on server start and once on the client. */
    public boolean registryAudit = true;

    public static ApiConfig INSTANCE = new ApiConfig();
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    public static Path file() {
        return Platform.INSTANCE.configDir().resolve("masterball-api.json");
    }

    public static void load() {
        Path f = file();
        try {
            if (Files.exists(f)) INSTANCE = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), ApiConfig.class);
            if (INSTANCE == null) INSTANCE = new ApiConfig();
            INSTANCE.sanitize();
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

    /** true = booster packs do not appear in the creative menu or in REI/JEI/EMI (default option). */
    public static boolean packsHidden() {
        return INSTANCE == null || !INSTANCE.showPacksInCreativeAndRecipeViewers;
    }

    /** Fixes missing/invalid values (old files, hand edits) and rewrites {@link #_help}; set values are kept. */
    void sanitize() {
        if (manifestUrl == null) manifestUrl = "";
        if (officialArtPrompt == null || officialArtPrompt.isBlank()) officialArtPrompt = "ask";
        if (imageFolder == null) imageFolder = "";
        if (cardArt == null || cardArt.isBlank()) cardArt = "original";
        Map<String, String> h = new LinkedHashMap<>();
        h.put("manifestUrl", "Address of the official art manifest. Empty = the default release.");
        h.put("officialArtPrompt", "Answer to \"download the official card art?\": ask (ask again), yes or no.");
        h.put("autoDownload", "Ignored (kept so old files load): nothing is downloaded without the player's consent.");
        h.put("imageFolder", "Folder with card/pack images downloaded by hand. Empty = look in masterball/images inside the game folder.");
        h.put("useScalperResourcePacks", "true = missing images are also looked for in the CobbleTCG_ResourcePack*.zip files of the resourcepacks folder.");
        h.put("showCardsInCreativeAndRecipeViewers", "true = the 12,500+ cards show in the creative menu (tab and search) and in REI/JEI/EMI. "
                + "Default false (so many entries make the game stutter): cards are obtained by playing or via command.");
        h.put("showPacksInCreativeAndRecipeViewers", "true = booster packs show in the creative menu (tab and search) and in REI/JEI/EMI. "
                + "Default false: packs are hidden there but still exist, open normally and can be given with commands. "
                + "Recipe viewers pick the change up after a restart or /reload. On a server, the server's file decides the recipe-viewer tag, "
                + "but the creative menu and the REI plugin use this client's file.");
        h.put("cardArt", "Card art on this client: original (default) or official (the downloaded art).");
        h.put("registryAudit", "true (default) = once on server start and once on the client after loading, check every game registry (read-only) "
                + "and log ERROR lines naming registries with empty raw ids, duplicate values/keys or ids left out of the client sync map, "
                + "with the mod namespaces involved (finds the mod behind 'crash when leaving a server' registry-sync errors). false = skip it.");
        _help = h;
    }

    public String manifest() {
        return manifestUrl == null || manifestUrl.isBlank() ? DEFAULT_MANIFEST_URL : manifestUrl.trim();
    }
}
