package dev.masterball.api.client.images;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import dev.masterball.api.ApiConfig;
import dev.masterball.api.MasterballApi;
import dev.masterball.api.card.CardCatalog;
import dev.masterball.api.client.art.CardArt;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CancellationException;
import java.util.zip.ZipEntry;
import java.util.zip.ZipFile;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.toasts.SystemToast;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.ResourceLocation;

/**
 * Downloads the official card art, ONLY after the player agrees (first title screen prompt,
 * {@link OfficialArtPromptScreen}, or a "Download" button in an options screen calling {@link #requestDownload()}).
 *
 * <pre>
 * manifest.json = {"version": "2026-11-24", "folder": "PKMNTCGART", "totalSize": 3200000000, "cards": 11700, "packs": 140,
 *                  "files": [{"name": "masterball-images-1.zip", "url": "masterball-images-1.zip", "sha256": "...", "size": 123}]}
 * </pre>
 * Each bundle url is relative to the manifest (tools/build_image_bundles.py makes them, at most ~250 MB each). Each zip
 * holds cards/&lt;set&gt;/&lt;leaf&gt;.png, packs/&lt;set&gt;/&lt;file&gt;.png and optionally misc/card_back.png. They are
 * installed as a valid resource pack in &lt;game&gt;/resourcepacks/PKMNTCGART (pack.mcmeta +
 * assets/masterball/textures/...), which {@link ImageSources} reads directly: the player does not need to enable it.
 *
 * <p>Robustness: one background thread; HTTP Range resume of the .part files (kept in PKMNTCGART/.download); up to
 * {@value #MAX_RETRIES} retries per bundle with backoff; SHA-256 check; zip-slip-safe extraction of the expected paths
 * only; each zip is deleted once extracted; PKMNTCGART/masterball-art.json records the finished bundles and versions
 * so an interrupted download continues on the next launch (only if the player had said yes); a free-space check;
 * cancel support. A newer manifest version is only offered (status / toast), never downloaded by itself.
 *
 * <p>art (2.0 art contract): deprecated. The bundle is no longer offered: {@link #requestDownload()} now turns on the
 * on-demand official art ({@link OfficialArt}), {@link #shouldPrompt()} is always false and {@link #checkManifest()} does
 * nothing. An already installed PKMNTCGART keeps being read by {@link ImageSources} and can still be deleted.
 */
@Deprecated // art: replaced by OfficialArt (on-demand per-set download); kept to read / delete an installed PKMNTCGART
public final class ImageDownloader {
    /** MISSING is no longer used (0.2.1); kept for compatibility. */
    public enum State { IDLE, CHECKING, DOWNLOADING, EXTRACTING, DONE, MISSING, FAILED, CANCELLED, UNAVAILABLE, DELETING }

    public enum ManifestStatus { UNKNOWN, LOADING, OK, NOT_FOUND, ERROR }

    /** Folder inside resourcepacks. Constant on purpose: it is the only folder this class ever deletes. */
    public static final String FOLDER = "PKMNTCGART";
    /** Resource pack format of Minecraft 1.21.1. */
    public static final int PACK_FORMAT = 34;
    public static final String PACK_DESCRIPTION = "MasterBall Traders official card art (loaded automatically by MasterBall Traders API)";
    /** Values of ApiConfig.officialArtPrompt. */
    public static final String PROMPT_ASK = "ask", PROMPT_YES = "yes", PROMPT_NO = "no";

    private static final String K = "masterball.art_download.";
    private static final int MAX_RETRIES = 3;
    private static final long[] BACKOFF_MS = {3_000, 10_000, 30_000};
    private static final long MAX_ENTRY_BYTES = 64L << 20; // no single image is anywhere near this
    private static final long SPACE_MARGIN = 64L << 20;
    private static final String STATE_FILE = "masterball-art.json", PARTS_DIR = ".download";
    private static final ResourceLocation SAMPLE = ResourceLocation.fromNamespaceAndPath(MasterballApi.MOD_ID, "textures/cards/baseset/bs004.png");
    private static final Gson GSON = new GsonBuilder().setPrettyPrinting().create();

    record Bundle(String name, URL url, String sha256, long size) {}

    record Manifest(String version, long totalSize, int cards, int packs, List<Bundle> files) {}

    /** PKMNTCGART/masterball-art.json. */
    static final class Progress {
        /** Last version installed completely ("" = never). */
        String installedVersion = "";
        /** Version being downloaded ("" = none started). Different from installedVersion = a download is pending. */
        String target = "";
        /** Bundle name -> sha256 of the bundles already extracted. */
        Map<String, String> done = new LinkedHashMap<>();

        boolean pending() {
            return !target.isEmpty() && !target.equals(installedVersion);
        }
    }

    /** 404: the manifest (or a bundle) is not published. */
    static final class NotFoundException extends IOException {
        NotFoundException(String what) { super("HTTP 404: " + what); }
    }

