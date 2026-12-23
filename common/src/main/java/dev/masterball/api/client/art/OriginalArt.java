package dev.masterball.api.client.art;

import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.mojang.blaze3d.platform.NativeImage;
import dev.masterball.api.MasterballApi;
import dev.masterball.api.card.CardCatalog;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Random;
import net.minecraft.locale.Language;
import net.minecraft.server.packs.resources.IoSupplier;

/**
 * "Original art" card faces, generated at runtime (no official artwork involved): the card keeps its name, set code,
 * number and HP, but the picture is a procedural pixel-art silhouette ({@link Silhouette}) seeded by the card id, and the
 * border takes the color of the card's TCG type. Trainer and Energy cards are grey, with a person / item / building or
 * an energy orb.
 *
 * <p>Card facts (kind, type, HP) come from data/masterball/cards/art.json (tools/gen_card_art_data.py). Faces are served
 * as PNGs by the image pack ({@link dev.masterball.api.client.images.ImageResourcePack}) under the same texture ids as
 * the official images, so every place that draws a card picks them up; the textures themselves are freed by the usual
 * LRU ({@link dev.masterball.api.client.images.CardTextures}). The encoded PNGs are also kept in an LRU here, so a
 * face that is unloaded and needed again is not painted twice, and (1.4.0) in a disk cache filled in the background, so
 * the first draw reads a small file instead of painting on the render thread.
 */
public final class OriginalArt {
    /** Image size: 63:88 like a real card, small enough to stay crisp pixel art. */
    public static final int W = 144, H = 201;
    /** At least the texture LRU (CardTextures.MAX_LOADED), so a face freed from the GPU is never painted again (1.4.0; ~5-15 KB each). */
    private static final int PNG_CACHE = dev.masterball.api.client.images.CardTextures.MAX_LOADED;

