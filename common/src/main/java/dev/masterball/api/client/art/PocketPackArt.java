package dev.masterball.api.client.art;

import com.mojang.blaze3d.platform.NativeImage;
import dev.masterball.api.MasterballApi;
import dev.masterball.api.card.CardCatalog;
import org.jetbrains.annotations.Nullable;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 2.2.0: the generated "digital" wrapper of a TCG Pocket set, used whenever no official pack photo is on disk (original
 * art mode, or official mode before / without the download). It is deliberately unlike the printed packs: taller and
 * slimmer (the body is 0.50 wide:tall inside the usual 0.5625 canvas, transparent at the sides), smooth sealed ends with
 * no crimp teeth, rounded "app icon" corners with a silver-cyan rim, a glossy cyan / violet foil over the set colour, a
 * faint diamond grid, a big set-code diamond, the set name and a "POCKET" foil ribbon. Original drawing, no external art.
 */
public final class PocketPackArt {
    public static final int W = 288, H = 512;
    /** 2.2.0: body bounds inside the canvas (x0 inclusive, x1 exclusive): 256 x 512 = ratio 0.50. */
    public static final int BX0 = 16, BX1 = 272, RADIUS = 22;
    public static final int CYAN = 0xFF7FD8FF, VIOLET = 0xFFB98CFF, RIM = 0xFFCFF4FF;

    private static final Map<String, byte[]> PNG = new ConcurrentHashMap<>();

    private PocketPackArt() {}

    /** 2.2.0: the body inset of the generated Pocket pack as a fraction of the canvas width (each side). */
    public static float insetFraction() {
        return BX0 / (float) W;
    }

    public static NativeImage render(String set) {
        return EnergyPackArt.toImage(paint(set));
    }