    /** 416: the server does not accept the resume point. */
    static final class RangeException extends IOException {
        RangeException() { super("HTTP 416"); }
    }

    /** An error with a message for the player. */
    static final class PlayerException extends IOException {
        final Component text;

        PlayerException(Component text) {
            super(text.getString());
            this.text = text;
        }
    }

    private static volatile State state = State.IDLE;
    private static volatile Component detail = Component.empty();
    private static volatile float progress;
    @Nullable private static volatile Manifest manifest;
    private static volatile ManifestStatus manifestStatus = ManifestStatus.UNKNOWN;
    private static volatile String manifestError = "";
    @Nullable private static volatile Progress installed;
    private static volatile long freeSpace = -1;
    private static volatile boolean cancelRequested;
    @Nullable private static volatile HttpURLConnection activeConnection;
    private static volatile boolean promptHandled;
    /** start() has read the state file (the prompt waits for it). */
    private static volatile boolean ready;
    /** deleteInstalled() is running: reported as {@link State#DELETING} whatever the download thread last wrote. */
    private static volatile boolean deleting;
    private static volatile long lastCheck;
    private static volatile boolean updateToastShown;
    @Nullable private static Thread worker, checker;

    private ImageDownloader() {}

    // ------------------------------------------------------------------ paths

    /** &lt;game&gt;/resourcepacks/PKMNTCGART */
    public static Path packDir() {
        return ImageSources.gameDir().resolve("resourcepacks").resolve(FOLDER);
    }

    /** &lt;game&gt;/resourcepacks/PKMNTCGART/assets/masterball/textures (cards/, packs/, misc/card_back.png). */
    public static Path texturesDir() {
        return packDir().resolve("assets").resolve(MasterballApi.MOD_ID).resolve("textures");
    }

    private static Path partsDir() {
        return packDir().resolve(PARTS_DIR);
    }

    private static Path stateFile() {
        return packDir().resolve(STATE_FILE);
    }

    // ------------------------------------------------------------------ public API

    public static State state() { return deleting ? State.DELETING : state; }

    /** Download progress 0..1 (bytes of the bundles being downloaded in this run). */
    public static float progress() { return progress; }

    /** true while the download thread runs (checking, downloading, extracting). */
    public static synchronized boolean isRunning() {
        return worker != null && worker.isAlive();
    }

    /** Version of the art installed completely, or null. */
    @Nullable
    public static String installedVersion() {
        Progress p = installed;
        return p == null || p.installedVersion.isEmpty() ? null : p.installedVersion;
    }

    public static boolean isInstalled() {
        return installedVersion() != null;
    }

    /** A download was started and not finished (it resumes where it stopped). */
    public static boolean hasPartialDownload() {
        Progress p = installed;
        return p != null && p.pending();
    }

    /** Something was downloaded into resourcepacks/PKMNTCGART (complete or not). */
    public static boolean hasDownloadedFiles() {
        return installed != null;
    }

    /** Total size of the published art in bytes, or -1 if the manifest has not been read. */
    public static long availableSize() {
        Manifest m = manifest;
        return m == null ? -1 : m.totalSize();
    }

    /** Version of the published art, or null if the manifest has not been read. */
    @Nullable
    public static String availableVersion() {
        Manifest m = manifest;
        return m == null ? null : m.version();
    }

    /** The art is installed and the manifest has a different version. */
    public static boolean updateAvailable() {
        String have = installedVersion();
        Manifest m = manifest;
        return have != null && m != null && !m.version().equals(have);
    }

    public static ManifestStatus manifestStatus() { return manifestStatus; }

    /** Why the manifest could not be read (ERROR), empty otherwise. */
    public static String manifestError() { return manifestError; }

    /** Usable space on the drive of the game folder in bytes, or -1 if unknown (filled in by {@link #checkManifest()}). */
    public static long freeSpace() { return freeSpace; }

    /** The real download size if known, otherwise "about 3 GB". */
    public static Component sizeText() {
        long size = availableSize();
        return size > 0 ? Component.literal(formatSize(size)) : Component.translatable(K + "size_about");
    }

    public static String formatSize(long bytes) {
        if (bytes >= 1L << 30) return String.format(Locale.ROOT, "%.1f GB", bytes / (double) (1L << 30));
        return String.format(Locale.ROOT, "%d MB", Math.max(1, bytes >> 20));
    }

    /** One line describing the official art for options screens: not installed / downloading x% / installed vX / failed: reason. */
    public static Component status() {
        switch (state()) {
            case DELETING -> {
                return Component.translatable(K + "status.deleting");
            }
            case CHECKING, DOWNLOADING, EXTRACTING, FAILED -> {
                return detail;
            }
            case UNAVAILABLE -> {
                return Component.translatable(K + "status.unavailable");
            }
            case CANCELLED -> {
                return Component.translatable(K + "status.cancelled");
            }
            default -> {}
        }
        String have = installedVersion();
        if (have != null) {
            String next = availableVersion();
            return updateAvailable() && next != null ? Component.translatable(K + "status.update", have, next)
                    : Component.translatable(K + "status.installed", have);
        }
        Progress p = installed;
        if (p != null && p.pending()) {
            Manifest m = manifest;
            return Component.translatable(K + "status.partial", p.done.size(), m == null ? "?" : String.valueOf(m.files().size()));
        }
        return Component.translatable(K + "status.not_installed");
    }

