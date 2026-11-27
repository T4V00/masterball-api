package dev.masterball.api.client.images;

import dev.masterball.api.MasterballApi;
import dev.masterball.api.card.CardCatalog;

import java.nio.file.Files;

/**
 * Prepares in the background (low-priority thread) the downscaled versions of all card and pack images,
 * so there is no stutter the first time they are shown. Only processes those not yet in the cache; the first time
 * it takes a few minutes and afterwards it does nothing.
 */
public final class ImagePrewarmer {
    private static Thread thread;

    private ImagePrewarmer() {}

    public static synchronized void start() {
        if (thread != null && thread.isAlive()) return;
        thread = new Thread(ImagePrewarmer::run, "MasterBall image cache");
        thread.setDaemon(true);
        thread.setPriority(Thread.MIN_PRIORITY);
        thread.start();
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
    }

    private static int warm(String kind, String rel) {
        try {
            if (Files.isRegularFile(ImageSources.cachedPath(kind, rel)) || ImageSources.find(kind, rel) == null) return 0;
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
