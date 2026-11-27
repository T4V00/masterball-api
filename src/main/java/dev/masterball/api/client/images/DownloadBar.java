package dev.masterball.api.client.images;

import net.minecraft.client.font.TextRenderer;
import net.minecraft.client.gui.DrawContext;
import net.minecraft.text.Text;

import java.util.Locale;

/**
 * The official-art download progress bar, shared by the title screen, the in-game HUD and the mod options screen:
 * a framed bar with the percentage printed on it and the status line above.
 */
public final class DownloadBar {
    private DownloadBar() {}

    /** True while there is a download/extraction to show. */
    public static boolean active() {
        ImageDownloader.State s = ImageDownloader.state();
        return s == ImageDownloader.State.DOWNLOADING || s == ImageDownloader.State.EXTRACTING || s == ImageDownloader.State.CHECKING;
    }

    /** Status line at (x, y) and, while downloading, a {@code w}-wide bar below it. Returns the height used. */
    public static int draw(DrawContext ctx, TextRenderer tr, Text status, int x, int y, int w) {
        int h = 0;
        if (status != null && !status.getString().isEmpty()) {
            ctx.drawTextWithShadow(tr, tr.trimToWidth(status, w).getString(), x, y, 0xFFFFE070);
            h += 11;
        }
        ImageDownloader.State s = ImageDownloader.state();
        if (s == ImageDownloader.State.DOWNLOADING || s == ImageDownloader.State.EXTRACTING) {
            float p = Math.max(0f, Math.min(1f, ImageDownloader.progress()));
            int by = y + h, bh = 10;
            ctx.fill(x - 1, by - 1, x + w + 1, by + bh + 1, 0xFF1A1A1A); // frame
            ctx.fill(x, by, x + w, by + bh, 0xFF3A3A3A);                  // track
            ctx.fill(x, by, x + Math.round(w * p), by + bh, 0xFFFFB020);  // fill
            ctx.fill(x, by, x + Math.round(w * p), by + 2, 0xFFFFD970);   // highlight
            String pct = String.format(Locale.ROOT, "%.0f%%", p * 100);
            ctx.drawText(tr, pct, x + (w - tr.getWidth(pct)) / 2, by + 1, 0xFF000000, false);
            h += bh + 3;
        }
        return h;
    }
}