    /** Short text for the main menu overlay, empty when there is nothing worth showing. */
    public static Component overlayStatus() {
        return switch (state()) {
            case CHECKING, DOWNLOADING, EXTRACTING, DELETING, FAILED, UNAVAILABLE -> status();
            default -> Component.empty(); // art: missing official images now show generated art while OfficialArt fetches them
        };
    }

    /** Should the first-launch question be shown now? (title screen; once per session) */
    @Deprecated
    public static boolean shouldPrompt() {
        if (true) return false; // art: the bundle question is gone (OfficialArt.promptIfNeeded asks instead)
        return ready && !promptHandled && !deleting && PROMPT_ASK.equals(prompt()) && !ApiConfig.INSTANCE.manifest().isEmpty()
                && !isInstalled() && !isRunning();
    }

    /** The question was shown this session (whatever the answer). */
    public static void markPrompted() {
        promptHandled = true;
    }

    /** "Ask me later": nothing is saved, the question comes back on the next launch. */
    public static void askLater() {
        promptHandled = true;
    }

    /** "No thanks": remembered in the config; the art can still be downloaded from the options. */
    public static void decline() {
        promptHandled = true;
        ApiConfig.INSTANCE.officialArtPrompt = PROMPT_NO;
        ApiConfig.save();
    }

    /**
     * The player agreed (prompt "Download" or an options button): remembered in the config, then download, resume or
     * update in the background. Render thread.
     */
    @Deprecated
    public static void requestDownload() {
        promptHandled = true;
        // art: the player agreed to official art: turn on the on-demand per-set download instead of the old 3 GB bundle
        OfficialArt.setConsent(OfficialArt.Consent.ALL);
    }

    /** Stops the running download. The .part files are kept, so "Download" resumes later. Render thread. */
    public static void cancel() {
        if (!isRunning()) return;
        cancelRequested = true;
        detail = Component.translatable(K + "status.cancelling");
        HttpURLConnection c = activeConnection;
        if (c != null) {
            Thread t = new Thread(c::disconnect, "MasterBall art cancel"); // unblocks a read in progress
            t.setDaemon(true);
            t.start();
        }
        // the player stopped it: do not resume by itself on the next launch
        if (PROMPT_YES.equals(prompt())) {
            ApiConfig.INSTANCE.officialArtPrompt = PROMPT_ASK;
            ApiConfig.save();
        }
        promptHandled = true;
    }

    /**
     * Deletes resourcepacks/PKMNTCGART (and nothing else): switches the cards back to original art, stops reading the
     * folder (also disables it if the player enabled it in the resource pack menu), reloads the resources and only then
     * deletes it in the background. Render thread.
     */
    public static void deleteInstalled() {
        if (deleting) return;
        Minecraft mc = Minecraft.getInstance();
        Thread running;
        synchronized (ImageDownloader.class) {
            running = worker;
        }
        cancel();
        promptHandled = true;
        ApiConfig.INSTANCE.officialArtPrompt = PROMPT_NO; // they removed it on purpose: do not ask again
        if (!OfficialArt.enabled()) CardArt.setMode(CardArt.Mode.ORIGINAL); // art: on-demand art keeps official mode
        ApiConfig.save();
        deleting = true;
        progress = 0;
        String packId = "file/" + FOLDER;
        if (mc.getResourcePackRepository().getSelectedIds().contains(packId)) {
            mc.getResourcePackRepository().removePack(packId);
            mc.options.resourcePacks.remove(packId);
            mc.options.incompatibleResourcePacks.remove(packId);
            mc.options.save();
        }
        ImageSources.setArtPackHidden(true);
        mc.reloadResourcePacks().whenComplete((v, err) -> {
            Thread t = new Thread(() -> {
                Exception failure = null;
                try {
                    if (running != null) running.join(60_000);
                    // Windows: a background reader (image cache) may still hold a file for a moment; try a few times
                    for (int attempt = 0; ; attempt++) {
                        try {
                            deleteTree(packDir());
                            break;
                        } catch (IOException e) {
                            if (attempt >= 4) throw e;
                            Thread.sleep(500L * (attempt + 1));
                        }
                    }
                    MasterballApi.LOGGER.info("Deleted {}", packDir());
                } catch (Exception e) {
                    failure = e;
                    MasterballApi.LOGGER.error("Could not delete {}", packDir(), e);
                }
                Exception f = failure;
                Progress read = readProgress();
                // the state file may be gone while other files remain: keep "Delete" available so it can be retried
                Progress left = read == null && f != null && Files.exists(packDir()) ? new Progress() : read;
                mc.execute(() -> {
                    installed = left;
                    deleting = false;
                    ImageSources.setArtPackHidden(false);
                    CardTextures.clearExistsCache();
                    if (f == null) {
                        state = State.IDLE;
                        detail = Component.empty();
                        SystemToast.add(mc.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                                Component.literal("MasterBall Traders API"), Component.translatable(K + "deleted.toast"));
                    } else {
                        state = State.FAILED;
                        detail = Component.translatable(K + "status.failed", reason(f));
                    }
                });
            }, "MasterBall art delete");
            t.setDaemon(true);
            t.start();
        });
    }

