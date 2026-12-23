package dev.masterball.api.client.images;

import com.mojang.blaze3d.platform.NativeImage;
import dev.masterball.api.MasterballApi;
import dev.masterball.api.card.CardCatalog;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import net.minecraft.util.Mth;

/**
 * art: 2.0 official art, packs and sealed products (art_contract.md 3.5, row PACKS). Post-processes every downloaded
 * booster-pack and sealed-product image before {@link OfficialArt} writes it to the art cache:
 * <ul>
 *   <li>PACK photo: {@link #wrapper} (background removed, trimmed, centered on a {@link #PACK_RATIO} canvas, at most
 *       {@link #MAX_H} tall) written as packs/&lt;set&gt;/sealed_&lt;pack&gt;.png, plus {@link #torn} as riped_&lt;pack&gt;.png,
 *       so {@code CardInfo.packTexture} needs no change;</li>
 *   <li>PACK logo (promo-only sets, kits...): {@link #logoOnGenerated}, the logo on a generated pack, never stretched;</li>
 *   <li>PRODUCT: background removed, trimmed, at most {@link #MAX_H} tall; logos are remembered ({@link ProductArt#isLogo})
 *       so renderers draw them as a sticker instead of a photo.</li>
 * </ul>
 * Runs on the art worker threads only (never the render or server thread). {@link #process} never closes its input;
 * the caller closes the input and every returned image. No image is shipped in the jar: this only transforms what the
 * player chose to download.
 */
public final class PackArt implements OfficialArt.PostProcessor {
    public static final PackArt INSTANCE = new PackArt();
    /** art: same as CardItemRenderer.PACK_RATIO (kept here so this class has no renderer dependency). */
    public static final float PACK_RATIO = 0.56f;
    public static final int MAX_H = ImageResourcePack.MAX_HEIGHT;
    /** art: generated pack canvas for logo composition (PACK_RATIO, 512 tall). */
    static final int GEN_W = 288, GEN_H = 512;
    private static volatile boolean registered;
    /** art: pack set -> last request time (ms), so per-frame callers ask the downloader at most every 20 s. */
    private static final Map<String, Long> PACK_REQUESTED = new ConcurrentHashMap<>();
    private static final long REQUEST_EVERY_MS = 20_000L;

    private PackArt() {}

    /** art: registers the post-processor with OfficialArt. Idempotent; call from any client init (API or tcgshop). */
    public static void register() {
        if (registered) return;
        synchronized (PackArt.class) {
            if (registered) return;
            OfficialArt.setPostProcessor(INSTANCE);
            registered = true;
        }
    }

    /**
     * art: asks for the official pack wrapper of a set (product key "booster_pack") when the player opted in and it is not
     * on disk yet. O(1), any thread, throttled; for renderers that draw a fallback instead of binding the pack texture
     * (binding is what normally triggers the lazy download in ImageResourcePack).
     */
    public static void requestPack(String set) {
        if (set == null || set.isEmpty()) return;
        // 2.2.0: basic Energy sets always use the generated wrapper (EnergyPackArt): nothing to download
        if (dev.masterball.api.client.art.EnergyPackArt.isEnergySet(set)) return;
        long now = System.currentTimeMillis();
        Long last = PACK_REQUESTED.get(set);
        if (last != null && now - last < REQUEST_EVERY_MS) return;
        PACK_REQUESTED.put(set, now);
        try {
            if (OfficialArt.enabledFor(set)) OfficialArt.request(OfficialArt.Kind.PACK, set, "booster_pack");
        } catch (Throwable t) {
            MasterballApi.LOGGER.debug("[art] pack request failed for {}: {}", set, t.toString());
        }
    }

    // ------------------------------------------------------------------ PostProcessor