    private static final LinkedHashMap<String, byte[]> PNG = new LinkedHashMap<>(128, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, byte[]> eldest) {
            return size() > PNG_CACHE;
        }
    };
    private static Map<String, String> codes;

    private OriginalArt() {}

    // ------------------------------------------------------------------ data

    private static synchronized Map<String, String> codes() {
        if (codes != null) return codes;
        Map<String, String> out = new HashMap<>();
        try (InputStream in = OriginalArt.class.getClassLoader().getResourceAsStream("data/masterball/cards/art.json")) {
            if (in != null) {
                JsonObject root = JsonParser.parseReader(new InputStreamReader(in, StandardCharsets.UTF_8)).getAsJsonObject();
                for (Map.Entry<String, JsonElement> e : root.getAsJsonObject("cards").entrySet()) out.put(e.getKey(), e.getValue().getAsString());
            }
        } catch (Exception e) {
            MasterballApi.LOGGER.warn("Could not read the card art data", e);
        }
        codes = out;
        return codes;
    }

    /** "set/leaf.png" (path under textures/cards/) -> {set, leaf}, or null. */
    @Nullable
    private static String[] key(String rel) {
        if (rel == null || !rel.endsWith(".png")) return null;
        String p = rel.substring(0, rel.length() - 4);
        int i = p.indexOf('/');
        if (i <= 0 || i == p.length() - 1 || p.indexOf('/', i + 1) >= 0) return null;
        return new String[]{p.substring(0, i), p.substring(i + 1)};
    }

    /** Is there a card (in the catalog) for that image path? Then an original face can be generated for it. */
    public static boolean known(String rel) {
        String[] k = key(rel);
        return k != null && CardCatalog.card(k[0], k[1]) != null;
    }

    /** What the image pack serves for textures/cards/&lt;rel&gt; in original mode (null = not a card). */
    @Nullable
    public static IoSupplier<InputStream> supplier(String rel) {
        if (!known(rel)) return null;
        return () -> new ByteArrayInputStream(png(rel));
    }

    public static void clearCache() {
        synchronized (PNG) {
            PNG.clear();
        }
    }

    /** PNG bytes of the original face (painted once, then cached in memory and, by ImagePrewarmer, on disk). */
    public static byte[] png(String rel) throws IOException {
        synchronized (PNG) {
            byte[] b = PNG.get(rel);
            if (b != null) return b;
        }
        String[] k = key(rel);
        if (k == null) throw new IOException("not a card image: " + rel);
        Path f = diskFile(k[0], k[1]);
        byte[] out = f == null ? null : readDisk(f);
        if (out == null) out = encode(paint(k[0], k[1]));
        synchronized (PNG) {
            PNG.put(rel, out);
        }
        return out;
    }

    /** {@link #png} without any cache: paints and encodes the face (selftests compare it with the disk cache). */
    public static byte[] pngUncached(String rel) throws IOException {
        String[] k = key(rel);
        if (k == null) throw new IOException("not a card image: " + rel);
        return encode(paint(k[0], k[1]));
    }

    private static byte[] encode(Canvas c) throws IOException {
        try (NativeImage img = new NativeImage(W, H, false)) {
            for (int y = 0; y < H; y++)
                for (int x = 0; x < W; x++) {
                    int argb = c.px[y * W + x];
                    // NativeImage takes ABGR
                    img.setPixelRGBA(x, y, (argb & 0xFF00FF00) | ((argb >> 16) & 0xFF) | ((argb & 0xFF) << 16));
                }
            return img.asByteArray();
        }
    }

    // ------------------------------------------------------------------ disk cache (1.4.0)

    /*
     * The painter is deterministic: the picture only depends on the card id (the Random seed), the card data (catalog.json,
     * art.json), the translated labels and the painter code itself. So a face painted once is saved as
     * <game>/masterball/cache/original/<painter fingerprint>/<labels fingerprint>/<set>/<leaf>.png and read back instead
     * of painted again (byte-identical). The painter fingerprint hashes the painter classes, the two data files, the
     * Minecraft version (PNG encoder) and the Java version (text normalization), so any change there uses a new folder
     * (the old ones are deleted by the prewarm). ImagePrewarmer fills it in the background in original mode.
     */
    /** Every translated label the painter prints (key, fallback): part of the disk cache key. Keep in sync with label(). */
    private static final String[][] LABELS = {{"hp", "HP"}, {"trainer", "TRAINER"}, {"supporter", "SUPPORTER"}, {"item", "ITEM"},
            {"tool", "POKEMON TOOL"}, {"stadium", "STADIUM"}, {"energy", "ENERGY"}};
    private static final String[] PAINTER_FILES = {"dev/masterball/api/client/art/OriginalArt.class", "dev/masterball/api/client/art/Canvas.class",
            "dev/masterball/api/client/art/PixelFont.class", "dev/masterball/api/client/art/PixelFont$Glyph.class",
            "dev/masterball/api/client/art/Silhouette.class", "dev/masterball/api/client/art/Silhouette$Body.class",
            "dev/masterball/api/client/art/EnergyGlyphs.class", // 2.2.0: Energy orb symbols
            "data/masterball/cards/art.json", "data/masterball/cards/catalog.json"};
    private static final Object DISK_LOCK = new Object();
    /** Face writes failing in a row before the prewarm gives up (read-only folder, full disk). */
    private static final int MAX_WRITE_FAILURES = 8;
    private static volatile boolean painterDone;
    @Nullable
    private static volatile String painterHash;
    /** Last labels -> folder answer (the printed labels, so a language change gives a new folder). */
    @Nullable
    private static volatile Object[] lastDir;

    private static String hex(byte[] d, int bytes) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < bytes; i++) sb.append(String.format("%02x", d[i] & 0xFF));
        return sb.toString();
    }

    /** Fingerprint of the painter code and data, or null if any part cannot be read (then there is no disk cache). */
    @Nullable
    private static String painterHash() {
        if (painterDone) return painterHash;
        synchronized (DISK_LOCK) {
            if (painterDone) return painterHash;
            String h = null;
            try {
                java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
                md.update((net.minecraft.SharedConstants.getCurrentVersion().getName() + "|" + System.getProperty("java.version") + "|" + W + "x" + H)
                        .getBytes(StandardCharsets.UTF_8));
                ClassLoader cl = OriginalArt.class.getClassLoader();
                boolean ok = true;
                for (String f : PAINTER_FILES) {
                    try (InputStream in = cl.getResourceAsStream(f)) {
                        if (in == null) { ok = false; break; }
                        md.update(f.getBytes(StandardCharsets.UTF_8));
                        md.update(in.readAllBytes());
                    }
                }
                if (ok) h = hex(md.digest(), 8);
            } catch (Exception e) {
                MasterballApi.LOGGER.warn("Original card art disk cache disabled", e);
            }
            painterHash = h;
            painterDone = true;
            return h;
        }
    }

    /** Folder of the faces for the current painter and labels, or null (no disk cache). */
    @Nullable
    static Path diskDir() {
        String ph = painterHash();
        if (ph == null) return null;
        StringBuilder raw = new StringBuilder();
        for (String[] l : LABELS) raw.append(label(l[0], l[1])).append('\u0000');
        String key = raw.toString();
        Object[] last = lastDir;
        if (last != null && last[0].equals(key)) return (Path) last[1];
        Path dir;
        try {
            java.security.MessageDigest md = java.security.MessageDigest.getInstance("SHA-256");
            dir = diskRoot().resolve(ph).resolve(hex(md.digest(key.getBytes(StandardCharsets.UTF_8)), 8));
        } catch (Exception e) {
            return null;
        }
        lastDir = new Object[]{key, dir};
        return dir;
    }

    private static Path diskRoot() {
        return dev.masterball.api.client.images.ImageSources.gameDir().resolve("masterball").resolve("cache").resolve("original");
    }

    /** Disk cache file of a catalog card's face, or null (no disk cache, or not a catalog card). */
    @Nullable
    private static Path diskFile(String set, String leaf) {
        // the fingerprint (hashing ~1 MB) is computed by the prewarm thread, never on the render thread
        if (!painterDone || CardCatalog.card(set, leaf) == null) return null;
        Path dir = diskDir();
        return dir == null ? null : dir.resolve(set).resolve(leaf + ".png");
    }

    /** A saved face if it is there and is a W x H PNG; null otherwise (then it is painted). */
    @Nullable
    private static byte[] readDisk(Path f) {
        try {
            if (!Files.isRegularFile(f)) return null;
            byte[] b = Files.readAllBytes(f);
            if (b.length < 24 || (b[0] & 0xFF) != 0x89 || b[1] != 'P' || b[2] != 'N' || b[3] != 'G') return null;
            int w = ((b[16] & 0xFF) << 24) | ((b[17] & 0xFF) << 16) | ((b[18] & 0xFF) << 8) | (b[19] & 0xFF);
            int h = ((b[20] & 0xFF) << 24) | ((b[21] & 0xFF) << 16) | ((b[22] & 0xFF) << 8) | (b[23] & 0xFF);
            return w == W && h == H ? b : null;
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Background (ImagePrewarmer, original mode): saves every catalog face missing from the disk cache. Stops when
     * keepGoing turns false; if the labels change while it runs (language reload) it starts over in the new folder.
     * Returns how many faces it wrote.
     */
    public static int prewarmDisk(java.util.function.BooleanSupplier keepGoing) throws InterruptedException {
        synchronized (DISK_LOCK) {
            int n = 0, failures = 0;
            Path dir;
            while ((dir = diskDir()) != null && keepGoing.getAsBoolean()) {
                deleteStale(dir.getParent());
                pruneLabelDirs(dir);
                boolean restart = false;
                for (CardCatalog.SetInfo s : CardCatalog.sets()) {
                    Path sd = dir.resolve(s.id());
                    java.util.Set<String> have = new java.util.HashSet<>();
                    if (Files.isDirectory(sd)) try (java.util.stream.Stream<Path> st = Files.list(sd)) {
                        for (Path p : st.toList()) {
                            String fn = p.getFileName().toString();
                            if (fn.endsWith(".tmp")) { // left by a failed write or a game exit mid-write
                                try { Files.deleteIfExists(p); } catch (IOException ignored) {}
                            } else have.add(fn);
                        }
                    } catch (IOException ignored) {}
                    for (String leaf : s.cards().keySet()) {
                        String name = leaf + ".png";
                        if (have.contains(name)) continue;
                        if (!keepGoing.getAsBoolean()) return n;
                        byte[] png;
                        try {
                            png = encode(paint(s.id(), leaf));
                        } catch (IOException e) {
                            continue; // png() paints it when needed, as before
                        }
                        if (!dir.equals(diskDir())) { restart = true; break; } // labels changed while painting
                        Path f = sd.resolve(name), tmp = sd.resolve(name + "." + Thread.currentThread().getId() + ".tmp");
                        boolean saved = false;
                        try {
                            Files.createDirectories(sd);
                            Files.write(tmp, png);
                            Files.move(tmp, f, java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE);
                            saved = true;
                        } catch (Exception e) {
                            // one face can fail briefly (an antivirus holding the new file): skip it and go on
                        } finally {
                            if (!saved) try { Files.deleteIfExists(tmp); } catch (Exception ignored) {}
                        }
                        if (saved) {
                            n++;
                            failures = 0;
                        } else if (++failures >= MAX_WRITE_FAILURES) {
                            return n; // read-only folder, full disk...: works without the disk cache
                        }
                        Thread.sleep(2); // do not hog the disk or the CPU
                    }
                    if (restart) break;
                }
                if (!restart) break;
            }
            return n;
        }
    }

    /** Deletes the folders of other painter fingerprints (older or newer mod versions) under cache/original. */
    private static void deleteStale(Path current) {
        Path root = current.getParent();
        if (root == null || !Files.isDirectory(root)) return;
        try (java.util.stream.Stream<Path> st = Files.list(root)) {
            for (Path p : st.filter(p -> !p.equals(current) && Files.isDirectory(p)).toList()) deleteTree(p);
        } catch (Exception ignored) {}
    }

    /**
     * Keeps the current labels folder plus the most recently used other one (switching back and forth between two
     * languages does not repaint) and deletes the rest, so the cache does not grow with every language tried.
     * The current folder's time is set to now, which makes "most recently used" the last language played.
     */
    private static void pruneLabelDirs(Path current) {
        Path parent = current.getParent();
        if (parent == null || !Files.isDirectory(parent)) return;
        try {
            if (Files.isDirectory(current)) Files.setLastModifiedTime(current, java.nio.file.attribute.FileTime.fromMillis(System.currentTimeMillis()));
        } catch (Exception ignored) {}
        try (java.util.stream.Stream<Path> st = Files.list(parent)) {
            java.util.List<Path> others = new java.util.ArrayList<>(st.filter(p -> !p.equals(current) && Files.isDirectory(p)).toList());
            others.sort(java.util.Comparator.comparingLong(OriginalArt::modifiedMillis).reversed());
            for (int i = 1; i < others.size(); i++) deleteTree(others.get(i));
        } catch (Exception ignored) {}
    }

    private static long modifiedMillis(Path p) {
        try {
            return Files.getLastModifiedTime(p).toMillis();
        } catch (Exception e) {
            return 0L;
        }
    }

    private static void deleteTree(Path p) {
        try (java.util.stream.Stream<Path> w = Files.walk(p)) {
            for (Path q : w.sorted(java.util.Comparator.reverseOrder()).toList()) Files.deleteIfExists(q);
        } catch (Exception ignored) {}
    }

    // ------------------------------------------------------------------ painting

    private static final int GREY = 0xFF9AA0A8, INK = 0xFF1C1C24, COLORLESS = 0xFFEDEDE6;

    /** Border color of each TCG type letter. */
    static int typeColor(char t) {
        return switch (t) {
            case 'G' -> 0xFF3FA34D;
            case 'R' -> 0xFFE0482E;
            case 'W' -> 0xFF2F80E0;
            case 'L' -> 0xFFF2C31B;
            case 'P' -> 0xFF9A4FC8;
            case 'F' -> 0xFFC8702C;
            case 'D' -> 0xFF2D3142;
            case 'M' -> 0xFF8E99A6;
            case 'N' -> 0xFFC9A227;
            case 'Y' -> 0xFFF28CC4;
            default -> COLORLESS;
        };
    }

    /** Accent of each Trainer subtype (label pill and background tint). */
    private static int kindColor(char k) {
        return switch (k) {
            case 'S' -> 0xFFE0823A;
            case 'I' -> 0xFF3B7DD8;
            case 'T' -> 0xFF8C5BD0;
            case 'A' -> 0xFF3FA34D;
            default -> 0xFF7A808A;
        };
    }

    private static String label(String key, String fallback) {
        return PixelFont.normalize(Language.getInstance().getOrDefault("masterball.art." + key, fallback));
    }

    private static long seedOf(String set, String leaf) {
        long z = (set + "/" + leaf).hashCode() * 0x9E3779B97F4A7C15L + 0x632BE59BD9B4E019L;
        z = (z ^ (z >>> 30)) * 0xBF58476D1CE4E5B9L;
        z = (z ^ (z >>> 27)) * 0x94D049BB133111EBL;
        return z ^ (z >>> 31);
    }

    static Canvas paint(String set, String leaf) {
        CardCatalog.CardDef def = CardCatalog.card(set, leaf);
        CardCatalog.SetInfo info = CardCatalog.set(set);
        String name = PixelFont.normalize(def != null ? def.name() : leaf);
        String number = def != null ? def.number() : "";
        String setCode = info != null ? PixelFont.normalize(info.code()) : "";
        String code = codes().get(set + "/" + leaf);
        // a card missing from the data (e.g. a catalog newer than art.json): most cards are Pokemon, so a colorless
        // Pokemon (or a colorless Energy by its name) rather than a grey Trainer
        if (code == null || code.isEmpty()) code = name.endsWith(" ENERGY") ? "EC" : "PC";
        char kind = code.charAt(0);
        char type = code.length() > 1 && (kind == 'P' || kind == 'E') ? code.charAt(1) : 'C';
        String hp = kind == 'P' && code.length() > 2 ? code.substring(2) : "";
        long seed = seedOf(set, leaf);
        Random r = new Random(seed ^ 0x5DEECE66DL);

        Canvas c = new Canvas(W, H);
        boolean pokemon = kind == 'P';
        int tc = typeColor(type);
        int border = pokemon ? tc : GREY;

        // frame: border color with a bevel and a dark outer edge
        c.fill(0, 0, W, H, border);
        c.fill(1, 1, W - 1, 2, Canvas.lighten(border, 0.3f));
        c.fill(1, 1, 2, H - 1, Canvas.lighten(border, 0.2f));
        c.fill(1, H - 2, W - 1, H - 1, Canvas.darken(border, 0.18f));
        c.fill(W - 2, 1, W - 1, H - 1, Canvas.darken(border, 0.12f));
        c.border(0, 0, W, H, Canvas.darken(border, 0.45f));

        // inner panel
        int top = pokemon ? Canvas.lighten(tc, 0.74f) : 0xFFDDE0E4, bottom = pokemon ? Canvas.lighten(tc, 0.5f) : 0xFFB9BEC6;
        c.gradientV(6, 6, W - 6, H - 6, top, bottom);
        for (int d = 0; d < W + H; d += 7) // faint diagonal texture
            for (int i = 0; i < H; i++) {
                int x = d - i;
                if (x >= 6 && x < W - 6 && i >= 6 && i < H - 6) c.set(x, i, 0x10FFFFFF);
            }
        c.border(5, 5, W - 5, H - 5, Canvas.darken(border, 0.3f));

        // name bar
        int barBg = pokemon ? Canvas.lighten(tc, 0.88f) : 0xFFF2F3F5;
        c.pill(8, 8, W - 8, 21, Canvas.darken(border, 0.25f));
        c.pill(9, 9, W - 9, 20, barBg);
        int nameRight = W - 12;
        if (pokemon || kind == 'E') {
            badge(c, W - 15, 14, type, 5.5f);
            nameRight = W - 23;
            if (!hp.isEmpty()) {
                int nw = PixelFont.BIG.width(hp);
                int nx = nameRight - nw;
                PixelFont.BIG.draw(c, hp, nx, 11, 0xFFC0262A);
                String hl = label("hp", "HP");
                int lw = PixelFont.SMALL.width(hl);
                PixelFont.SMALL.draw(c, hl, nx - 2 - lw, 13, 0xFF7A1A1A);
                nameRight = nx - 2 - lw - 4;
            }
        }
        name(c, name, 11, nameRight, INK);

        if (kind == 'E') {
            energy(c, type, r);
        } else {
            // art window
            int accent = pokemon ? tc : kindColor(kind);
            c.fill(12, 23, W - 12, 107, Canvas.darken(border, 0.45f));
            c.fill(13, 24, W - 13, 106, pokemon ? Canvas.lighten(tc, 0.45f) : 0xFFE8EAEE);
            Silhouette s = pokemon ? Silhouette.monster(seed, type)
                    : kind == 'S' || kind == 'X' ? Silhouette.person(seed)
                    : kind == 'A' ? Silhouette.stadium(seed)
                    : Silhouette.item(seed, kind == 'T', name);
            scene(c, 14, 25, W - 14, 105, accent, pokemon, s.grounded, r);
            silhouette(c, s, 18, 26, pokemon ? tc : 0xFF4A4F5A, pokemon && type == 'D');
            if (pokemon) attacks(c, tc, hp, r);
            else trainerText(c, kind, r);
        }

        // footer: set code and number
        String foot = (setCode + " " + number).trim();
        PixelFont.SMALL.draw(c, foot, 10, H - 13, 0xFF3A3A44);

        // 2.2.0: TCG Pocket cards are digital: no printed border (the panel colour runs to a thin silver-cyan rim), rounder
        // corners and the Pocket rarity symbols at the bottom right
        boolean pocketCard = info != null && info.pocket();
        if (pocketCard) pocketFrame(c, pokemon ? tc : 0xFFB9BEC6, set, leaf);

        // rounded corners (2.2.0: radius x1.6 on Pocket cards)
        int cr = pocketCard ? 8 : 5;
        for (int y = 0; y < cr; y++)
            for (int x = 0; x < cr; x++) {
                float dx = cr - (x + 0.5f), dy = cr - (y + 0.5f);
                if (dx * dx + dy * dy > cr * cr) {
                    c.put(x, y, 0);
                    c.put(W - 1 - x, y, 0);
                    c.put(x, H - 1 - y, 0);
                    c.put(W - 1 - x, H - 1 - y, 0);
                }
            }
        return c;
    }

    /**
     * 2.2.0: the Pocket "digital" frame over the printed border: the 5 px band takes a light tint of the panel colour,
     * then a 1 px navy outline and a 1 px silver-cyan rim; the rarity symbols sit at the bottom right.
     */
    private static void pocketFrame(Canvas c, int tint, String set, String leaf) {
        int band = Canvas.lighten(tint, 0.62f);
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) {
                if (x >= 5 && x < W - 5 && y >= 5 && y < H - 5) continue;
                c.put(x, y, Canvas.mix(Canvas.lighten(band, 0.15f), band, y / (float) H));
            }
        c.border(0, 0, W, H, 0xFF2A3E66);
        c.border(1, 1, W - 1, H - 1, 0xFFCFF4FF);
        c.border(2, 2, W - 2, H - 2, Canvas.alpha(0xFFFFFFFF, 0.5f));
        dev.masterball.api.card.Rarity r = dev.masterball.api.card.Rarity.of(
                net.minecraft.resources.ResourceLocation.fromNamespaceAndPath(dev.masterball.api.card.CardInfo.NS, set + "/cards/" + leaf));
        int n = dev.masterball.api.item.CardItem.pocketSymbolCount(r);
        if (n == 0) return;
        String k = r.key;
        float step = 9f, cy = H - 10.5f, x = W - 12f;
        // a dark pill behind the symbols so they read on any art
        int px0 = Math.round(x - step * (n - 1) - 6), px1 = Math.round(x + 6);
        c.pill(px0, Math.round(cy - 6), px1, Math.round(cy + 6), Canvas.alpha(0xFF0B1330, 0.72f));
        for (int i = 0; i < n; i++) {
            float cx = x - step * (n - 1 - i);
            float[] shape;
            int fill;
            if (k.startsWith("pocket_diamond")) {
                shape = new float[]{cx, cy - 4.5f, cx + 3.6f, cy, cx, cy + 4.5f, cx - 3.6f, cy};
                fill = 0xFFD6F0FF;
            } else if (k.startsWith("pocket_star")) {
                shape = EnergyGlyphs.starAt(cx, cy + 0.4f, 5, 4.6f, 1.9f);
                fill = 0xFFFFD64A;
            } else if (k.startsWith("pocket_shiny")) {
                shape = EnergyGlyphs.starAt(cx, cy, 4, 4.8f, 1.6f);
                fill = 0xFFFFF0D0;
            } else {
                shape = new float[]{cx - 4.5f, cy + 3.5f, cx - 4.5f, cy - 2f, cx - 2f, cy + 0.5f, cx, cy - 4f, cx + 2f, cy + 0.5f,
                        cx + 4.5f, cy - 2f, cx + 4.5f, cy + 3.5f};
                fill = 0xFFFFCE3C;
            }
            EnergyGlyphs.fillPoly(c, shape, fill);
        }
    }

    /** Card name: big font if it fits, else the small one, else two small lines, else cut with dots. */
    private static void name(Canvas c, String name, int x0, int x1, int color) {
        int avail = x1 - x0;
        if (PixelFont.BIG.width(name) <= avail) {
            PixelFont.BIG.draw(c, name, x0, 11, color);
            return;
        }
        if (PixelFont.SMALL.width(name) <= avail) {
            PixelFont.SMALL.draw(c, name, x0, 12, color);
            return;
        }
        // two lines: break at the last space that fits
        String first = name, second = "";
        for (int i = name.length() - 1; i > 0; i--) {
            if (name.charAt(i) == ' ' && PixelFont.SMALL.width(name.substring(0, i)) <= avail) {
                first = name.substring(0, i);
                second = name.substring(i + 1);
                break;
            }
        }
        PixelFont.SMALL.draw(c, fit(first, avail), x0, 9, color);
        PixelFont.SMALL.draw(c, fit(second, avail), x0, 15, color);
    }

    private static String fit(String s, int avail) {
        if (PixelFont.SMALL.width(s) <= avail) return s;
        String t = s;
        while (t.length() > 1 && PixelFont.SMALL.width(t + "..") > avail) t = t.substring(0, t.length() - 1);
        return t.trim() + "..";
    }

    // 7x7 type symbols (our own): '1' = symbol color, '2' = accent (cut-out)
    private static final Map<Character, String[]> GLYPHS = Map.ofEntries(
            Map.entry('R', new String[]{"0010000", "0011000", "0111010", "0111110", "1111111", "1112111", "0111110"}),
            Map.entry('W', new String[]{"0001000", "0001000", "0011100", "0111110", "0121110", "0111110", "0011100"}),
            Map.entry('G', new String[]{"0000111", "0011111", "0111121", "0111210", "1112100", "1121000", "1000000"}),
            Map.entry('L', new String[]{"0000110", "0001100", "0011000", "0111110", "0001100", "0011000", "0110000"}),
            Map.entry('P', new String[]{"0000000", "0011100", "0111110", "1112111", "0111110", "0011100", "0000000"}),
            Map.entry('F', new String[]{"0110110", "1111111", "1212121", "1111111", "1111110", "0111110", "0011100"}),
            Map.entry('D', new String[]{"0011110", "0111000", "1110000", "1110000", "1110000", "0111000", "0011110"}),
            Map.entry('M', new String[]{"0011100", "0111110", "1112111", "1122211", "1112111", "0111110", "0011100"}),
            Map.entry('N', new String[]{"0001000", "0001000", "0011100", "1111111", "0011100", "0001000", "0001000"}),
            Map.entry('Y', new String[]{"0110110", "1111111", "1111111", "1111111", "0111110", "0011100", "0001000"}),
            Map.entry('C', new String[]{"0001000", "0011100", "1111111", "0111110", "0011100", "0110110", "1100011"}));

    private static void glyph(Canvas c, char type, int x, int y, int scale, int color, int accent) {
        String[] g = GLYPHS.getOrDefault(type, GLYPHS.get('C'));
        for (int gy = 0; gy < 7; gy++)
            for (int gx = 0; gx < 7; gx++) {
                char ch = g[gy].charAt(gx);
                if (ch == '0') continue;
                c.fill(x + gx * scale, y + gy * scale, x + (gx + 1) * scale, y + (gy + 1) * scale, ch == '1' ? color : accent);
            }
    }

    /** Round type badge (name bar, attack costs). */
    private static void badge(Canvas c, float cx, float cy, char type, float rad) {
        int col = typeColor(type);
        c.disc(cx, cy, rad + 0.8f, Canvas.darken(col, 0.45f));
        c.disc(cx, cy, rad, col);
        if (rad >= 5) {
            boolean light = Canvas.luma(col) > 190;
            glyph(c, type, Math.round(cx - 3.5f), Math.round(cy - 3.5f), 1, light ? 0xFF4A4A55 : 0xFFFFFFFF, col);
        }
    }

    /** Art window background: sky gradient, glow, sparkles and (for standing shapes) a floor. */
    private static void scene(Canvas c, int x0, int y0, int x1, int y1, int accent, boolean pokemon, boolean grounded, Random r) {
        int sky = Canvas.lighten(accent, pokemon ? 0.62f : 0.72f), low = Canvas.lighten(accent, pokemon ? 0.2f : 0.4f);
        c.gradientV(x0, y0, x1, y1, sky, low);
        float cx = (x0 + x1) / 2f, cy = (y0 + y1) / 2f;
        for (int k = 5; k >= 1; k--) c.disc(cx, cy, 8 + k * 6, Canvas.alpha(0xFFFFFFFF, 0.05f));
        int n = 6 + r.nextInt(9);
        for (int i = 0; i < n; i++) {
            int sx = x0 + r.nextInt(x1 - x0), sy = y0 + r.nextInt(Math.max(1, (y1 - y0) * 2 / 3));
            c.set(sx, sy, 0xC0FFFFFF);
            if (r.nextInt(3) == 0) {
                c.set(sx - 1, sy, 0x60FFFFFF);
                c.set(sx + 1, sy, 0x60FFFFFF);
                c.set(sx, sy - 1, 0x60FFFFFF);
                c.set(sx, sy + 1, 0x60FFFFFF);
            }
        }
        if (grounded) {
            c.gradientV(x0, y1 - 12, x1, y1, Canvas.darken(low, 0.1f), Canvas.darken(low, 0.35f));
            c.fill(x0, y1 - 12, x1, y1 - 11, Canvas.alpha(Canvas.lighten(low, 0.4f), 0.6f));
        }
    }

    /** Draws the silhouette grid scaled x3: glowing outline, dark body with a rim light, bright eyes. */
    private static void silhouette(Canvas c, Silhouette s, int ox, int oy, int base, boolean redEyes) {
        final int S = 3;
        int body = Canvas.mix(base, 0xFF0D0D14, 0.82f), rim = Canvas.mix(base, 0xFF0D0D14, 0.6f);
        int aura = Canvas.alpha(Canvas.lighten(base, 0.8f), 0.85f);
        if (s.grounded) { // contact shadow
            int minX = Silhouette.GW, maxX = 0;
            for (int x = 0; x < Silhouette.GW; x++) if (s.at(x, Silhouette.GH - 1)) { minX = Math.min(minX, x); maxX = Math.max(maxX, x); }
            if (maxX >= minX) {
                float cx = ox + (minX + maxX + 1) * S / 2f, half = (maxX - minX + 1) * S / 2f + 6;
                for (int y = -2; y <= 2; y++)
                    for (int x = Math.round(cx - half); x <= Math.round(cx + half); x++) {
                        float dx = (x - cx) / half, dy = y / 2.5f;
                        if (dx * dx + dy * dy <= 1) c.set(x, oy + Silhouette.GH * S - 1 + y, 0x40000000);
                    }
            }
        }
        // outline cells stay inside the art window: one extra column on each side, no extra row (the frame is there)
        for (int y = 0; y < Silhouette.GH; y++)
            for (int x = -1; x <= Silhouette.GW; x++) {
                if (s.at(x, y)) continue;
                boolean near = false;
                for (int dy = -1; dy <= 1 && !near; dy++) for (int dx = -1; dx <= 1; dx++) if (s.at(x + dx, y + dy)) { near = true; break; }
                if (near) c.fill(ox + x * S, oy + y * S, ox + (x + 1) * S, oy + (y + 1) * S, aura);
            }
        for (int y = 0; y < Silhouette.GH; y++)
            for (int x = 0; x < Silhouette.GW; x++) {
                if (!s.at(x, y)) continue;
                c.fill(ox + x * S, oy + y * S, ox + (x + 1) * S, oy + (y + 1) * S, body);
                if (!s.at(x, y - 1)) c.fill(ox + x * S, oy + y * S, ox + (x + 1) * S, oy + y * S + 1, rim);
                if (!s.at(x - 1, y)) c.fill(ox + x * S, oy + y * S, ox + x * S + 1, oy + (y + 1) * S, rim);
            }
        int eye = redEyes ? 0xFFFF4A4A : 0xFFFFF6C8;
        for (int[] e : s.eyes) {
            if (!s.at(e[0], e[1])) continue; // an eye outside the body would float in the air
            int ex = ox + e[0] * S, ey = oy + e[1] * S;
            c.fill(ex, ey, ex + S, ey + S, eye);
            c.set(ex + 1, ey + 1, 0xFFFFFFFF);
        }
    }

    /** One or two attacks: energy cost, a "name" bar, two lines of "text" and the damage. */
    private static void attacks(Canvas c, int tc, String hp, Random r) {
        int maxDmg = 12;
        try {
            if (!hp.isEmpty()) maxDmg = Math.max(2, Math.min(28, Integer.parseInt(hp) / 10));
        } catch (NumberFormatException ignored) {}
        int n = r.nextInt(3) == 0 ? 1 : 2;
        int y = n == 1 ? 124 : 114;
        for (int a = 0; a < n; a++) {
            int cost = 1 + r.nextInt(3);
            for (int i = 0; i < cost; i++) {
                int col = i == 0 || r.nextBoolean() ? tc : COLORLESS;
                c.disc(17.5f + i * 8, y + 3.5f, 3.6f, Canvas.darken(col, 0.45f));
                c.disc(17.5f + i * 8, y + 3.5f, 2.8f, col);
            }
            int nx = 14 + cost * 8 + 4;
            c.pill(nx, y + 1, nx + 26 + r.nextInt(30), y + 6, Canvas.alpha(INK, 0.85f));
            String dmg = String.valueOf(10 * (1 + r.nextInt(maxDmg)));
            PixelFont.BIG.draw(c, dmg, W - 16 - PixelFont.BIG.width(dmg), y, INK);
            c.fill(14, y + 11, 14 + 70 + r.nextInt(46), y + 13, Canvas.alpha(INK, 0.3f));
            if (r.nextBoolean()) c.fill(14, y + 16, 14 + 30 + r.nextInt(60), y + 18, Canvas.alpha(INK, 0.3f));
            y += 26;
            if (a < n - 1) c.fill(14, y - 4, W - 14, y - 3, Canvas.alpha(INK, 0.18f));
        }
        // bottom row: weakness / resistance / retreat as little dots
        int by = 171;
        c.fill(14, by - 3, W - 14, by - 2, Canvas.alpha(INK, 0.18f));
        for (int i = 0; i < 3; i++) {
            int x = 22 + i * 40;
            c.fill(x - 8, by + 1, x + 2, by + 3, Canvas.alpha(INK, 0.35f));
            if (i != 1 || r.nextBoolean()) c.disc(x + 7.5f, by + 2, 2.6f, i == 2 ? COLORLESS : Canvas.darken(tc, 0.1f));
        }
    }

    /** Trainer kind pills and lines of "rules text". */
    private static void trainerText(Canvas c, char kind, Random r) {
        int x = 12, y = 110;
        String tr = label("trainer", "TRAINER");
        int w = PixelFont.SMALL.width(tr) + 6;
        c.pill(x, y, x + w, y + 9, 0xFF4A4F5A);
        PixelFont.SMALL.draw(c, tr, x + 3, y + 2, 0xFFFFFFFF);
        String sub = switch (kind) {
            case 'S' -> label("supporter", "SUPPORTER");
            case 'I' -> label("item", "ITEM");
            case 'T' -> label("tool", "POKEMON TOOL");
            case 'A' -> label("stadium", "STADIUM");
            default -> "";
        };
        if (!sub.isEmpty()) {
            int sx = x + w + 3, sw = PixelFont.SMALL.width(sub) + 6;
            c.pill(sx, y, sx + sw, y + 9, kindColor(kind));
            PixelFont.SMALL.draw(c, sub, sx + 3, y + 2, 0xFFFFFFFF);
        }
        int lines = 4 + r.nextInt(3);
        for (int i = 0; i < lines; i++) {
            int ly = 126 + i * 8;
            int lw = i == lines - 1 ? 30 + r.nextInt(40) : 92 + r.nextInt(24);
            c.fill(16, ly, 16 + lw, ly + 3, Canvas.alpha(INK, 0.35f));
        }
    }

    /**
     * Energy: a big orb with the type symbol. Its center (72, 99) and radius (32 px) match where the duel screen crops
     * the energy icon from basic Energy cards (u 0.5 / v 0.4928, radius 0.226 x 0.1625 of the card).
     */
    private static void energy(Canvas c, char type, Random r) {
        int tc = EnergyGlyphs.color(type); // 2.2.0: same colours and symbols as the generated Energy packs
        c.fill(12, 23, W - 12, 178, Canvas.darken(GREY, 0.45f));
        c.gradientV(13, 24, W - 13, 177, Canvas.lighten(tc, 0.7f), Canvas.lighten(tc, 0.3f));
        float cx = 72, cy = 99;
        for (int k = 0; k < 12; k++) { // rays
            double a = k * Math.PI / 6 + r.nextFloat() * 0.2;
            for (int d = 36; d < 70; d++) {
                int x = Math.round(cx + (float) Math.cos(a) * d), y = Math.round(cy + (float) Math.sin(a) * d);
                if (x > 13 && x < W - 13 && y > 24 && y < 177) c.set(x, y, 0x50FFFFFF);
            }
        }
        // 2.2.0: the round Energy logo shared with the Energy packs (EnergyGlyphs), white rim included
        EnergyGlyphs.emblem(c, cx, cy, 33.5f, type, true);
        String en = label("energy", "ENERGY");
        int w = PixelFont.SMALL.width(en) + 6;
        c.pill(Math.round(cx - w / 2f), 162, Math.round(cx + w / 2f), 171, 0xFF4A4F5A);
        PixelFont.SMALL.draw(c, en, Math.round(cx - w / 2f) + 3, 164, 0xFFFFFFFF);
    }
}
