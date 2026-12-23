package dev.masterball.api.client.images;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.LongSupplier;
import java.util.regex.Pattern;

/**
 * art: the on-disk cache of the official art, &lt;game&gt;/masterball/art (2.0 art contract, section 3.3). Pure Java (no
 * Minecraft class) so the selftest can check the cap eviction on a dedicated server.
 * <pre>
 * cards/&lt;set&gt;/&lt;leaf&gt;.png
 * packs/&lt;set&gt;/sealed_&lt;pack&gt;.png, riped_&lt;pack&gt;.png
 * products/&lt;set&gt;/&lt;productKey&gt;.png
 * index.json   {"format":1,"sources":"&lt;ArtSources.version&gt;","sets":{"&lt;set&gt;":{"lastUsed":ms,"bytes":n,"complete":bool,
 *               "dead":{"&lt;key&gt;":["&lt;url&gt;"]},"failed":{"&lt;key&gt;":untilMs},"logo":["booster_pack"],"dims":{"products/etb":[w,h]}}}}
 * .tmp/        files being written (moved into place atomically)
 * </pre>
 * Names are checked ({@link #safeName}) so nothing is ever written or deleted outside the root. Files on disk are listed once
 * per kind and set ({@link #has}) and the listing is updated by {@link #write}.
 */
public final class ArtCache {
    public static final List<String> KINDS = List.of("cards", "packs", "products");
    private static final Pattern SAFE = Pattern.compile("[A-Za-z0-9_][A-Za-z0-9_.\\-]{0,127}");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();
    private static final long MINUTE = 60_000;

    static final class Index {
        int format = 1;
        String sources = "";
        Map<String, SetEntry> sets = new TreeMap<>();
    }

    static final class SetEntry {
        long lastUsed;
        long bytes;
        boolean complete;
        Map<String, List<String>> dead = new TreeMap<>();
        Map<String, Long> failed = new TreeMap<>();
        List<String> logo = new ArrayList<>();
        Map<String, int[]> dims = new TreeMap<>();

        void fix() {
            if (dead == null) dead = new TreeMap<>();
            if (failed == null) failed = new TreeMap<>();
            if (logo == null) logo = new ArrayList<>();
            if (dims == null) dims = new TreeMap<>();
        }
    }

    private final Path root;
    private final LongSupplier clock;
    private Index index = new Index();
    /** "kind/set" -> file names in that folder. */
    private final Map<String, Set<String>> listing = new ConcurrentHashMap<>();
    private final Set<String> usedThisSession = ConcurrentHashMap.newKeySet();
    private final AtomicLong tmpCounter = new AtomicLong();
    private volatile boolean dirty;
    private long lastSave;
    /** 1.2.1: ArtSources version the index had before {@link #load} switched it ("" = none / new cache), null = same. */
    private String previousSources;

    public ArtCache(Path root, LongSupplier clock) {
        this.root = root;
        this.clock = clock;
    }

    public Path root() {
        return root;
    }

    public static boolean safeName(String s) {
        return s != null && SAFE.matcher(s).matches() && !s.contains("..");
    }

    private static boolean safeKind(String kind) {
        return KINDS.contains(kind);
    }

    /** null when a part is not a safe name. */
    public Path file(String kind, String set, String name) {
        if (!safeKind(kind) || !safeName(set) || !safeName(name)) return null;
        return root.resolve(kind).resolve(set).resolve(name);
    }

    // ------------------------------------------------------------------ index