    @Override
    public List<OfficialArt.Out> process(OfficialArt.Kind kind, String set, String key, NativeImage img, boolean logo) {
        List<OfficialArt.Out> out = new ArrayList<>(2);
        try {
            if (kind == OfficialArt.Kind.PACK) {
                CardCatalog.SetInfo info = CardCatalog.set(set);
                String pack = info != null && info.pack() != null && !info.pack().isEmpty() ? info.pack() : set;
                NativeImage sealed = logo ? logoOnGenerated(img, set) : wrapper(img);
                out.add(new OfficialArt.Out(set + "/sealed_" + pack + ".png", sealed));
                out.add(new OfficialArt.Out(set + "/riped_" + pack + ".png", torn(sealed)));
            } else if (kind == OfficialArt.Kind.PRODUCT) {
                out.add(new OfficialArt.Out(set + "/" + key + ".png", logo ? logoImage(img) : product(img)));
                ProductArt.markLogo(set, key, logo);
            } else {
                // art: cards are not post-processed here; hand back a height-limited copy so the result is never empty
                out.add(new OfficialArt.Out(set + "/" + key + ".png", fit(img, MAX_H)));
            }
        } catch (RuntimeException e) {
            for (OfficialArt.Out o : out) o.image().close();
            out.clear();
            MasterballApi.LOGGER.warn("[art] post-processing {} {}/{} failed: {}", kind, set, key, e.toString());
            String rel = kind == OfficialArt.Kind.PACK ? set + "/sealed_" + packName(set) + ".png" : set + "/" + key + ".png";
            out.add(new OfficialArt.Out(rel, fit(img, MAX_H)));
        }
        return out;
    }

    private static String packName(String set) {
        CardCatalog.SetInfo info = CardCatalog.set(set);
        return info != null && info.pack() != null && !info.pack().isEmpty() ? info.pack() : set;
    }

    // ------------------------------------------------------------------ pack wrapper

    /** art: photo -> background removed, trimmed, centered on a transparent PACK_RATIO canvas, at most MAX_H tall. New image. */
    public static NativeImage wrapper(NativeImage photo) {
        try (NativeImage clean = removeBackground(photo)) {
            int[] r = opaqueBounds(clean);
            int tw = r[2] - r[0], th = r[3] - r[1];
            // canvas holding the trimmed photo at PACK_RATIO, then scaled to at most MAX_H tall
            float cw, ch;
            if ((float) tw / th > PACK_RATIO) { cw = tw; ch = tw / PACK_RATIO; } else { ch = th; cw = th * PACK_RATIO; }
            float s = Math.min(1f, MAX_H / ch);
            int W = Math.max(1, Math.round(cw * s)), H = Math.max(1, Math.round(ch * s));
            int sw = Mth.clamp(Math.round(tw * s), 1, W), sh = Mth.clamp(Math.round(th * s), 1, H);
            NativeImage canvas = new NativeImage(W, H, true); // calloc: fully transparent
            try (NativeImage scaled = new NativeImage(sw, sh, true)) {
                clean.resizeSubRectTo(r[0], r[1], tw, th, scaled);
                blit(scaled, canvas, (W - sw) / 2, (H - sh) / 2);
            }
            return canvas;
        }
    }

    /**
     * art: torn (opened) version of a sealed wrapper: a copy with the top ~12% of the opaque pack cut away along a
     * deterministic jagged edge, and a darker lip under the tear. New image.
     */
    public static NativeImage torn(NativeImage sealed) {
        int w = sealed.getWidth(), h = sealed.getHeight();
        NativeImage out = new NativeImage(w, h, true);
        out.copyFrom(sealed);
        int[] r = opaqueBounds(sealed);
        float packH = Math.max(1, r[3] - r[1]);
        int base = r[1] + Math.round(packH * 0.12f);
        float amp = Math.max(1.5f, packH * 0.018f);
        int period = Math.max(4, Math.round(w / 18f));
        for (int x = 0; x < w; x++) {
            // zigzag plus a small hash jitter: looks torn, identical every time
            int ph = x % period;
            float zig = (ph < period / 2 ? ph : period - ph) / (period / 2f);
            int jit = ((x * 73_856_093) ^ 0x5bd1e995) >>> 29; // 0..7
            int cut = base + Math.round((zig - 0.5f) * 2 * amp + (jit - 3.5f) * amp * 0.15f);
            for (int y = 0; y < Math.min(h, cut); y++) out.setPixelRGBA(x, y, 0);
            for (int y = Math.max(0, cut); y < Math.min(h, cut + 2); y++) {
                int c = out.getPixelRGBA(x, y);
                if ((c >>> 24) > 0) out.setPixelRGBA(x, y, shade(c, 0.62f));
            }
        }
        return out;
    }