    // ------------------------------------------------------------------ startup and manifest

    /**
     * Game start: reads what is installed, checks the manifest in the background (only to show the size / offer
     * updates) and resumes a download the player had already agreed to. Never starts a new download by itself.
     */
    @Deprecated
    public static void start() {
        Thread t = new Thread(ImageDownloader::startup, "MasterBall art startup");
        t.setDaemon(true);
        t.start();
    }

    private static void startup() {
        installed = readProgress();
        Progress p = installed;
        if (true) { // art: only read what is installed (for "delete old bundle"); never resume or check the manifest
            if (p != null && !p.installedVersion.isEmpty()) state = State.DONE;
            ready = true;
            return;
        }
        String answer = prompt();
        if (PROMPT_YES.equals(answer) && p == null) {
            // they said yes before but the folder is gone (deleted by hand, or the download never started): ask again
            ApiConfig.INSTANCE.officialArtPrompt = PROMPT_ASK;
            ApiConfig.save();
            answer = PROMPT_ASK;
        }
        if (p != null && !p.installedVersion.isEmpty()) state = State.DONE;
        if (PROMPT_YES.equals(answer) && p != null && p.pending()) {
            MasterballApi.LOGGER.info("Resuming the official card art download ({} bundles already done)", p.done.size());
            startWorker();
        } else if (PROMPT_ASK.equals(answer) || p != null) {
            checkManifest();
        }
        ready = true;
    }

    /** Reads the manifest in the background if it is not known yet (small JSON; never downloads the art). */
    @Deprecated
    public static synchronized void checkManifest() {
        if (true) return; // art: no bundle manifest is fetched any more
        if (checker != null && checker.isAlive()) return;
        long now = System.currentTimeMillis();
        if (manifestStatus == ManifestStatus.OK || ApiConfig.INSTANCE.manifest().isEmpty() || now - lastCheck < 30_000) {
            if (freeSpace < 0) updateFreeSpaceAsync();
            return;
        }
        lastCheck = now;
        manifestStatus = ManifestStatus.LOADING;
        checker = new Thread(() -> {
            updateFreeSpace();
            try {
                Manifest m = fetchManifest(false);
                manifest = m;
                manifestStatus = ManifestStatus.OK;
                manifestError = "";
                offerUpdate(m);
            } catch (NotFoundException e) {
                manifestStatus = ManifestStatus.NOT_FOUND;
                MasterballApi.LOGGER.info("Official card art is not published yet ({})", e.getMessage());
            } catch (Exception e) {
                manifestError = reason(e);
                manifestStatus = ManifestStatus.ERROR;
                MasterballApi.LOGGER.warn("Could not read the card art manifest: {}", manifestError);
            }
        }, "MasterBall art manifest");
        checker.setDaemon(true);
        checker.start();
    }

    private static void updateFreeSpaceAsync() {
        Thread t = new Thread(ImageDownloader::updateFreeSpace, "MasterBall free space");
        t.setDaemon(true);
        t.start();
    }

    private static void updateFreeSpace() {
        try {
            Path rp = ImageSources.gameDir().resolve("resourcepacks");
            freeSpace = Files.getFileStore(Files.isDirectory(rp) ? rp : ImageSources.gameDir()).getUsableSpace();
        } catch (Exception ignored) {}
    }

    /** Installed art with an older version: a toast once per session; the options screen offers the update. */
    private static void offerUpdate(Manifest m) {
        String have = installedVersion();
        if (have == null || have.equals(m.version()) || updateToastShown || isRunning()) return;
        updateToastShown = true;
        Minecraft mc = Minecraft.getInstance();
        mc.execute(() -> SystemToast.add(mc.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                Component.literal("MasterBall Traders API"), Component.translatable(K + "update.toast")));
    }

    private static String prompt() {
        String p = ApiConfig.INSTANCE == null ? null : ApiConfig.INSTANCE.officialArtPrompt;
        if (PROMPT_YES.equalsIgnoreCase(p)) return PROMPT_YES;
        if (PROMPT_NO.equalsIgnoreCase(p)) return PROMPT_NO;
        return PROMPT_ASK;
    }

    // ------------------------------------------------------------------ download

    private static synchronized void startWorker() {
        if (worker != null && worker.isAlive()) return;
        if (deleting) return;
        cancelRequested = false;
        progress = 0;
        state = State.CHECKING;
        detail = Component.translatable(K + "status.checking");
        worker = new Thread(ImageDownloader::runDownload, "MasterBall art download");
        worker.setDaemon(true);
        worker.start();
    }