    /** Reads index.json; a different ArtSources version forgets dead URLs and failures (the URL list changed). */
    public synchronized void load(String sourcesVersion) {
        try {
            Files.createDirectories(root.resolve(".tmp"));
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(root.resolve(".tmp"))) {
                for (Path p : ds) Files.deleteIfExists(p); // leftovers of a crash mid-write
            }
        } catch (IOException ignored) {}
        Index read = null;
        Path f = root.resolve("index.json");
        try {
            if (Files.isRegularFile(f)) read = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), Index.class);
        } catch (Exception ignored) {} // a broken index is rebuilt from the files
        index = read == null || read.sets == null ? new Index() : read;
        for (SetEntry e : index.sets.values()) if (e != null) e.fix();
        index.sets.values().removeIf(java.util.Objects::isNull);
        String v = sourcesVersion == null ? "" : sourcesVersion;
        previousSources = v.equals(index.sources) ? null : (index.sources == null ? "" : index.sources);
        if (!v.equals(index.sources)) {
            for (SetEntry e : index.sets.values()) {
                e.dead.clear();
                e.failed.clear();
                e.logo.clear();
                e.complete = false;
            }
            index.sources = v;
            dirty = true;
        }
        listing.clear();
    }

    /**
     * Recounts the bytes of every set folder on disk (startup, art thread). Sets only on disk get an entry. art: empty or
     * truncated PNGs are deleted on the way (see {@link #validPng}); returns how many.
     */
    public int scanAll() {
        removedCorrupt = 0;
        Set<String> sets = new HashSet<>();
        for (String kind : KINDS) {
            Path dir = root.resolve(kind);
            if (!Files.isDirectory(dir)) continue;
            try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
                for (Path p : ds) if (Files.isDirectory(p) && safeName(p.getFileName().toString())) sets.add(p.getFileName().toString());
            } catch (IOException ignored) {}
        }
        for (String set : sets) {
            long b = 0;
            for (String kind : KINDS) b += folderBytes(root.resolve(kind).resolve(set));
            synchronized (this) {
                SetEntry e = entry(set);
                if (e.bytes != b) {
                    e.bytes = b;
                    dirty = true;
                }
            }
        }
        synchronized (this) {
            // entries whose folders are gone (deleted by hand)
            if (index.sets.keySet().removeIf(s -> !sets.contains(s) && index.sets.get(s).bytes > 0)) dirty = true;
        }
        if (removedCorrupt > 0) listing.clear(); // art: a listing built meanwhile may name a deleted file
        return removedCorrupt;
    }

    /** art: corrupt files deleted by the last {@link #scanAll}. */
    private int removedCorrupt;

    private long folderBytes(Path dir) {
        if (!Files.isDirectory(dir)) return 0;
        long b = 0;
        try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir)) {
            for (Path p : ds) {
                try {
                    if (!Files.isRegularFile(p)) continue;
                    // art: a PNG cut short by a crash or power loss would be "on disk" forever and show as the missing
                    // texture; deleted here, so it is downloaded again
                    if (p.getFileName().toString().endsWith(".png") && !validPng(p)) {
                        Files.deleteIfExists(p);
                        removedCorrupt++;
                        continue;
                    }
                    b += Files.size(p);
                } catch (IOException ignored) {}
            }
        } catch (IOException ignored) {}
        return b;
    }

    private static final byte[] PNG_MAGIC = {(byte) 0x89, 'P', 'N', 'G', '\r', '\n', 0x1A, '\n'};
    private static final byte[] IEND = {'I', 'E', 'N', 'D'};

    /** art: PNG signature at the start and the IEND chunk at the end (cheap: 8 + 12 bytes read). */
    static boolean validPng(Path p) {
        try (java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(p, java.nio.file.StandardOpenOption.READ)) {
            long size = ch.size();
            if (size < PNG_MAGIC.length + 12) return false;
            java.nio.ByteBuffer head = java.nio.ByteBuffer.allocate(PNG_MAGIC.length);
            while (head.hasRemaining() && ch.read(head, head.position()) > 0) {}
            if (!java.util.Arrays.equals(head.array(), PNG_MAGIC)) return false;
            java.nio.ByteBuffer tail = java.nio.ByteBuffer.allocate(12); // length(4) "IEND" crc(4)
            while (tail.hasRemaining() && ch.read(tail, size - 12 + tail.position()) > 0) {}
            return java.util.Arrays.equals(java.util.Arrays.copyOfRange(tail.array(), 4, 8), IEND);
        } catch (IOException e) {
            return true; // unreadable now (locked...): not proof of corruption, keep it
        }
    }

    private SetEntry entry(String set) {
        return index.sets.computeIfAbsent(set, s -> new SetEntry());
    }

    /** Writes index.json now if anything changed (atomic). */
    public void save() {
        String json;
        synchronized (this) {
            if (!dirty) return;
            dirty = false;
            lastSave = clock.getAsLong();
            json = GSON.toJson(index);
        }
        try {
            Files.createDirectories(root.resolve(".tmp"));
            Path tmp = root.resolve(".tmp").resolve("index." + tmpCounter.incrementAndGet() + ".json");
            Files.writeString(tmp, json, StandardCharsets.UTF_8);
            move(tmp, root.resolve("index.json"));
        } catch (IOException e) {
            dirty = true;
        }
    }

    /** Saves at most every 10 s (called after each image). */
    public void saveSoon() {
        boolean due;
        synchronized (this) {
            due = dirty && clock.getAsLong() - lastSave > 10_000;
        }
        if (due) save();
    }

    public synchronized void dead(String set, String key, String url) {
        List<String> l = entry(set).dead.computeIfAbsent(key, k -> new ArrayList<>());
        if (!l.contains(url)) {
            l.add(url);
            dirty = true;
        }
    }

    public synchronized boolean isDead(String set, String key, String url) {
        SetEntry e = index.sets.get(set);
        List<String> l = e == null ? null : e.dead.get(key);
        return l != null && l.contains(url);
    }

    public synchronized void failed(String set, String key, long untilMs) {
        entry(set).failed.put(key, untilMs);
        dirty = true;
    }

    /** The key failed and must not be tried before the returned time (0 = never failed or expired). */
    public synchronized long failedUntil(String set, String key) {
        SetEntry e = index.sets.get(set);
        Long t = e == null ? null : e.failed.get(key);
        if (t == null) return 0;
        if (t <= clock.getAsLong()) {
            e.failed.remove(key);
            dirty = true;
            return 0;
        }
        return t;
    }

    public synchronized int failedCount(String set) {
        SetEntry e = index.sets.get(set);
        if (e == null) return 0;
        long now = clock.getAsLong();
        int n = 0;
        for (long t : e.failed.values()) if (t > now) n++;
        return n;
    }

    public synchronized void clearFailed(String set) {
        SetEntry e = index.sets.get(set);
        if (e != null && !e.failed.isEmpty()) {
            e.failed.clear();
            dirty = true;
        }
    }

    public synchronized void logo(String set, String key, boolean logo) {
        List<String> l = entry(set).logo;
        if (logo ? !l.contains(key) && l.add(key) : l.remove(key)) dirty = true;
    }

    public synchronized boolean isLogo(String set, String key) {
        SetEntry e = index.sets.get(set);
        return e != null && e.logo.contains(key);
    }

    public synchronized void dims(String set, String kindKey, int w, int h) {
        entry(set).dims.put(kindKey, new int[]{w, h});
        dirty = true;
    }

    /** {width, height} of a written image ("products/etb"), or null. */
    public synchronized int[] dims(String set, String kindKey) {
        SetEntry e = index.sets.get(set);
        int[] d = e == null ? null : e.dims.get(kindKey);
        return d == null || d.length < 2 ? null : d.clone();
    }

    public synchronized void complete(String set, boolean complete) {
        SetEntry e = entry(set);
        if (e.complete != complete) {
            e.complete = complete;
            dirty = true;
        }
    }

    /** The set was shown or downloaded: lastUsed (written at most once a minute) and protected from eviction this session. */
    public void touch(String set) {
        usedThisSession.add(set);
        synchronized (this) {
            SetEntry e = entry(set);
            long now = clock.getAsLong();
            if (now - e.lastUsed >= MINUTE) {
                e.lastUsed = now;
                dirty = true;
            }
        }
    }

    /**
     * art: an image of the set was served or drawn: protected from eviction this session and lastUsed refreshed (at most
     * once a minute), without creating an index entry for a set that has nothing in the cache.
     */
    public void touchIfKnown(String set) {
        usedThisSession.add(set);
        synchronized (this) {
            SetEntry e = index.sets.get(set);
            long now = clock.getAsLong();
            if (e != null && now - e.lastUsed >= MINUTE) {
                e.lastUsed = now;
                dirty = true;
            }
        }
    }

    public synchronized long bytes(String set) {
        SetEntry e = index.sets.get(set);
        return e == null ? 0 : e.bytes;
    }

    public synchronized long totalBytes() {
        long b = 0;
        for (SetEntry e : index.sets.values()) b += e.bytes;
        return b;
    }

    public synchronized List<String> knownSets() {
        return new ArrayList<>(index.sets.keySet());
    }

    // ------------------------------------------------------------------ files

    private Set<String> listing(String kind, String set) {
        return listing.computeIfAbsent(kind + "/" + set, k -> {
            Set<String> names = ConcurrentHashMap.newKeySet();
            Path dir = safeKind(kind) && safeName(set) ? root.resolve(kind).resolve(set) : null;
            if (dir != null && Files.isDirectory(dir)) {
                try (DirectoryStream<Path> ds = Files.newDirectoryStream(dir, "*.png")) {
                    for (Path p : ds) names.add(p.getFileName().toString());
                } catch (IOException ignored) {}
            }
            return names;
        });
    }

    /** Is &lt;kind&gt;/&lt;set&gt;/&lt;name&gt; on disk (cached listing)? */
    public boolean has(String kind, String set, String name) {
        return safeKind(kind) && safeName(set) && listing(kind, set).contains(name);
    }

    public int count(String kind, String set) {
        return safeKind(kind) && safeName(set) ? listing(kind, set).size() : 0;
    }

    public interface FileWriter {
        void write(Path tmp) throws IOException;
    }

    /** Writes through .tmp and an atomic move; updates the listing and the set's bytes. Returns the final path. */
    public Path write(String kind, String set, String name, FileWriter w) throws IOException {
        Path out = file(kind, set, name);
        if (out == null) throw new IOException("unsafe art path " + kind + "/" + set + "/" + name);
        Path tmpDir = root.resolve(".tmp");
        Files.createDirectories(tmpDir);
        Path tmp = tmpDir.resolve(set + "." + name + "." + tmpCounter.incrementAndGet() + ".tmp");
        try {
            w.write(tmp);
            // art: flushed to the disk before the move, so a crash right after cannot leave an empty or cut file in place
            try (java.nio.channels.FileChannel ch = java.nio.channels.FileChannel.open(tmp, java.nio.file.StandardOpenOption.WRITE)) {
                ch.force(true);
            }
            long size = Files.size(tmp);
            long old = Files.isRegularFile(out) ? Files.size(out) : 0;
            Files.createDirectories(out.getParent());
            move(tmp, out);
            listing(kind, set).add(name);
            synchronized (this) {
                SetEntry e = entry(set);
                e.bytes = Math.max(0, e.bytes - old + size);
                dirty = true;
            }
            touch(set);
            return out;
        } finally {
            Files.deleteIfExists(tmp);
        }
    }

    private static void move(Path from, Path to) throws IOException {
        try {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (java.nio.file.AtomicMoveNotSupportedException e) {
            Files.move(from, to, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /**
     * 1.2.1: the ArtSources version this cache was made for before the last {@link #load} (an older jar), "" when the
     * index was new or had none; null when the version did not change.
     */
    public synchronized String previousSources() {
        return previousSources;
    }

    /**
     * 1.2.1: deletes one saved card image (its card was corrected, so the picture on disk may show another card) and
     * marks its set incomplete. Returns true when a file was deleted.
     */
    public boolean deleteCard(String set, String leaf) {
        Path f = file("cards", set, leaf + ".png");
        if (f == null) return false;
        long size;
        try {
            if (!Files.isRegularFile(f)) return false;
            size = Files.size(f);
            Files.delete(f);
        } catch (IOException e) {
            return false;
        }
        Set<String> l = listing.get("cards/" + set);
        if (l != null) l.remove(leaf + ".png");
        synchronized (this) {
            SetEntry e = index.sets.get(set);
            if (e != null) {
                e.bytes = Math.max(0, e.bytes - size);
                e.complete = false;
            }
            dirty = true;
        }
        return true;
    }

    /** Deletes the set's three folders and its index entry. */
    public void deleteSet(String set) {
        if (!safeName(set)) return;
        for (String kind : KINDS) {
            deleteTree(root.resolve(kind).resolve(set));
            listing.remove(kind + "/" + set);
        }
        synchronized (this) {
            if (index.sets.remove(set) != null) dirty = true;
        }
    }

    /** Deletes every image and the index (the root folder stays). */
    public void deleteAll() {
        for (String kind : KINDS) deleteTree(root.resolve(kind));
        listing.clear();
        synchronized (this) {
            index.sets.clear();
            dirty = true;
        }
        save();
    }

    private void deleteTree(Path dir) {
        if (!dir.normalize().startsWith(root.normalize()) || !Files.exists(dir)) return;
        try (var walk = Files.walk(dir)) {
            List<Path> all = new ArrayList<>(walk.toList());
            java.util.Collections.reverse(all);
            for (Path p : all) {
                try {
                    Files.deleteIfExists(p);
                } catch (IOException ignored) {}
            }
        } catch (IOException ignored) {}
    }

    /**
     * Cap: while the total is over capBytes, deletes whole sets by oldest lastUsed; sets used this session are never
     * deleted. capBytes &lt;= 0 = no cap. Returns the deleted sets.
     */
    public List<String> evict(long capBytes) {
        List<String> gone = new ArrayList<>();
        if (capBytes <= 0) return gone;
        while (true) {
            String victim = null;
            synchronized (this) {
                if (totalBytes() <= capBytes) break;
                long oldest = Long.MAX_VALUE;
                for (Map.Entry<String, SetEntry> e : index.sets.entrySet()) {
                    if (usedThisSession.contains(e.getKey()) || e.getValue().bytes <= 0) continue;
                    if (e.getValue().lastUsed < oldest) {
                        oldest = e.getValue().lastUsed;
                        victim = e.getKey();
                    }
                }
            }
            if (victim == null) break;
            deleteSet(victim);
            gone.add(victim);
        }
        if (!gone.isEmpty()) save();
        return gone;
    }

    /**
     * 1.2.2: the cache is almost at its cap. Fetching whole sets then only pushes other sets out, and those are fetched again
     * when they are looked at: from here on only the images really looked at are fetched.
     */
    static boolean nearCap(long bytes, long cap) {
        return cap > 0 && bytes >= cap / 10 * 9;
    }

    public boolean usedThisSession(String set) {
        return usedThisSession.contains(set);
    }

    /** Usable bytes on the cache's drive (-1 if unknown). */
    public long freeSpace() {
        try {
            Path p = root;
            while (p != null && !Files.exists(p)) p = p.getParent();
            return p == null ? -1 : Files.getFileStore(p).getUsableSpace();
        } catch (IOException e) {
            return -1;
        }
    }

    /** Selftests: a fresh view of the listings. */
    public void forgetListings() {
        listing.clear();
    }

    /** Debug text. */
    @Override
    public String toString() {
        Map<String, Long> b = new HashMap<>();
        synchronized (this) {
            for (Map.Entry<String, SetEntry> e : index.sets.entrySet()) b.put(e.getKey(), e.getValue().bytes);
        }
        return "ArtCache" + b.toString().toLowerCase(Locale.ROOT);
    }
}