    /**
     * art: a generated pack (set-coloured foil, crimped ends, sheen) with the official logo fitted in its upper half. Used
     * when a set has no pack photo (promo-only sets, trainer kits...). The logo keeps its proportions. New image.
     */
    public static NativeImage logoOnGenerated(NativeImage logo, String set) {
        NativeImage canvas = generatedPack(set);
        try (NativeImage clean = trimCopy(logo)) {
            int bx0 = Math.round(GEN_W * 0.09f), bx1 = Math.round(GEN_W * 0.91f);
            int by0 = Math.round(GEN_H * 0.11f), by1 = Math.round(GEN_H * 0.47f);
            float s = Math.min((bx1 - bx0) / (float) clean.getWidth(), (by1 - by0) / (float) clean.getHeight());
            int lw = Math.max(1, Math.round(clean.getWidth() * s)), lh = Math.max(1, Math.round(clean.getHeight() * s));
            try (NativeImage scaled = new NativeImage(lw, lh, true)) {
                clean.resizeSubRectTo(0, 0, clean.getWidth(), clean.getHeight(), scaled);
                blend(scaled, canvas, bx0 + (bx1 - bx0 - lw) / 2, by0 + (by1 - by0 - lh) / 2);
            }
        }
        return canvas;
    }

    /** art: the generated pack body alone (no logo). New image, GEN_W x GEN_H, ABGR. */
    static NativeImage generatedPack(String set) {
        int rgb = setColor(set);
        NativeImage img = new NativeImage(GEN_W, GEN_H, true);
        int crimp = Math.round(GEN_H * 0.065f);
        for (int y = 0; y < GEN_H; y++) {
            float t = y / (float) (GEN_H - 1);
            for (int x = 0; x < GEN_W; x++) {
                int c;
                if (y < crimp || y >= GEN_H - crimp) {
                    // silver crimped ends with vertical ridges
                    int v = (x % 6) < 3 ? 0xC9 : 0xA8;
                    c = argb(255, v, v, Math.min(255, v + 10));
                } else {
                    float k = 1.18f - t * 0.45f; // lighter top, darker bottom
                    // diagonal sheen band
                    float d = Math.abs((x + y * 0.55f) / GEN_W - 0.95f);
                    float sheen = d < 0.12f ? (0.12f - d) / 0.12f * 0.35f : 0f;
                    int r = (int) Mth.clamp(((rgb >> 16) & 0xFF) * k + 255 * sheen, 0, 255);
                    int g = (int) Mth.clamp(((rgb >> 8) & 0xFF) * k + 255 * sheen, 0, 255);
                    int b = (int) Mth.clamp((rgb & 0xFF) * k + 255 * sheen, 0, 255);
                    c = argb(255, r, g, b);
                }
                // jagged outer edge of the crimps (3 px saw teeth)
                int tooth = 3 - Math.abs((x % 6) - 3);
                if (y < tooth || y >= GEN_H - tooth) c = 0;
                img.setPixelRGBA(x, y, toAbgr(c));
            }
        }
        // a soft white ring in the lower half (generic emblem, no trademark)
        float cx = GEN_W / 2f, cy = GEN_H * 0.70f, rOut = GEN_W * 0.27f, rIn = GEN_W * 0.20f;
        for (int y = (int) (cy - rOut) - 1; y <= cy + rOut + 1; y++)
            for (int x = (int) (cx - rOut) - 1; x <= cx + rOut + 1; x++) {
                if (x < 0 || y < 0 || x >= GEN_W || y >= GEN_H) continue;
                float dd = (float) Math.hypot(x + 0.5f - cx, y + 0.5f - cy);
                float a = Mth.clamp(Math.min(rOut - dd, dd - rIn) + 0.5f, 0, 1) * 0.55f;
                if (a <= 0) continue;
                img.setPixelRGBA(x, y, mix(img.getPixelRGBA(x, y), 0xFFFFFFFF, a));
            }
        return img;
    }

    // ------------------------------------------------------------------ products

    /** art: product photo -> background removed, trimmed, at most MAX_H tall. New image. */
    static NativeImage product(NativeImage photo) {
        try (NativeImage clean = removeBackground(photo)) {
            return cropFit(clean, opaqueBounds(clean), MAX_H);
        }
    }