    private static void runDownload() {
        try {
            Manifest m;
            try {
                m = fetchManifest(true);
            } catch (NotFoundException e) {
                manifestStatus = ManifestStatus.NOT_FOUND;
                state = State.UNAVAILABLE;
                detail = Component.translatable(K + "status.unavailable");
                MasterballApi.LOGGER.info("Official card art is not published yet ({})", e.getMessage());
                return;
            }
            manifest = m;
            manifestStatus = ManifestStatus.OK;
            checkCancel();
            Path root = packDir(), parts = partsDir(), tex = texturesDir();
            Files.createDirectories(parts);
            Files.createDirectories(tex);
            writePackMeta(root);
            Progress p = readProgress();
            if (p == null) p = new Progress();
            boolean firstInstall = p.installedVersion.isEmpty();
            Set<String> names = new HashSet<>();
            List<Bundle> todo = new ArrayList<>();
            for (Bundle b : m.files()) {
                names.add(b.name());
                if (!b.sha256().equalsIgnoreCase(p.done.getOrDefault(b.name(), ""))) todo.add(b);
            }
            p.done.keySet().retainAll(names); // bundles no longer published
            p.target = m.version();
            writeProgress(p);
            installed = p;

            if (!todo.isEmpty()) {
                checkSpace(todo, !firstInstall);
                long total = 0, before = 0;
                for (Bundle b : todo) total += b.size();
                for (int i = 0; i < todo.size(); i++) {
                    Bundle b = todo.get(i);
                    Path part = download(b, i + 1, todo.size(), before, total);
                    state = State.EXTRACTING;
                    detail = Component.translatable(K + "status.extracting", i + 1, todo.size());
                    extract(part, tex);
                    p.done.put(b.name(), b.sha256());
                    writeProgress(p);
                    Files.deleteIfExists(part);
                    before += b.size();
                    progress = total > 0 ? (float) before / total : 1;
                }
            }
            p.installedVersion = m.version();
            writeProgress(p);
            installed = p;
            try {
                deleteTree(parts);
            } catch (IOException e) {
                MasterballApi.LOGGER.warn("Could not clean {}", parts, e);
            }
            progress = 1;
            state = State.DONE;
            detail = Component.empty();
            MasterballApi.LOGGER.info("Official card art {} installed in {}", m.version(), root);
            Minecraft.getInstance().execute(() -> onInstalled(firstInstall));
        } catch (CancellationException e) {
            cancelled();
        } catch (PlayerException e) {
            MasterballApi.LOGGER.error("Official card art download stopped: {}", e.getMessage());
            state = State.FAILED;
            detail = Component.translatable(K + "status.failed", e.text);
        } catch (Exception e) {
            if (cancelRequested) {
                cancelled();
                return;
            }
            MasterballApi.LOGGER.error("Could not download the official card art", e);
            state = State.FAILED;
            detail = Component.translatable(K + "status.failed", reason(e));
        } finally {
            activeConnection = null;
        }
    }

    private static void cancelled() {
        MasterballApi.LOGGER.info("Official card art download cancelled");
        state = State.CANCELLED;
        detail = Component.translatable(K + "status.cancelled");
    }

    /** Render thread, after a complete install: official art on (the player asked for it), rescan, reload. */
    private static void onInstalled(boolean firstInstall) {
        if (deleting) return; // the player deleted it meanwhile
        Minecraft mc = Minecraft.getInstance();
        ImageSources.refresh();
        if (firstInstall && CardArt.original()) CardArt.setMode(CardArt.Mode.OFFICIAL);
        else CardArt.refresh();
        ApiConfig.save();
        mc.reloadResourcePacks();
        ImagePrewarmer.start();
        SystemToast.add(mc.getToasts(), SystemToast.SystemToastId.PERIODIC_NOTIFICATION,
                Component.literal("MasterBall Traders API"), Component.translatable(K + "done.toast"));
    }

    private static void checkSpace(List<Bundle> todo, boolean update) throws IOException {
        long sum = 0, largest = 0;
        for (Bundle b : todo) {
            sum += b.size();
            largest = Math.max(largest, b.size());
        }
        // extracted images take about as much as the (uncompressed) zips, plus one zip on disk at a time;
        // an update mostly overwrites files that are already there
        long need = (update ? largest : sum) + largest + SPACE_MARGIN;
        long free = Files.getFileStore(packDir()).getUsableSpace();
        freeSpace = free;
        if (free < need)
            throw new PlayerException(Component.translatable(K + "error.no_space", formatSize(need), formatSize(free)));
    }

