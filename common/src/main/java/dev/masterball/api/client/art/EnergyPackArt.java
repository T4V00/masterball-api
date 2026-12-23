package dev.masterball.api.client.art;

import com.mojang.blaze3d.platform.NativeImage;
import dev.masterball.api.MasterballApi;
import dev.masterball.api.card.CardCatalog;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 2.2.0: the generated wrapper of the basic Energy sets ("sve", "mee": every card of the set is a basic Energy). The
 * downloaded photo of those packs shows whole Energy cards, which looked wrong as a pack; these sets now always use this
 * picture, in both art modes, and nothing is downloaded for them (PackArt.requestPack, ImageResourcePack).
 *
 * <p>Layout (288 x 512, the PackArt generated canvas): a deep navy to teal foil with a subtle crimp at both ends, the
 * series band (scarlet/violet for "sve", magenta for "mee"), a "BASIC ENERGY" plate, and the eight basic Energy symbols as
 * round logos only ({@link EnergyGlyphs#emblem}) in a ring around a central ENERGY emblem. No card frames. The torn
 * (opened) version comes from {@code PackArt.torn}. PNG bytes are made once per set and kept ({@link #png}).
 */
public final class EnergyPackArt {
    public static final int W = 288, H = 512;
    /** 2.2.0: ring centre and radii, shared with the selftest probes. */
    public static final float RING_CX = W / 2f, RING_CY = 312f, RING_R = 96f, EMBLEM_R = 33f, CORE_R = 44f;
    /** 2.2.0: crimp height and the saw-tooth depth at the very ends (the only transparent pixels). */
    public static final int CRIMP = 26, TOOTH = 3;

    private static final Map<String, Boolean> ENERGY_SET = new ConcurrentHashMap<>();
    private static final Map<String, byte[]> PNG = new ConcurrentHashMap<>();

    private EnergyPackArt() {}

    /**
     * 2.2.0: a basic Energy set? "sve" and "mee", and any other catalog set whose every card name ends with " Energy"
     * (same rule as ProductKind.ENERGY). Memoized; unknown sets are false.
     */
    public static boolean isEnergySet(@Nullable String set) {
        if (set == null || set.isEmpty()) return false;
        return ENERGY_SET.computeIfAbsent(set, s -> {
            if (s.equals("sve") || s.equals("mee")) return true;
            CardCatalog.SetInfo info = CardCatalog.set(s);
            if (info == null || info.cards().isEmpty()) return false;
            for (CardCatalog.CardDef d : info.cards().values()) if (d.name() == null || !d.name().endsWith(" Energy")) return false;
            return true;
        });
    }

    /** 2.2.0: centre of the i-th ring emblem (i = index in {@link EnergyGlyphs#BASIC}, clockwise from the top). */
    public static float[] emblemCenter(int i) {
        double a = -Math.PI / 2 + i * Math.PI * 2 / EnergyGlyphs.BASIC.length;
        return new float[]{RING_CX + (float) Math.cos(a) * RING_R, RING_CY + (float) Math.sin(a) * RING_R};
    }

    /** 2.2.0: the sealed pack picture (new image, caller closes it). */
    public static NativeImage render(String set) {
        return toImage(paint(set));
    }

    /**
     * 2.2.0: PNG bytes of the sealed ({@code torn} false) or opened pack, cached per set. Never null; an internal error
     * gives a plain navy pack instead (logged once per set).
     */
    public static byte[] png(String set, boolean torn) {
        String key = set + (torn ? "#torn" : "#sealed");
        byte[] b = PNG.get(key);
        if (b != null) return b;
        try (NativeImage sealed = render(set)) {
            if (torn) {
                try (NativeImage t = dev.masterball.api.client.images.PackArt.torn(sealed)) {
                    b = t.asByteArray();
                }
            } else b = sealed.asByteArray();
        } catch (Exception e) {
            MasterballApi.LOGGER.warn("[art] energy pack for {} failed: {}", set, e.toString());
            try (NativeImage plain = new NativeImage(W, H, false)) {
                plain.fillRect(0, 0, W, H, 0xFF3A1A0E); // ABGR navy
                b = plain.asByteArray();
            } catch (Exception e2) {
                b = new byte[0];
            }
        }
        PNG.put(key, b);
        return b;
    }

    /** 2.2.0: forget the cached PNGs (resource reload / language change: the plate text is fixed English, kept anyway). */
    public static void clearCache() {
        PNG.clear();
    }

    // ------------------------------------------------------------------ painting

    /** 2.2.0: the whole picture on a canvas (pure Java). */
    static Canvas paint(String set) {
        Canvas c = new Canvas(W, H);
        boolean mega = set != null && set.startsWith("me");
        body(c, mega);
        band(c, mega, set);
        plate(c);
        ring(c);
        footer(c, set);
        sweep(c);
        crimp(c);
        return c;
    }

    private static final int NAVY = 0xFF0C1631, TEAL = 0xFF0E6670, DEEP = 0xFF081024;

    private static void body(Canvas c, boolean mega) {
        for (int y = 0; y < H; y++) {
            float t = y / (float) (H - 1);
            int row = t < 0.55f ? Canvas.mix(NAVY, 0xFF0F3552, t / 0.55f) : Canvas.mix(0xFF0F3552, TEAL, (t - 0.55f) / 0.45f);
            for (int x = 0; x < W; x++) {
                // side shading: the foil curves away at the edges
                float e = Math.abs(x + 0.5f - W / 2f) / (W / 2f);
                int px = Canvas.darken(row, 0.28f * e * e);
                c.put(x, y, px);
            }
        }
        // soft glow behind the ring
        for (int y = (int) (RING_CY - 170); y < RING_CY + 170; y++)
            for (int x = 0; x < W; x++) {
                float dx = x + 0.5f - RING_CX, dy = y + 0.5f - RING_CY, d = (float) Math.sqrt(dx * dx + dy * dy);
                if (d > 165) continue;
                float k = (1 - d / 165f);
                c.set(x, y, Canvas.alpha(mega ? 0xFFE070D0 : 0xFF46E0D0, 0.20f * k * k));
            }
        // fine diagonal pinstripes (foil texture)
        for (int y = 0; y < H; y++)
            for (int x = 0; x < W; x++) if (((x + y) % 9) == 0) c.set(x, y, 0x0CFFFFFF);
        // faint concentric energy rings
        for (int k = 0; k < 3; k++) {
            float rr = RING_R + 52 + k * 22;
            ringLine(c, RING_CX, RING_CY, rr, Canvas.alpha(0xFF9FF6FF, 0.10f - k * 0.025f), 1.2f);
        }
        ringLine(c, RING_CX, RING_CY, RING_R, Canvas.alpha(0xFFFFFFFF, 0.22f), 2.2f);
    }

    /** Anti-aliased circle outline. */
    private static void ringLine(Canvas c, float cx, float cy, float r, int argb, float width) {
        float a = (argb >>> 24) / 255f;
        for (int y = (int) (cy - r - width - 1); y <= cy + r + width + 1; y++)
            for (int x = (int) (cx - r - width - 1); x <= cx + r + width + 1; x++) {
                float dx = x + 0.5f - cx, dy = y + 0.5f - cy;
                float d = Math.abs((float) Math.sqrt(dx * dx + dy * dy) - r);
                float k = Math.max(0, Math.min(1, width / 2 + 0.5f - d));
                if (k > 0) c.set(x, y, Canvas.alpha(argb, a * k));
            }
    }

    /** Series band: scarlet to violet ("sve"), magenta ("mee"); its name in big pixel letters. */
    private static void band(Canvas c, boolean mega, @Nullable String set) {
        int y0 = 40, y1 = 84;
        int a = mega ? 0xFFE0409E : 0xFFD8342C, b = mega ? 0xFF7A1C63 : 0xFF6E3CC4;
        for (int y = y0; y < y1; y++)
            for (int x = 0; x < W; x++) {
                int col = Canvas.mix(a, b, x / (float) (W - 1));
                float v = (y - y0) / (float) (y1 - y0);
                if (v < 0.35f) col = Canvas.lighten(col, 0.22f * (1 - v / 0.35f));
                if (v > 0.8f) col = Canvas.darken(col, 0.25f * (v - 0.8f) / 0.2f);
                c.put(x, y, col);
            }
        // chevrons along the band
        for (int k = -2; k < W / 18 + 2; k++)
            for (int y = y0; y < y1; y++) {
                int x = k * 18 + Math.abs(y - (y0 + y1) / 2) / 2;
                for (int w = 0; w < 3; w++) c.set(x + w, y, 0x18FFFFFF);
            }
        c.fill(0, y0 - 2, W, y0, 0xFFE9EEF5);
        c.fill(0, y1, W, y1 + 2, 0xFFE9EEF5);
        c.fill(0, y1 + 2, W, y1 + 3, 0x66000000);
        String label = mega ? "MEGA EVOLUTION" : seriesLabel(set);
        text(c, PixelFont.BIG, label, W / 2, (y0 + y1) / 2 - 7, 2, 0xFFFFFFFF, true);
    }

    private static String seriesLabel(@Nullable String set) {
        CardCatalog.SetInfo info = set == null ? null : CardCatalog.set(set);
        String n = info != null ? info.name() : "Scarlet & Violet Energy";
        if (n.endsWith(" Energy")) n = n.substring(0, n.length() - " Energy".length());
        n = PixelFont.normalize(n);
        return PixelFont.BIG.width(n) * 2 <= W - 24 ? n : PixelFont.normalize(set == null ? "" : set);
    }

    /** "BASIC ENERGY" plate under the band. */
    private static void plate(Canvas c) {
        int x0 = 40, x1 = W - 40, y0 = 104, y1 = 146;
        c.fill(x0 + 2, y0 + 3, x1 + 2, y1 + 3, 0x55000000);
        roundRect(c, x0, y0, x1, y1, 7, 0xFFE9EEF5);
        roundRect(c, x0 + 2, y0 + 2, x1 - 2, y1 - 2, 6, 0xFF101C3A);
        c.gradientV(x0 + 4, y0 + 4, x1 - 4, y0 + 12, 0x30FFFFFF, 0x00FFFFFF);
        text(c, PixelFont.BIG, "BASIC ENERGY", W / 2, y0 + 7, 2, 0xFFFFFFFF, true);
        text(c, PixelFont.SMALL, "10 ENERGY CARDS", W / 2, y0 + 26, 2, 0xFF9FE8F0, false);
    }

    private static void ring(Canvas c) {
        // spokes from the core to each emblem
        for (int i = 0; i < EnergyGlyphs.BASIC.length; i++) {
            float[] p = emblemCenter(i);
            int col = Canvas.alpha(EnergyGlyphs.color(EnergyGlyphs.BASIC[i]), 0.55f);
            line(c, RING_CX, RING_CY, p[0], p[1], col, 3f);
        }
        core(c);
        for (int i = 0; i < EnergyGlyphs.BASIC.length; i++) {
            float[] p = emblemCenter(i);
            // halo in the type colour
            for (int k = 3; k >= 1; k--) c.disc(p[0], p[1], EMBLEM_R + 2 + k * 2.5f, Canvas.alpha(EnergyGlyphs.color(EnergyGlyphs.BASIC[i]), 0.07f));
            EnergyGlyphs.emblem(c, p[0], p[1], EMBLEM_R, EnergyGlyphs.BASIC[i], true);
        }
    }

    /** Central emblem: a white-rimmed disc with the eight colours as a soft pinwheel and ENERGY across a dark core. */
    private static void core(Canvas c) {
        float r = CORE_R, inner = r - 5f;
        int n = EnergyGlyphs.BASIC.length;
        for (int y = (int) (RING_CY - r - 3); y <= RING_CY + r + 3; y++)
            for (int x = (int) (RING_CX - r - 3); x <= RING_CX + r + 3; x++) {
                float ra = 0, ga = 0, ba = 0, aa = 0;
                for (int sy = 0; sy < 3; sy++)
                    for (int sx = 0; sx < 3; sx++) {
                        float px = x + (sx + 0.5f) / 3, py = y + (sy + 0.5f) / 3;
                        float dx = px - RING_CX, dy = py - RING_CY, d = (float) Math.sqrt(dx * dx + dy * dy);
                        int s;
                        if (d > r) continue;
                        if (d > inner) s = d > r - 0.8f ? 0xFF8C96A8 : Canvas.mix(0xFFFFFFFF, 0xFFC9D0DA, (dy / r + 1) / 2);
                        else {
                            double ang = (Math.atan2(dy, dx) + Math.PI / 2 + Math.PI * 2) % (Math.PI * 2);
                            float f = (float) (ang / (Math.PI * 2) * n);
                            int i0 = ((int) Math.floor(f + 0.5f)) % n, i1 = (i0 + 1) % n;
                            float t = f + 0.5f - (float) Math.floor(f + 0.5f);
                            int col = Canvas.mix(EnergyGlyphs.color(EnergyGlyphs.BASIC[i0]), EnergyGlyphs.color(EnergyGlyphs.BASIC[i1]), smooth(t));
                            s = Canvas.mix(Canvas.lighten(col, 0.25f), Canvas.darken(col, 0.25f), d / inner);
                        }
                        float a = (s >>> 24) / 255f;
                        ra += ((s >> 16) & 0xFF) * a;
                        ga += ((s >> 8) & 0xFF) * a;
                        ba += (s & 0xFF) * a;
                        aa += a;
                    }
                if (aa <= 0) continue;
                c.set(x, y, (Math.round(aa / 9 * 255) << 24) | (Math.round(ra / aa) << 16) | (Math.round(ga / aa) << 8) | Math.round(ba / aa));
            }
        // dark core with the word ENERGY
        c.disc(RING_CX, RING_CY, inner * 0.68f, 0xE00A1228);
        ringLine(c, RING_CX, RING_CY, inner * 0.68f, 0xCCFFFFFF, 1.4f);
        text(c, PixelFont.BIG, "ENERGY", Math.round(RING_CX), Math.round(RING_CY) - 4, 1, 0xFFFFFFFF, true);
        // a four-point spark above and below the word
        spark(c, RING_CX, RING_CY - 13, 5, 0xEEFFFFFF);
        spark(c, RING_CX, RING_CY + 14, 4, 0xCC9FF6FF);
    }

    private static float smooth(float t) {
        // keep each colour flat in its sector, blend only near the borders
        float k = Math.max(0, Math.min(1, (t - 0.35f) / 0.3f));
        return k * k * (3 - 2 * k);
    }

    private static void spark(Canvas c, float cx, float cy, float r, int argb) {
        for (int y = (int) (cy - r); y <= cy + r; y++)
            for (int x = (int) (cx - r); x <= cx + r; x++) {
                float dx = Math.abs(x + 0.5f - cx), dy = Math.abs(y + 0.5f - cy);
                if (dx * dy * 2.2f + dx * 0.15f * r + dy * 0.15f * r <= r * 0.5f || (dx < 0.7f && dy <= r) || (dy < 0.7f && dx <= r))
                    c.set(x, y, argb);
            }
    }

    private static void footer(Canvas c, @Nullable String set) {
        int y0 = 438, y1 = 470;
        c.fill(0, y0, W, y1, 0x660A1228);
        c.fill(0, y0, W, y0 + 1, 0x55FFFFFF);
        c.fill(0, y1 - 1, W, y1, 0x33FFFFFF);
        // small emblems row
        float step = 22f, sx = W / 2f - step * 3.5f;
        for (int i = 0; i < EnergyGlyphs.BASIC.length; i++)
            EnergyGlyphs.emblem(c, sx + i * step, y0 + 16, 8.5f, EnergyGlyphs.BASIC[i], true);
        String code = set == null ? "" : PixelFont.normalize(set);
        if (!code.isEmpty()) text(c, PixelFont.SMALL, code, W - 18, y1 + 6, 1, 0x99FFFFFF, false);
    }

    /** Diagonal light sweep over the whole foil. */
    private static void sweep(Canvas c) {
        for (int y = CRIMP; y < H - CRIMP; y++)
            for (int x = 0; x < W; x++) {
                float d = (x + y * 0.55f) / W - 1.05f;
                float k = (float) Math.exp(-(d * d) / 0.006f) * 0.20f + (float) Math.exp(-((d - 0.22f) * (d - 0.22f)) / 0.0015f) * 0.10f;
                if (k > 0.004f) c.set(x, y, Canvas.alpha(0xFFFFFFFF, k));
            }
    }

    /** Crimped ends: ridged dark-teal metal with a light seam line and shallow saw teeth at the very edge. */
    private static void crimp(Canvas c) {
        for (int y = 0; y < H; y++) {
            boolean top = y < CRIMP, bottom = y >= H - CRIMP;
            if (!top && !bottom) continue;
            for (int x = 0; x < W; x++) {
                int v = (x % 6) < 3 ? 0xFF2C5A66 : 0xFF1D3F4A;
                float e = Math.abs(x + 0.5f - W / 2f) / (W / 2f);
                v = Canvas.darken(v, 0.25f * e * e);
                c.put(x, y, v);
            }
        }
        c.fill(0, CRIMP - 2, W, CRIMP, 0xFF9FE8F0);
        c.fill(0, H - CRIMP, W, H - CRIMP + 2, 0xFF9FE8F0);
        for (int x = 0; x < W; x++) {
            int tooth = TOOTH - Math.abs((x % 6) - 3);
            for (int y = 0; y < tooth; y++) {
                c.put(x, y, 0);
                c.put(x, H - 1 - y, 0);
            }
        }
    }

    // ------------------------------------------------------------------ helpers

    private static void roundRect(Canvas c, int x0, int y0, int x1, int y1, int r, int argb) {
        for (int y = y0; y < y1; y++)
            for (int x = x0; x < x1; x++) {
                float cx = Math.max(x0 + r, Math.min(x1 - r, x + 0.5f)), cy = Math.max(y0 + r, Math.min(y1 - r, y + 0.5f));
                float dx = x + 0.5f - cx, dy = y + 0.5f - cy;
                float k = Math.max(0, Math.min(1, r + 0.5f - (float) Math.sqrt(dx * dx + dy * dy)));
                if (k > 0) c.set(x, y, Canvas.alpha(argb, ((argb >>> 24) / 255f) * k));
            }
    }

    private static void line(Canvas c, float x0, float y0, float x1, float y1, int argb, float width) {
        float dx = x1 - x0, dy = y1 - y0, len = (float) Math.sqrt(dx * dx + dy * dy);
        if (len <= 0) return;
        float a = (argb >>> 24) / 255f;
        int minX = (int) (Math.min(x0, x1) - width - 1), maxX = (int) (Math.max(x0, x1) + width + 1);
        int minY = (int) (Math.min(y0, y1) - width - 1), maxY = (int) (Math.max(y0, y1) + width + 1);
        for (int y = minY; y <= maxY; y++)
            for (int x = minX; x <= maxX; x++) {
                float px = x + 0.5f - x0, py = y + 0.5f - y0;
                float t = Math.max(0, Math.min(1, (px * dx + py * dy) / (len * len)));
                float ex = px - dx * t, ey = py - dy * t, d = (float) Math.sqrt(ex * ex + ey * ey);
                float k = Math.max(0, Math.min(1, width / 2 + 0.5f - d));
                if (k > 0) c.set(x, y, Canvas.alpha(argb, a * k));
            }
    }

    /**
     * 2.2.0: pixel text centred on cx at y, scaled by an integer factor (with a 1-step dark shadow when asked). The text
     * must already be normalized (PixelFont.normalize).
     */
    static void text(Canvas c, PixelFont font, String s, int cx, int y, int scale, int color, boolean shadow) {
        int w = font.width(s);
        if (w <= 0) return;
        Canvas t = new Canvas(w + 1, font.height + 1);
        font.draw(t, s, 0, 0, 0xFFFFFFFF);
        int x0 = cx - w * scale / 2;
        for (int pass = shadow ? 0 : 1; pass < 2; pass++) {
            int off = pass == 0 ? Math.max(1, scale / 2) : 0, col = pass == 0 ? 0xAA000000 : color;
            for (int ty = 0; ty < t.h; ty++)
                for (int tx = 0; tx < t.w; tx++) {
                    if ((t.get(tx, ty) >>> 24) == 0) continue;
                    c.fill(x0 + tx * scale + off, y + ty * scale + off, x0 + (tx + 1) * scale + off, y + (ty + 1) * scale + off, col);
                }
        }
    }

    /** 2.2.0: ARGB canvas -> NativeImage (ABGR). */
    static NativeImage toImage(Canvas c) {
        NativeImage img = new NativeImage(c.w, c.h, true);
        for (int y = 0; y < c.h; y++)
            for (int x = 0; x < c.w; x++) {
                int argb = c.px[y * c.w + x];
                img.setPixelRGBA(x, y, (argb & 0xFF00FF00) | ((argb >> 16) & 0xFF) | ((argb & 0xFF) << 16));
            }
        return img;
    }
}