    /** art: a logo -> trimmed (alpha / near-white margins), at most MAX_H tall. New image. */
    static NativeImage logoImage(NativeImage logo) {
        try (NativeImage clean = trimCopy(logo)) {
            return fit(clean, MAX_H);
        }
    }

    // ------------------------------------------------------------------ pixel helpers (ABGR ints, as NativeImage)

    /**
     * art: copy with the background made transparent: a flood fill from the border over near-white, low-saturation or
     * already transparent pixels (product photos are shot on white). Inner white areas are kept.
     */
    static NativeImage removeBackground(NativeImage src) {
        int w = src.getWidth(), h = src.getHeight();
        NativeImage out = new NativeImage(w, h, true);
        out.copyFrom(src);
        if (hasAlpha(src)) return out; // art: already cut out (Pocket wrappers, logos): white parts belong to the image
        boolean[] seen = new boolean[w * h];
        int[] queue = new int[w * h];
        int head = 0, tail = 0;
        for (int x = 0; x < w; x++) {
            tail = seed(out, seen, queue, tail, x, 0, w);
            tail = seed(out, seen, queue, tail, x, h - 1, w);
        }
        for (int y = 0; y < h; y++) {
            tail = seed(out, seen, queue, tail, 0, y, w);
            tail = seed(out, seen, queue, tail, w - 1, y, w);
        }
        while (head < tail) {
            int p = queue[head++], x = p % w, y = p / w;
            out.setPixelRGBA(x, y, 0);
            if (x > 0) tail = seed(out, seen, queue, tail, x - 1, y, w);
            if (x < w - 1) tail = seed(out, seen, queue, tail, x + 1, y, w);
            if (y > 0) tail = seed(out, seen, queue, tail, x, y - 1, w);
            if (y < h - 1) tail = seed(out, seen, queue, tail, x, y + 1, w);
        }
        return out;
    }

    private static int seed(NativeImage img, boolean[] seen, int[] queue, int tail, int x, int y, int w) {
        int p = y * w + x;
        if (seen[p]) return tail;
        seen[p] = true;
        if (!background(img.getPixelRGBA(x, y))) return tail;
        queue[tail] = p;
        return tail + 1;
    }

    /** art: does the image already have a transparent background (any corner mostly transparent)? */
    static boolean hasAlpha(NativeImage img) {
        int w = img.getWidth() - 1, h = img.getHeight() - 1;
        return (img.getPixelRGBA(0, 0) >>> 24) < 24 || (img.getPixelRGBA(w, 0) >>> 24) < 24
                || (img.getPixelRGBA(0, h) >>> 24) < 24 || (img.getPixelRGBA(w, h) >>> 24) < 24;
    }

    /** art: transparent, or near-white and grey (min channel >= 236, spread <= 14). ABGR. */
    static boolean background(int abgr) {
        if ((abgr >>> 24) < 24) return true;
        int r = abgr & 0xFF, g = (abgr >> 8) & 0xFF, b = (abgr >> 16) & 0xFF;
        int mn = Math.min(r, Math.min(g, b)), mx = Math.max(r, Math.max(g, b));
        return mn >= 236 && mx - mn <= 14;
    }

    /** art: {x0, y0, x1, y1} (exclusive) of the pixels with alpha >= 24; the whole image if none. */
    static int[] opaqueBounds(NativeImage img) {
        int w = img.getWidth(), h = img.getHeight(), x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                if ((img.getPixelRGBA(x, y) >>> 24) >= 24) {
                    if (x < x0) x0 = x;
                    if (x > x1) x1 = x;
                    if (y < y0) y0 = y;
                    if (y > y1) y1 = y;
                }
        if (x1 < 0) return new int[]{0, 0, w, h};
        return new int[]{x0, y0, x1 + 1, y1 + 1};
    }

    /** art: copy trimmed to its non-background bounds (transparent or near-white margins only; nothing made transparent). */
    static NativeImage trimCopy(NativeImage src) {
        if (hasAlpha(src)) return cropFit(src, opaqueBounds(src), Integer.MAX_VALUE); // art: white text on a clear logo stays
        int w = src.getWidth(), h = src.getHeight(), x0 = w, y0 = h, x1 = -1, y1 = -1;
        for (int y = 0; y < h; y++)
            for (int x = 0; x < w; x++)
                if (!background(src.getPixelRGBA(x, y))) {
                    if (x < x0) x0 = x;
                    if (x > x1) x1 = x;
                    if (y < y0) y0 = y;
                    if (y > y1) y1 = y;
                }
        int[] r = x1 < 0 ? new int[]{0, 0, w, h} : new int[]{x0, y0, x1 + 1, y1 + 1};
        return cropFit(src, r, Integer.MAX_VALUE);
    }