    /** Downloads (or resumes) one bundle into its .part file and checks its SHA-256, retrying on errors. */
    private static Path download(Bundle b, int index, int count, long before, long total) throws IOException {
        Path part = partsDir().resolve(safeName(b.name()) + "-" + b.sha256().substring(0, 12) + ".part");
        IOException last = null;
        for (int attempt = 0; attempt <= MAX_RETRIES; attempt++) {
            checkCancel();
            if (attempt > 0) {
                long wait = BACKOFF_MS[Math.min(attempt - 1, BACKOFF_MS.length - 1)];
                MasterballApi.LOGGER.warn("{}: attempt {} failed ({}), retrying in {} s", b.name(), attempt, reason(last), wait / 1000);
                detail = Component.translatable(K + "status.retrying", wait / 1000, attempt, MAX_RETRIES);
                sleep(wait);
            }
            state = State.DOWNLOADING;
            try {
                fetch(b, part, index, count, before, total);
                detail = Component.translatable(K + "status.verifying", index, count);
                if (sha256(part).equalsIgnoreCase(b.sha256())) return part;
                Files.deleteIfExists(part);
                last = new IOException(b.name() + ": SHA-256 mismatch");
            } catch (IOException e) {
                if (cancelRequested) throw new CancellationException();
                last = e;
            }
        }
        throw last;
    }

    private static void fetch(Bundle b, Path part, int index, int count, long before, long total) throws IOException {
        long have = Files.isRegularFile(part) ? Files.size(part) : 0;
        if (have > b.size()) {
            Files.delete(part);
            have = 0;
        }
        if (have == b.size()) return; // downloaded earlier, only needs checking
        HttpURLConnection c;
        try {
            c = open(b.url(), have, true);
        } catch (RangeException e) {
            Files.deleteIfExists(part);
            have = 0;
            c = open(b.url(), 0, true);
        }
        try {
            boolean append = false;
            if (have > 0) {
                if (c.getResponseCode() == HttpURLConnection.HTTP_PARTIAL) {
                    if (!rangeStartsAt(c, have)) { // unexpected answer: start this bundle again on the next attempt
                        Files.deleteIfExists(part);
                        throw new IOException(b.name() + ": unexpected Content-Range");
                    }
                    append = true;
                } else {
                    have = 0; // the server ignored the range: download it whole
                }
            }
            try (InputStream in = c.getInputStream();
                 OutputStream out = append ? Files.newOutputStream(part, StandardOpenOption.CREATE, StandardOpenOption.APPEND)
                         : Files.newOutputStream(part)) {
                byte[] buf = new byte[1 << 16];
                int n;
                long lastUpdate = 0;
                while ((n = in.read(buf)) > 0) {
                    checkCancel();
                    out.write(buf, 0, n);
                    have += n;
                    if (have > b.size()) throw new IOException(b.name() + ": larger than expected");
                    long now = System.currentTimeMillis();
                    if (now - lastUpdate > 100 || have == b.size()) {
                        lastUpdate = now;
                        float pr = total > 0 ? (float) (before + have) / total : 0;
                        progress = pr;
                        detail = Component.translatable(K + "status.downloading", String.format(Locale.ROOT, "%.0f", pr * 100),
                                index, count, (before + have) >> 20, total >> 20);
                    }
                }
            }
        } finally {
            activeConnection = null;
            c.disconnect();
        }
        if (have != b.size()) throw new IOException(b.name() + ": incomplete (" + have + "/" + b.size() + " bytes)");
    }

    private static boolean rangeStartsAt(HttpURLConnection c, long from) {
        String cr = c.getHeaderField("Content-Range"); // "bytes 1000-1999/2000"
        if (cr == null) return false;
        try {
            String s = cr.trim();
            if (s.startsWith("bytes")) s = s.substring(5).trim();
            return Long.parseLong(s.substring(0, s.indexOf('-')).trim()) == from;
        } catch (RuntimeException e) {
            return false;
        }
    }

    private static String sha256(Path f) throws IOException {
        MessageDigest sha;
        try {
            sha = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IOException(e);
        }
        try (InputStream in = Files.newInputStream(f)) {
            byte[] buf = new byte[1 << 16];
            int n;
            while ((n = in.read(buf)) > 0) {
                checkCancel();
                sha.update(buf, 0, n);
            }
        }
        return HexFormat.of().formatHex(sha.digest());
    }

    /** Extracts the expected image paths of a bundle into PKMNTCGART/assets/masterball/textures. */
    private static void extract(Path zip, Path dest) throws IOException {
        Path root = dest.toAbsolutePath().normalize();
        int written = 0, skipped = 0;
        try (ZipFile zf = new ZipFile(zip.toFile())) {
            Enumeration<? extends ZipEntry> entries = zf.entries();
            while (entries.hasMoreElements()) {
                checkCancel();
                ZipEntry e = entries.nextElement();
                if (e.isDirectory()) continue;
                String rel = entryPath(e.getName());
                Path out = rel == null ? null : root.resolve(rel).normalize();
                if (out == null || !out.startsWith(root) || out.equals(root)) { // nothing outside the textures folder
                    skipped++;
                    continue;
                }
                Files.createDirectories(out.getParent());
                // write next to it and rename, so the game never reads a half-written image
                Path tmp = out.resolveSibling(out.getFileName() + ".tmp");
                try (InputStream in = zf.getInputStream(e); OutputStream o = Files.newOutputStream(tmp)) {
                    byte[] buf = new byte[1 << 16];
                    long size = 0;
                    int n;
                    while ((n = in.read(buf)) > 0) {
                        size += n;
                        if (size > MAX_ENTRY_BYTES) throw new IOException(e.getName() + ": entry too large");
                        o.write(buf, 0, n);
                    }
                }
                if (replace(tmp, out)) written++;
                else skipped++;
            }
        }
        MasterballApi.LOGGER.info("{}: {} images installed, {} entries skipped", zip.getFileName(), written, skipped);
    }

