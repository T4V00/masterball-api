package dev.masterball.api.client.images;

import java.util.Locale;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphics;
import net.minecraft.network.chat.Component;

/**
 * The official-art download progress bar, shared by the title screen, the in-game HUD and the mod options screen:
 * a framed bar with the percentage printed on it and the status line above.
 * art: it also shows the on-demand official art batch ({@link OfficialArt#progress()}) while it runs.
 */
public final class DownloadBar {
    private DownloadBar() {}

    /** True while there is a download/extraction to show. */
    public static boolean active() {
        if (OfficialArt.busy()) return true; // art
        ImageDownloader.State s = ImageDownloader.state();
        return s == ImageDownloader.State.DOWNLOADING || s == ImageDownloader.State.EXTRACTING || s == ImageDownloader.State.CHECKING;
    }

    /** Status line at (x, y) and, while downloading, a {@code w}-wide bar below it. Returns the height used. */
    public static int draw(GuiGraphics ctx, Font tr, Component status, int x, int y, int w) {
        int h = 0;
        if (status != null && !status.getString().isEmpty()) {
            ctx.drawString(tr, tr.substrByWidth(status, w).getString(), x, y, 0xFFFFE070);
            h += 11;
        }
        ImageDownloader.State s = ImageDownloader.state();
        boolean art = OfficialArt.busy();
        if (art || s == ImageDownloader.State.DOWNLOADING || s == ImageDownloader.State.EXTRACTING) {
            float p = Math.max(0f, Math.min(1f, art ? OfficialArt.progress() : ImageDownloader.progress()));
            int by = y + h, bh = 10;
            ctx.fill(x - 1, by - 1, x + w + 1, by + bh + 1, 0xFF1A1A1A); // frame
            ctx.fill(x, by, x + w, by + bh, 0xFF3A3A3A);                  // track
            ctx.fill(x, by, x + Math.round(w * p), by + bh, 0xFFFFB020);  // fill
            ctx.fill(x, by, x + Math.round(w * p), by + 2, 0xFFFFD970);   // highlight
            String pct = String.format(Locale.ROOT, "%.0f%%", p * 100);
            ctx.drawString(tr, pct, x + (w - tr.width(pct)) / 2, by + 1, 0xFF000000, false);
            h += bh + 3;
        }
        return h;
    }

    // 1.2.1: overall progress over every enabled set, under the per-set bar (totals() walks every set: cache it)
    private static OfficialArt.Totals cachedTotals;
    private static long totalsAt;

    private static OfficialArt.Totals totals() {
        long now = System.currentTimeMillis();
        if (cachedTotals == null || now - totalsAt > 2000) {
            try {
                cachedTotals = OfficialArt.totals();
            } catch (RuntimeException e) {
                cachedTotals = null;
            }
            totalsAt = now;
        }
        return cachedTotals;
    }

    /**
     * 1.2.1: is the overall bar drawn? Only while official art downloads and some sets are enabled: with none enabled
     * (allSets) the totals are those of every set, which would read as a misleading "All art: x/30000" while only
     * on-demand art is fetched.
     */
    private static boolean totalShown() {
        if (!OfficialArt.busy()) return false;
        OfficialArt.Totals t = totals();
        return t != null && t.total() > 0 && !t.allSets();
    }

    /** 1.2.1: in-game HUD bar width for a GUI {@code guiWidth} wide (MasterballApiClient's HUD callback uses the same). */
    public static int hudWidth(int guiWidth) {
        return Math.min(200, guiWidth / 3);
    }

    /** 1.2.1: right edge (GUI px, frame included) of the in-game HUD bars drawn at x = 4. */
    public static int hudRight(int guiWidth) {
        return 4 + hudWidth(guiWidth) + 1;
    }

    /**
     * 1.2.1: bottom edge (GUI px) of the in-game HUD status line + bars drawn from y = 4, 0 while nothing is drawn.
     * Cheap (no drawing; the totals are cached): lets other HUDs move out of the way. Counts the status line even when
     * it happens to be empty (at most 11 px too much).
     */
    public static int hudBottom() {
        if (!active()) return 0;
        int h = 11;
        ImageDownloader.State s = ImageDownloader.state();
        if (OfficialArt.busy() || s == ImageDownloader.State.DOWNLOADING || s == ImageDownloader.State.EXTRACTING) h += 13; // bar + frame + gap
        if (totalShown()) h += 20; // line + bar + frame + gap (drawTotal's height)
        return 4 + h;
    }

    /** "All art: have/total (pct)" and a green bar for the whole download, while official art downloads. Returns the height used. */
    public static int drawTotal(GuiGraphics ctx, Font tr, int x, int y, int w) {
        if (!totalShown()) return 0;
        OfficialArt.Totals t = totals();
        if (t == null || t.total() <= 0) return 0; // totals() may have refreshed since totalShown()
        float p = Math.max(0f, Math.min(1f, (float) t.have() / t.total()));
        String pct = String.format(Locale.ROOT, "%.1f%%", p * 100);
        Component line = Component.translatable("masterball.art.official.overlay.total",
                String.format(Locale.ROOT, "%,d", t.have()), String.format(Locale.ROOT, "%,d", t.total()), pct);
        ctx.drawString(tr, tr.substrByWidth(line, w).getString(), x, y, 0xFF9CF09C);
        int by = y + 11, bh = 6;
        ctx.fill(x - 1, by - 1, x + w + 1, by + bh + 1, 0xFF1A1A1A);
        ctx.fill(x, by, x + w, by + bh, 0xFF3A3A3A);
        ctx.fill(x, by, x + Math.round(w * p), by + bh, 0xFF3CC85A);
        ctx.fill(x, by, x + Math.round(w * p), by + 1, 0xFF9CF09C);
        return 11 + bh + 3;
    }
}