    /** art: the sub-rectangle r of src, scaled down to at most maxH tall. New image. */
    static NativeImage cropFit(NativeImage src, int[] r, int maxH) {
        int tw = Math.max(1, r[2] - r[0]), th = Math.max(1, r[3] - r[1]);
        float s = Math.min(1f, maxH / (float) th);
        int ow = Math.max(1, Math.round(tw * s)), oh = Math.max(1, Math.round(th * s));
        NativeImage out = new NativeImage(ow, oh, true);
        src.resizeSubRectTo(r[0], r[1], tw, th, out);
        return out;
    }

    /** art: copy scaled down to at most maxH tall. New image. */
    static NativeImage fit(NativeImage src, int maxH) {
        return cropFit(src, new int[]{0, 0, src.getWidth(), src.getHeight()}, maxH);
    }

    /** art: copies src onto dst at (ox, oy), replacing pixels (clipped). */
    private static void blit(NativeImage src, NativeImage dst, int ox, int oy) {
        for (int y = 0; y < src.getHeight(); y++) {
            int dy = oy + y;
            if (dy < 0 || dy >= dst.getHeight()) continue;
            for (int x = 0; x < src.getWidth(); x++) {
                int dx = ox + x;
                if (dx >= 0 && dx < dst.getWidth()) dst.setPixelRGBA(dx, dy, src.getPixelRGBA(x, y));
            }
        }
    }

    /** art: alpha-blends src over dst at (ox, oy) (clipped). */
    private static void blend(NativeImage src, NativeImage dst, int ox, int oy) {
        for (int y = 0; y < src.getHeight(); y++) {
            int dy = oy + y;
            if (dy < 0 || dy >= dst.getHeight()) continue;
            for (int x = 0; x < src.getWidth(); x++) {
                int dx = ox + x;
                if (dx < 0 || dx >= dst.getWidth()) continue;
                int s = src.getPixelRGBA(x, y);
                float a = (s >>> 24) / 255f;
                if (a <= 0) continue;
                int d = dst.getPixelRGBA(dx, dy);
                int outA = Math.max(s >>> 24, d >>> 24);
                dst.setPixelRGBA(dx, dy, (mix(d, s, a) & 0x00FFFFFF) | outA << 24);
            }
        }
    }

    /** art: per-channel mix of two ABGR colours (alpha taken from a). */
    static int mix(int a, int b, float t) {
        int r = Math.round((a & 0xFF) + ((b & 0xFF) - (a & 0xFF)) * t);
        int g = Math.round(((a >> 8) & 0xFF) + (((b >> 8) & 0xFF) - ((a >> 8) & 0xFF)) * t);
        int bl = Math.round(((a >> 16) & 0xFF) + (((b >> 16) & 0xFF) - ((a >> 16) & 0xFF)) * t);
        return (a & 0xFF000000) | (bl & 0xFF) << 16 | (g & 0xFF) << 8 | (r & 0xFF);
    }

    private static int shade(int abgr, float k) {
        int r = (int) ((abgr & 0xFF) * k), g = (int) (((abgr >> 8) & 0xFF) * k), b = (int) (((abgr >> 16) & 0xFF) * k);
        return (abgr & 0xFF000000) | b << 16 | g << 8 | r;
    }

    private static int argb(int a, int r, int g, int b) {
        return a << 24 | r << 16 | g << 8 | b;
    }

    private static int toAbgr(int argb) {
        return (argb & 0xFF00FF00) | (argb & 0xFF) << 16 | (argb >> 16) & 0xFF;
    }

    /** art: the set's colour, same formula as tcgshop's booster boxes (RGB). */
    public static int setColor(String set) {
        float hue = (((set == null ? 0 : set.hashCode()) >>> 8) & 0xFF) / 255f;
        return Mth.hsvToRgb(hue, 0.62f, 0.62f) & 0xFFFFFF;
    }
}
