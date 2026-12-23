package dev.masterball.api.client.images;

import dev.masterball.api.MasterballApi;
import dev.masterball.api.card.CardCatalog;
import dev.masterball.api.client.art.CardArt;
import dev.masterball.api.client.art.OriginalArt;

import java.nio.file.Files;

/**
 * Prepares in the background (low-priority thread) the downscaled versions of all card and pack images,
 * so there is no stutter the first time they are shown. Only processes those not yet in the cache; the first time
 * it takes a few minutes and afterwards it does nothing.
 *
 * <p>1.4.0: in original art mode it also saves the generated faces to OriginalArt's disk cache ({@link #startOriginal}
 * runs only that part again after a resource reload or a switch to original mode, e.g. for a new language).
 */
public final class ImagePrewarmer {
    private static Thread thread, originalThread;

    private ImagePrewarmer() {}

    public static synchronized void start() {
        if (thread != null && thread.isAlive()) return;
        thread = new Thread(ImagePrewarmer::run, "MasterBall image cache");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
    }

    /** Only the original faces (OriginalArt disk cache), if the mode is original. */
    public static synchronized void startOriginal() {
        if (!CardArt.original() || originalThread != null && originalThread.isAlive()) return;
        originalThread = new Thread(ImagePrewarmer::runOriginal, "MasterBall original art cache");
        originalThread.setDaemon(true);
        originalThread.setPriority(Thread.MIN_PRIORITY);
        originalThread.start();
    }

    private static void run() {
        int done = 0;
        long t0 = System.currentTimeMillis();
        try {
            for (CardCatalog.SetInfo s : CardCatalog.sets()) {
                done += warm("packs", s.id() + "/sealed_" + s.pack() + ".png");
                done += warm("packs", s.id() + "/riped_" + s.pack() + ".png");
                for (String leaf : s.cards().keySet()) done += warm("cards", s.id() + "/" + leaf + ".png");
            }
        } catch (Throwable e) {
            MasterballApi.LOGGER.warn("Image cache interrupted", e);
        }
        if (done > 0) MasterballApi.LOGGER.info("Image cache: {} images prepared in {} s", done, (System.currentTimeMillis() - t0) / 1000);
        runOriginal();
    }

    private static void runOriginal() {
        if (!CardArt.original()) return;
        long t0 = System.currentTimeMillis();
        try {
            int n = OriginalArt.prewarmDisk(CardArt::original);
            if (n > 0) MasterballApi.LOGGER.info("Original card art cache: {} faces saved in {} s", n, (System.currentTimeMillis() - t0) / 1000);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (Throwable e) {
            MasterballApi.LOGGER.warn("Original card art cache interrupted", e);
        }
    }

    private static int warm(String kind, String rel) {
        try {
            // source first: answered from the folder index (ImageSources), so a missing image costs no file check
            if (ImageSources.find(kind, rel) == null || Files.isRegularFile(ImageSources.cachedPath(kind, rel))) return 0;
            // art: OfficialArt's files are already at most 512 px tall: nothing to prepare (and no full read each launch)
            java.nio.file.Path src = ImageSources.findFile(kind, rel);
            if (src != null && src.startsWith(ImageSources.artCacheDir())) return 0;
            ImageResourcePack.load(kind, rel);
            Thread.sleep(2); // do not hog the disk or the CPU
            return 1;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return 0;
        } catch (Exception e) {
            return 0;
        }
    }
}