    /** 2.2.0: PNG bytes (sealed or torn), cached per set; never null. */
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
            MasterballApi.LOGGER.warn("[art] pocket pack for {} failed: {}", set, e.toString());
            b = new byte[0];
        }
        PNG.put(key, b);
        return b;
    }

    public static void clearCache() {
        PNG.clear();
    }

    // ------------------------------------------------------------------ painting

    static Canvas paint(String set) {
        Canvas c = new Canvas(W, H);
        int base = 0xFF000000 | dev.masterball.api.client.images.PackArt.setColor(set);
        int top = Canvas.lighten(Canvas.mix(base, CYAN, 0.38f), 0.12f), bottom = Canvas.darken(Canvas.mix(base, 0xFF3A2A7A, 0.5f), 0.18f);
        // body with anti-aliased rounded corners
        for (int y = 0; y < H; y++)
            for (int x = BX0 - 1; x <= BX1; x++) {
                float cov = cover(x, y);
                if (cov <= 0) continue;
                float t = y / (float) (H - 1);
                int col = Canvas.mix(top, bottom, t);
                float e = Math.abs(x + 0.5f - W / 2f) / ((BX1 - BX0) / 2f);
                col = Canvas.mix(col, Canvas.lighten(col, 0.25f), Math.max(0, 0.35f - e) * 1.4f); // centre gloss
                col = Canvas.darken(col, 0.22f * e * e * e);
                c.put(x, y, Canvas.alpha(col, cov));
            }
        grid(c);
        ends(c);
        emblem(c, set);
        namePlate(c, set);
        ribbon(c);
        sparkles(c, set);
        sweep(c);
        rim(c);
        return c;
    }

    /** Coverage 0..1 of the rounded body at pixel (x, y). */
    private static float cover(int x, int y) {
        float px = x + 0.5f, py = y + 0.5f;
        if (px < BX0 - 0.5f || px > BX1 + 0.5f) return 0;
        float cx = Math.max(BX0 + RADIUS, Math.min(BX1 - RADIUS, px)), cy = Math.max(RADIUS, Math.min(H - RADIUS, py));
        float d = (float) Math.sqrt((px - cx) * (px - cx) + (py - cy) * (py - cy));
        float edge = Math.min(Math.min(px - BX0, BX1 - px), Math.min(py, H - py));
        float k = (cx == px && cy == py) ? edge + 0.5f : RADIUS + 0.5f - d;
        return Math.max(0, Math.min(1, k));
    }

    /** Only paints where the body is (keeps the transparent margins clean). */
    private static void paintIn(Canvas c, int x, int y, int argb) {
        float cov = cover(x, y);
        if (cov <= 0) return;
        c.set(x, y, Canvas.alpha(argb, ((argb >>> 24) / 255f) * Math.min(1, cov)));
    }

    private static void grid(Canvas c) {
        for (int y = 0; y < H; y++)
            for (int x = BX0; x < BX1; x++) {
                int a = Math.floorMod(x + y, 26), b = Math.floorMod(x - y, 26);
                if (a == 0 || b == 0) paintIn(c, x, y, 0x10FFFFFF);
                else if (a == 13 && b == 13) paintIn(c, x, y, 0x30FFFFFF); // node dots
            }
    }

    /** Smooth heat-sealed ends: frosted strips with fine lines and a seam, no teeth. */
    private static void ends(Canvas c) {
        int h = 30;
        for (int y = 0; y < H; y++) {
            boolean topEnd = y < h, bottomEnd = y >= H - h;
            if (!topEnd && !bottomEnd) continue;
            for (int x = BX0; x < BX1; x++) {
                paintIn(c, x, y, 0x30FFFFFF);
                if (y % 3 == 0) paintIn(c, x, y, 0x14000000);
            }
        }
        for (int x = BX0; x < BX1; x++) {
            paintIn(c, x, h, 0xAAE6FBFF);
            paintIn(c, x, h + 1, 0x40000000);
            paintIn(c, x, H - h - 1, 0xAAE6FBFF);
            paintIn(c, x, H - h, 0x40000000);
        }
    }

    /** The set code inside a big white-rimmed diamond. */
    private static void emblem(Canvas c, String set) {
        float cx = W / 2f, cy = 214f, r = 84f;
        for (int y = (int) (cy - r - 4); y <= cy + r + 6; y++)
            for (int x = (int) (cx - r - 4); x <= cx + r + 4; x++) {
                float d = Math.abs(x + 0.5f - cx) + Math.abs(y + 0.5f - cy); // diamond metric
                float dShadow = Math.abs(x + 0.5f - cx) + Math.abs(y + 0.5f - cy - 4);
                if (dShadow <= r && d > r) paintIn(c, x, y, Canvas.alpha(0xFF000000, 0.25f));
                if (d > r + 0.5f) continue;
                float aa = Math.min(1, r + 0.5f - d);
                int col;
                if (d > r - 7) col = Canvas.mix(0xFFFFFFFF, RIM, (y - (cy - r)) / (2 * r));
                else if (d > r - 9) col = 0xFF5A6E9A;
                else {
                    float t = (y + 0.5f - (cy - r)) / (2 * r);
                    col = Canvas.mix(Canvas.lighten(CYAN, 0.35f), VIOLET, t);
                    col = Canvas.mix(col, 0xFF1A2550, 0.15f + 0.25f * (d / r));
                }
                paintIn(c, x, y, Canvas.alpha(col, aa));
            }
        String code = code(set);
        int scale = PixelFont.BIG.width(code) * 5 <= 112 ? 5 : PixelFont.BIG.width(code) * 4 <= 112 ? 4 : 3;
        EnergyPackArt.text(c, PixelFont.BIG, code, Math.round(cx), Math.round(cy - PixelFont.BIG.height * scale / 2f), scale, 0xFFFFFFFF, true);
    }

    /** The set code shown in the diamond: the catalog code ("A1", "B2a"...) or the part of the id after "tcgp_". */
    private static String code(@Nullable String set) {
        CardCatalog.SetInfo info = set == null ? null : CardCatalog.set(set);
        String code = info != null && info.code() != null && !info.code().isEmpty() ? info.code() : set == null ? "" : set;
        if (code.startsWith("tcgp_")) code = code.substring(5);
        return PixelFont.normalize(code);
    }

    private static void namePlate(Canvas c, @Nullable String set) {
        CardCatalog.SetInfo info = set == null ? null : CardCatalog.set(set);
        String name = PixelFont.normalize(info != null ? info.name() : "TCG Pocket");
        int scale = PixelFont.BIG.width(name) * 2 <= BX1 - BX0 - 28 ? 2 : 1;
        PixelFont font = PixelFont.BIG.width(name) <= BX1 - BX0 - 20 ? PixelFont.BIG : PixelFont.SMALL;
        if (font == PixelFont.SMALL) scale = PixelFont.SMALL.width(name) * 2 <= BX1 - BX0 - 20 ? 2 : 1;
        int th = font.height * scale, y0 = 330, y1 = y0 + th + 14;
        for (int y = y0; y < y1; y++)
            for (int x = BX0 + 14; x < BX1 - 14; x++) {
                float e = Math.min(Math.min(x - (BX0 + 14), (BX1 - 14) - x), Math.min(y - y0, y1 - y)) / 6f;
                paintIn(c, x, y, Canvas.alpha(0xFF0B1330, 0.55f * Math.min(1, e + 0.2f)));
            }
        for (int x = BX0 + 20; x < BX1 - 20; x++) paintIn(c, x, y0, 0x66FFFFFF);
        EnergyPackArt.text(c, font, name, W / 2, y0 + 7, scale, 0xFFFFFFFF, true);
    }

    /** The "POCKET" foil ribbon across the lower part. */
    private static void ribbon(Canvas c) {
        int y0 = 398, y1 = 440;
        for (int y = y0; y < y1; y++)
            for (int x = BX0; x < BX1; x++) {
                float t = (x - BX0) / (float) (BX1 - BX0);
                int col = Canvas.mix(CYAN, VIOLET, t);
                float v = (y - y0) / (float) (y1 - y0);
                if (v < 0.4f) col = Canvas.lighten(col, 0.35f * (1 - v / 0.4f));
                if (v > 0.75f) col = Canvas.darken(col, 0.3f * (v - 0.75f) / 0.25f);
                // holographic ripple
                float ripple = (float) Math.sin((x * 0.21f + y * 0.09f)) * 0.06f;
                col = ripple > 0 ? Canvas.lighten(col, ripple) : Canvas.darken(col, -ripple);
                paintIn(c, x, y, col);
            }
        for (int x = BX0; x < BX1; x++) {
            paintIn(c, x, y0 - 1, 0xFFFFFFFF);
            paintIn(c, x, y1, 0xFF2A3E66);
            paintIn(c, x, y1 + 1, 0x55000000);
        }
        EnergyPackArt.text(c, PixelFont.BIG, "POCKET", W / 2, y0 + 10, 3, 0xFF0B1630, false);
        EnergyPackArt.text(c, PixelFont.BIG, "POCKET", W / 2 - 1, y0 + 9, 3, 0xFFFFFFFF, false);
    }

    private static void sparkles(Canvas c, @Nullable String set) {
        java.util.Random r = new java.util.Random(set == null ? 7 : set.hashCode());
        for (int i = 0; i < 26; i++) {
            float x = BX0 + 12 + r.nextFloat() * (BX1 - BX0 - 24), y = 40 + r.nextFloat() * (H - 80);
            if (y > 120 && y < 310 && Math.abs(x - W / 2f) < 96) continue; // not over the emblem
            float s = 1.5f + r.nextFloat() * 3.5f;
            int col = Canvas.alpha(r.nextBoolean() ? 0xFFFFFFFF : 0xFFE6FBFF, 0.45f + r.nextFloat() * 0.45f);
            for (int yy = (int) (y - s); yy <= y + s; yy++)
                for (int xx = (int) (x - s); xx <= x + s; xx++) {
                    float dx = Math.abs(xx + 0.5f - x), dy = Math.abs(yy + 0.5f - y);
                    if ((dx < 0.6f && dy <= s) || (dy < 0.6f && dx <= s) || dx + dy < s * 0.45f) paintIn(c, xx, yy, col);
                }
        }
    }

    /** Two diagonal light sweeps (the glossy foil). */
    private static void sweep(Canvas c) {
        for (int y = 0; y < H; y++)
            for (int x = BX0; x < BX1; x++) {
                float d = (x + y * 0.6f) / W - 0.82f;
                float k = (float) Math.exp(-(d * d) / 0.004f) * 0.30f + (float) Math.exp(-((d - 0.16f) * (d - 0.16f)) / 0.0012f) * 0.16f
                        + (float) Math.exp(-((d - 0.62f) * (d - 0.62f)) / 0.003f) * 0.12f;
                if (k > 0.004f) paintIn(c, x, y, Canvas.alpha(0xFFFFFFFF, k));
            }
    }

    /** Silver-cyan rim (2 px) with a darker outline, following the rounded corners. */
    private static void rim(Canvas c) {
        for (int y = 0; y < H; y++)
            for (int x = BX0 - 1; x <= BX1; x++) {
                float out = cover(x, y);
                if (out <= 0) continue;
                // distance to the edge, approximated by coverage of the shrunk shapes
                float px = x + 0.5f, py = y + 0.5f;
                float cx = Math.max(BX0 + RADIUS, Math.min(BX1 - RADIUS, px)), cy = Math.max(RADIUS, Math.min(H - RADIUS, py));
                float d = (cx == px && cy == py) ? Math.min(Math.min(px - BX0, BX1 - px), Math.min(py, H - py))
                        : RADIUS - (float) Math.sqrt((px - cx) * (px - cx) + (py - cy) * (py - cy));
                if (d < 1.2f) c.set(x, y, Canvas.alpha(0xFF3A4E78, out));
                else if (d < 3.4f) c.set(x, y, Canvas.alpha(RIM, Math.min(1, 3.4f - d + 0.3f)));
            }
    }
}
