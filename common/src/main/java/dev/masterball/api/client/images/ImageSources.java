package dev.masterball.api.client.images;

import dev.masterball.api.ApiConfig;
import dev.masterball.api.MasterballApi;
import dev.masterball.api.platform.Platform;
import net.minecraft.server.packs.resources.IoSupplier;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Where the card and pack images come from, in this order:
 * <ol>
 *   <li>the official art downloaded by ImageDownloader: &lt;game&gt;/resourcepacks/PKMNTCGART/assets/masterball/textures
 *       (read directly, the pack does not need to be enabled; its card back is misc/card_back.png);</li>
 *   <li>art: the official art downloaded on demand by {@link OfficialArt}: &lt;game&gt;/masterball/art (cards, packs and
 *       products; new files are added to the listing with {@link #noteAdded}, without a full refresh);</li>
 *   <li>the old download cache: &lt;game&gt;/masterball/images;</li>
 *   <li>the imageFolder config folder, or &lt;game&gt;/PNGS POKEMOMN if it exists;</li>
 *   <li>ScalperTCG's CobbleTCG_ResourcePack*.zip files in resourcepacks (if useScalperResourcePacks).</li>
 * </ol>
 * Folder layout: cards/&lt;set&gt;/&lt;leaf&gt;.png, packs/&lt;set&gt;/&lt;sealed|riped&gt;_&lt;name&gt;.png and (art:) products/&lt;set&gt;/&lt;key&gt;.png.
 */
public final class ImageSources {
    /**
     * Folders and zips in search order; replaced as a whole by {@link #refresh()} (other threads keep their copy).
     * 1.4.0: only folders that exist, and a lazy index per folder, kind and set ({@link Listing}).
     */
    private record Sources(List<Path> folders, List<ZipFile> legacyZips, List<Map<String, Listing>> index) {}

    /**
     * Regular files directly inside &lt;folder&gt;/&lt;kind&gt;/&lt;set&gt;/ (exact names and lower-case names). One directory
     * listing per set and folder replaces a file check per image: about 12,500 cards x every folder at each launch
     * (ImagePrewarmer), and a check per new texture on the render thread. Rebuilt by {@link #refresh()} (reloads,
     * downloads, config changes).
     */
    private record Listing(Set<String> exact, Set<String> lower) {}

    private static final Listing EMPTY = new Listing(Set.of(), Set.of());
    /** The folder could not be listed: fall back to a file check per image (the pre-1.4.0 behaviour). */
    private static final Listing UNLISTED = new Listing(Set.of(), Set.of());

    @Nullable
    private static volatile Sources sources;
    /** true while ImageDownloader deletes the art folder: it is not read. */
    private static volatile boolean artPackHidden;

    private ImageSources() {}

    public static Path gameDir() {
        return Platform.INSTANCE.gameDir();
    }

    public static Path cacheDir() {
        return gameDir().resolve("masterball").resolve("images");
    }

    /** art: &lt;game&gt;/masterball/art (OfficialArt's download cache). */
    public static Path artCacheDir() {
        return OfficialArt.cacheDir();
    }

    /** art: kinds with a per-set listing (index slots per folder). */
    private static final java.util.List<String> KINDS = java.util.List.of("cards", "packs", "products");

    private static int kindIndex(String kind) {
        return KINDS.indexOf(kind);
    }

    /** resourcepacks/PKMNTCGART/assets/masterball/textures (ImageDownloader). */
    public static Path artPackTextures() {
        return ImageDownloader.texturesDir();
    }

    static void setArtPackHidden(boolean hidden) {
        artPackHidden = hidden;
        refresh();
    }

    private static Sources init() {
        Sources s = sources;
        if (s != null) return s;
        synchronized (ImageSources.class) {
            if (sources == null) sources = build();
            return sources;
        }
    }

    private static Sources build() {
        List<Path> folders = new ArrayList<>();
        if (!artPackHidden) folders.add(artPackTextures());
        folders.add(artCacheDir()); // art: second, after an installed PKMNTCGART bundle
        folders.add(cacheDir());
        String cfg = ApiConfig.INSTANCE.imageFolder;
        if (cfg != null && !cfg.isBlank()) folders.add(gameDir().resolve(cfg.trim()));
        Path local = gameDir().resolve("PNGS POKEMOMN");
        if (Files.isDirectory(local)) folders.add(local);
        // a folder that does not exist has no image: skip it (refresh() rebuilds this after downloads and reloads)
        folders.removeIf(f -> !Files.isDirectory(f));
        List<ZipFile> legacyZips = new ArrayList<>();
        if (ApiConfig.INSTANCE.useScalperResourcePacks) {
            Path rp = gameDir().resolve("resourcepacks");
            if (Files.isDirectory(rp)) {
                try (Stream<Path> s = Files.list(rp)) {
                    for (Path p : s.filter(p -> p.getFileName().toString().matches("(?i)CobbleTCG_ResourcePack\\d+\\.zip")).sorted().toList()) {
                        try { legacyZips.add(new ZipFile(p.toFile())); } catch (IOException e) { MasterballApi.LOGGER.warn("Could not open {}", p, e); }
                    }
                } catch (IOException ignored) {}
            }
        }
        MasterballApi.LOGGER.info("Card images: folders {}, {} ScalperTCG resource packs", folders, legacyZips.size());
        List<Map<String, Listing>> index = new ArrayList<>();
        for (int i = 0; i < folders.size() * KINDS.size(); i++) index.add(new ConcurrentHashMap<>());
        return new Sources(List.copyOf(folders), List.copyOf(legacyZips), List.copyOf(index));
    }

    /** Rescans the folders (after a download or config change). */
    public static synchronized void refresh() {
        CardTextures.clearExistsCache();
        Sources old = sources;
        sources = null;
        if (old != null) for (ZipFile z : old.legacyZips()) try { z.close(); } catch (IOException ignored) {}
    }

    /** File of an image inside a source folder; the art pack keeps the card back where a resource pack has it. */
    private static Path resolve(Path dir, String kind, String rel) {
        if (ImageResourcePack.BACK_FOLDER.equals(kind) && dir.equals(artPackTextures())) return dir.resolve("misc").resolve(rel);
        return dir.resolve(kind).resolve(rel);
    }

    /**
     * kind = "cards" or "packs"; rel = "&lt;set&gt;/&lt;file&gt;.png". null if it is not in any source.
     */
    @Nullable
    public static IoSupplier<InputStream> find(String kind, String rel) {
        Sources s = init();
        for (int i = 0; i < s.folders().size(); i++) {
            Path dir = s.folders().get(i);
            if (inFolder(s, i, dir, kind, rel)) return IoSupplier.create(resolve(dir, kind, rel));
        }
        String legacy = "assets/cobbletcg/texturas/" + (kind.equals("cards") ? "cards" : "sobres") + "/" + rel;
        for (ZipFile z : s.legacyZips()) {
            ZipEntry e = z.getEntry(legacy);
            if (e != null) return IoSupplier.create(z, e);
        }
        return null;
    }

    /** Source file if the image is in a folder (not in a zip), to compare dates with the cache. */
    @Nullable
    public static Path findFile(String kind, String rel) {
        Sources s = init();
        for (int i = 0; i < s.folders().size(); i++) {
            Path dir = s.folders().get(i);
            if (inFolder(s, i, dir, kind, rel)) return resolve(dir, kind, rel);
        }
        return null;
    }

    /**
     * Is resolve(dir, kind, rel) a regular file? Same answer as Files.isRegularFile, from the folder's listing when rel is
     * "&lt;set&gt;/&lt;file&gt;" of cards or packs. A name that only matches in another letter case is left to the file system
     * (case-insensitive on Windows, not on Linux), so the answer stays the same everywhere.
     */
    private static boolean inFolder(Sources s, int folder, Path dir, String kind, String rel) {
        int k = kindIndex(kind);
        int slash = rel.indexOf('/');
        if (k < 0 || slash <= 0 || slash == rel.length() - 1 || rel.indexOf('/', slash + 1) >= 0) return Files.isRegularFile(resolve(dir, kind, rel));
        String set = rel.substring(0, slash), name = rel.substring(slash + 1);
        Listing l = s.index().get(folder * KINDS.size() + k).computeIfAbsent(set, x -> listing(dir.resolve(kind).resolve(x)));
        if (l == UNLISTED) return Files.isRegularFile(resolve(dir, kind, rel));
        if (l.exact().contains(name)) return true;
        return l.lower().contains(name.toLowerCase(Locale.ROOT)) && Files.isRegularFile(resolve(dir, kind, rel));
    }

    private static Listing listing(Path setDir) {
        if (!Files.isDirectory(setDir)) return EMPTY;
        // art: concurrent sets, so noteAdded can add a downloaded file to a listing other threads read
        Set<String> exact = ConcurrentHashMap.newKeySet(), lower = ConcurrentHashMap.newKeySet();
        try (java.nio.file.DirectoryStream<Path> ds = Files.newDirectoryStream(setDir)) {
            for (Path p : ds) {
                if (!Files.isRegularFile(p)) continue;
                String n = p.getFileName().toString();
                exact.add(n);
                lower.add(n.toLowerCase(Locale.ROOT));
            }
        } catch (Exception e) {
            return UNLISTED;
        }
        return new Listing(exact, lower);
    }

    /** Saved downscaled version: &lt;game&gt;/masterball/cache/&lt;height&gt;/&lt;kind&gt;/&lt;rel&gt;. */
    public static Path cachedPath(String kind, String rel) {
        return gameDir().resolve("masterball").resolve("cache").resolve(String.valueOf(ImageResourcePack.MAX_HEIGHT)).resolve(kind).resolve(rel);
    }

    /**
     * 1.2.2: is the image in a source other than the download cache (an installed PKMNTCGART, masterball/images, the
     * player's own folder or a legacy pack)? Those are images the player already has: OfficialArt does not fetch them again.
     */
    public static boolean hasElsewhere(String kind, String rel) {
        Sources s = init();
        Path art = artCacheDir();
        for (int i = 0; i < s.folders().size(); i++) {
            Path dir = s.folders().get(i);
            if (!dir.equals(art) && inFolder(s, i, dir, kind, rel)) return true;
        }
        if (s.legacyZips().isEmpty()) return false;
        String legacy = "assets/cobbletcg/texturas/" + (kind.equals("cards") ? "cards" : "sobres") + "/" + rel;
        for (ZipFile z : s.legacyZips()) if (z.getEntry(legacy) != null) return true;
        return false;
    }

    public static boolean has(String kind, String rel) {
        return find(kind, rel) != null;
    }

    /**
     * art: OfficialArt wrote &lt;art cache&gt;/&lt;kind&gt;/&lt;rel&gt;: add it to that folder's listing (no full refresh). If the art
     * folder was not a source yet (it did not exist when the sources were built), the sources are rebuilt once.
     */
    public static void noteAdded(String kind, String rel) {
        noteAdded(kind, rel, true);
    }

    /**
     * art: mayRefresh false = any thread (OfficialArt's art threads, right after the write): listings are updated or dropped
     * (concurrent maps and sets); a needed full rebuild is left to the render-thread call.
     */
    public static void noteAdded(String kind, String rel, boolean mayRefresh) {
        Sources s = sources;
        if (s == null) return; // built lazily on the next lookup, with the file in it
        int folder = s.folders().indexOf(artCacheDir());
        if (folder < 0) {
            if (mayRefresh) refresh();
            return;
        }
        int k = kindIndex(kind), slash = rel.indexOf('/');
        if (k < 0 || slash <= 0) return;
        String set = rel.substring(0, slash), name = rel.substring(slash + 1);
        Map<String, Listing> idx = s.index().get(folder * KINDS.size() + k);
        Listing l = idx.get(set);
        if (l == null) return; // listed on first use, with the file in it
        if (l == EMPTY || l == UNLISTED) {
            idx.remove(set, l); // list again on next use (concurrent map: any thread)
            return;
        }
        l.exact().add(name);
        l.lower().add(name.toLowerCase(Locale.ROOT));
    }
}