    /**
     * Allowed zip entry -> path under textures/, or null: only cards/&lt;set&gt;/&lt;file&gt;.png,
     * packs/&lt;set&gt;/&lt;file&gt;.png and misc/card_back.png (removed TCG Pocket sets are skipped).
     */
    @Nullable
    static String entryPath(String name) {
        String n = name.replace('\\', '/');
        if (n.equals("misc/card_back.png")) return n;
        String[] seg = n.split("/", -1);
        if (seg.length != 3 || !(seg[0].equals("cards") || seg[0].equals("packs"))) return null;
        for (String s : seg) if (!safeSegment(s)) return null;
        if (!seg[2].toLowerCase(Locale.ROOT).endsWith(".png")) return null;
        if (CardCatalog.REMOVED_SETS.contains(seg[1])) return null; // TCG Pocket: removed since 0.9
        return n;
    }

    private static boolean safeSegment(String s) {
        if (s.isEmpty() || s.equals(".") || s.equals("..") || s.length() > 128 || s.endsWith(".") || s.endsWith(" ")) return false;
        for (int i = 0; i < s.length(); i++) {
            char ch = s.charAt(i);
            if (ch < 0x20 || ":*?\"<>|".indexOf(ch) >= 0) return false;
        }
        return true;
    }

    /** Moves tmp over out (atomically when possible). false if the file is locked and could not be replaced. */
    private static boolean replace(Path tmp, Path out) throws IOException {
        for (int i = 0; i < 3; i++) {
            try {
                Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                return true;
            } catch (IOException e) {
                try {
                    Files.move(tmp, out, StandardCopyOption.REPLACE_EXISTING);
                    return true;
                } catch (IOException e2) {
                    sleep(100); // Windows: the game may be reading that image right now
                }
            }
        }
        MasterballApi.LOGGER.warn("Could not replace {}", out);
        Files.deleteIfExists(tmp);
        return false;
    }

    private static void writePackMeta(Path root) throws IOException {
        JsonObject pack = new JsonObject();
        pack.addProperty("pack_format", PACK_FORMAT);
        pack.addProperty("description", PACK_DESCRIPTION);
        JsonObject o = new JsonObject();
        o.add("pack", pack);
        writeAtomic(root.resolve("pack.mcmeta"), GSON.toJson(o));
    }

    @Nullable
    private static Progress readProgress() {
        Path f = stateFile();
        if (!Files.isRegularFile(f)) return null;
        try {
            Progress p = GSON.fromJson(Files.readString(f, StandardCharsets.UTF_8), Progress.class);
            if (p == null) p = new Progress();
            if (p.installedVersion == null) p.installedVersion = "";
            if (p.target == null) p.target = "";
            if (p.done == null) p.done = new LinkedHashMap<>();
            else p.done = new LinkedHashMap<>(p.done);
            return p;
        } catch (Exception e) {
            MasterballApi.LOGGER.warn("{} is invalid; the art will be downloaded again if requested", f, e);
            return new Progress();
        }
    }

    private static void writeProgress(Progress p) throws IOException {
        writeAtomic(stateFile(), GSON.toJson(p));
    }

    private static void writeAtomic(Path f, String text) throws IOException {
        Files.createDirectories(f.getParent());
        Path tmp = f.resolveSibling(f.getFileName() + ".tmp");
        Files.writeString(tmp, text, StandardCharsets.UTF_8);
        try {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException e) {
            Files.move(tmp, f, StandardCopyOption.REPLACE_EXISTING);
        }
    }

