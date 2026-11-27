package dev.masterball.api.client.images;

import dev.masterball.api.ApiConfig;
import dev.masterball.api.MasterballApi;
import net.fabricmc.loader.api.FabricLoader;
import net.minecraft.resource.InputSupplier;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;

/**
 * Where the card and pack images come from, in this order:
 * <ol>
 *   <li>the official art downloaded by ImageDownloader: &lt;game&gt;/resourcepacks/PKMNTCGART/assets/masterball/textures
 *       (read directly, the pack does not need to be enabled; its card back is misc/card_back.png);</li>
 *   <li>the old download cache: &lt;game&gt;/masterball/images;</li>
 *   <li>the imageFolder config folder, or &lt;game&gt;/PNGS POKEMOMN if it exists;</li>
 *   <li>ScalperTCG's CobbleTCG_ResourcePack*.zip files in resourcepacks (if useScalperResourcePacks).</li>
 * </ol>
 * Folder layout: cards/&lt;set&gt;/&lt;leaf&gt;.png and packs/&lt;set&gt;/&lt;sealed|riped&gt;_&lt;name&gt;.png.
 */
public final class ImageSources {
    /** Folders and zips in search order; replaced as a whole by {@link #refresh()} (other threads keep their copy). */
    private record Sources(List<Path> folders, List<ZipFile> legacyZips) {}

    @Nullable
    private static volatile Sources sources;
    /** true while ImageDownloader deletes the art folder: it is not read. */
    private static volatile boolean artPackHidden;

    private ImageSources() {}

    public static Path gameDir() {
        return FabricLoader.getInstance().getGameDir();
    }

    public static Path cacheDir() {
        return gameDir().resolve("masterball").resolve("images");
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
        folders.add(cacheDir());
        String cfg = ApiConfig.INSTANCE.imageFolder;
        if (cfg != null && !cfg.isBlank()) folders.add(gameDir().resolve(cfg.trim()));
        Path local = gameDir().resolve("PNGS POKEMOMN");
        if (Files.isDirectory(local)) folders.add(local);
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
        return new Sources(List.copyOf(folders), List.copyOf(legacyZips));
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
    public static InputSupplier<InputStream> find(String kind, String rel) {
        Sources s = init();
        for (Path dir : s.folders()) {
            Path f = resolve(dir, kind, rel);
            if (Files.isRegularFile(f)) return InputSupplier.create(f);
        }
        String legacy = "assets/cobbletcg/texturas/" + (kind.equals("cards") ? "cards" : "sobres") + "/" + rel;
        for (ZipFile z : s.legacyZips()) {
            ZipEntry e = z.getEntry(legacy);
            if (e != null) return InputSupplier.create(z, e);
        }
        return null;
    }

    /** Source file if the image is in a folder (not in a zip), to compare dates with the cache. */
    @Nullable
    public static Path findFile(String kind, String rel) {
        for (Path dir : init().folders()) {
            Path f = resolve(dir, kind, rel);
            if (Files.isRegularFile(f)) return f;
        }
        return null;
    }

    /** Saved downscaled version: &lt;game&gt;/masterball/cache/&lt;height&gt;/&lt;kind&gt;/&lt;rel&gt;. */
    public static Path cachedPath(String kind, String rel) {
        return gameDir().resolve("masterball").resolve("cache").resolve(String.valueOf(ImageResourcePack.MAX_HEIGHT)).resolve(kind).resolve(rel);
    }

    public static boolean has(String kind, String rel) {
        return find(kind, rel) != null;
    }
}