    /** Deletes resourcepacks/PKMNTCGART (refuses any other folder). Links are removed, never followed. */
    private static void deleteTree(Path dir) throws IOException {
        Path art = packDir().toAbsolutePath().normalize();
        Path d = dir.toAbsolutePath().normalize();
        if (!d.startsWith(art)) throw new IOException("Refusing to delete " + d);
        if (!Files.exists(d, java.nio.file.LinkOption.NOFOLLOW_LINKS)) return;
        Files.walkFileTree(d, new SimpleFileVisitor<>() {
            @Override
            public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                Files.delete(file);
                return FileVisitResult.CONTINUE;
            }

            @Override
            public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                if (exc != null) throw exc;
                Files.delete(dir);
                return FileVisitResult.CONTINUE;
            }
        });
    }

    // ------------------------------------------------------------------ HTTP

    /** track = the download thread (its connection can be closed by {@link #cancel()}). */
    private static Manifest fetchManifest(boolean track) throws IOException {
        String url = ApiConfig.INSTANCE.manifest();
        if (url.isEmpty()) throw new NotFoundException("no manifest url");
        URI base;
        try {
            base = URI.create(url);
        } catch (IllegalArgumentException e) {
            throw new IOException("invalid manifestUrl: " + url);
        }
        HttpURLConnection c = open(checkedUrl(base), 0, track);
        String body;
        try (InputStream in = c.getInputStream()) {
            byte[] data = in.readNBytes(4 << 20);
            body = new String(data, StandardCharsets.UTF_8);
        } finally {
            if (track) activeConnection = null;
            c.disconnect();
        }
        try {
            JsonObject o = JsonParser.parseString(body).getAsJsonObject();
            String version = o.get("version").getAsString();
            List<Bundle> files = new ArrayList<>();
            Set<String> seen = new HashSet<>();
            long sum = 0;
            for (JsonElement e : o.getAsJsonArray("files")) {
                JsonObject f = e.getAsJsonObject();
                String name = f.get("name").getAsString();
                String sha = f.get("sha256").getAsString().toLowerCase(Locale.ROOT);
                long size = f.get("size").getAsLong();
                if (!sha.matches("[0-9a-f]{64}") || size <= 0 || !seen.add(name))
                    throw new IOException("bad entry for " + name);
                String rel = f.has("url") ? f.get("url").getAsString() : name;
                files.add(new Bundle(name, checkedUrl(base.resolve(rel)), sha, size));
                sum += size;
            }
            if (files.isEmpty()) throw new IOException("no files");
            long total = o.has("totalSize") ? o.get("totalSize").getAsLong() : sum;
            int cards = o.has("cards") ? o.get("cards").getAsInt() : 0;
            int packs = o.has("packs") ? o.get("packs").getAsInt() : 0;
            return new Manifest(version, total > 0 ? total : sum, cards, packs, List.copyOf(files));
        } catch (IOException | RuntimeException e) {
            throw new IOException("invalid manifest (" + e.getMessage() + ")", e);
        }
    }

    private static URL checkedUrl(URI uri) throws IOException {
        String scheme = uri.getScheme();
        if (scheme == null || !(scheme.equalsIgnoreCase("https") || scheme.equalsIgnoreCase("http")))
            throw new IOException("unsupported url " + uri);
        return uri.toURL();
    }

    /** GET (from a byte offset if from &gt; 0), following redirects by hand (GitHub sends releases to another host). */
    private static HttpURLConnection open(URL url, long from, boolean track) throws IOException {
        URL current = url;
        for (int hop = 0; hop < 8; hop++) {
            HttpURLConnection c = (HttpURLConnection) current.openConnection();
            c.setInstanceFollowRedirects(false);
            c.setConnectTimeout(15_000);
            c.setReadTimeout(60_000);
            c.setRequestProperty("User-Agent", "MasterBall-Traders-API");
            if (from > 0) c.setRequestProperty("Range", "bytes=" + from + "-");
            if (track) activeConnection = c;
            int code = c.getResponseCode();
            if (code >= 300 && code < 400 && code != 304) {
                String loc = c.getHeaderField("Location");
                c.disconnect();
                if (loc == null) throw new IOException("HTTP " + code + " without a location (" + current.getHost() + ")");
                try {
                    current = checkedUrl(URI.create(current.toString()).resolve(loc));
                } catch (IllegalArgumentException e) {
                    throw new IOException("bad redirect from " + current.getHost());
                }
                continue;
            }
            if (code == 404) {
                c.disconnect();
                throw new NotFoundException(current.getHost() + current.getPath());
            }
            if (code == 416) {
                c.disconnect();
                throw new RangeException();
            }
            if (code != 200 && code != 206) {
                c.disconnect();
                throw new IOException("HTTP " + code + " (" + current.getHost() + ")");
            }
            return c;
        }
        throw new IOException("too many redirects (" + url.getHost() + ")");
    }

    // ------------------------------------------------------------------ helpers

    private static void checkCancel() {
        if (cancelRequested) throw new CancellationException();
    }

    /** Sleeps in small steps so a cancel is noticed quickly. */
    private static void sleep(long ms) {
        long end = System.currentTimeMillis() + ms;
        while (System.currentTimeMillis() < end) {
            checkCancel();
            try {
                Thread.sleep(Math.min(250, Math.max(1, end - System.currentTimeMillis())));
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new CancellationException();
            }
        }
    }

    private static String safeName(String name) {
        return name.replaceAll("[^A-Za-z0-9._-]", "_");
    }

    private static String reason(@Nullable Throwable e) {
        if (e == null) return "?";
        return e.getMessage() == null ? e.getClass().getSimpleName() : e.getMessage();
    }
}
