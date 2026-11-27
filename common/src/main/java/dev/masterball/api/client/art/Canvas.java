package dev.masterball.api.client.art;

/** ARGB pixel buffer with the few drawing operations the card painter needs (alpha-blended, clipped). */
final class Canvas {
    final int w, h;
    final int[] px;

    Canvas(int w, int h) {
        this.w = w;
        this.h = h;
        this.px = new int[w * h];
    }

    /** Blends an ARGB color over the pixel (full alpha = overwrite). */
    void set(int x, int y, int argb) {
        if (x < 0 || y < 0 || x >= w || y >= h) return;
        int a = argb >>> 24;
        if (a == 0) return;
        int i = y * w + x;
        if (a == 255) {
            px[i] = argb;
            return;
        }
        int d = px[i], da = d >>> 24;
        float fa = a / 255f, fd = da / 255f * (1 - fa), oa = fa + fd;
        if (oa <= 0) return;
        int r = Math.round((((argb >> 16) & 0xFF) * fa + ((d >> 16) & 0xFF) * fd) / oa);
        int g = Math.round((((argb >> 8) & 0xFF) * fa + ((d >> 8) & 0xFF) * fd) / oa);
        int b = Math.round(((argb & 0xFF) * fa + (d & 0xFF) * fd) / oa);
        px[i] = (Math.round(oa * 255) << 24) | (r << 16) | (g << 8) | b;
    }

    /** Replaces the pixel, alpha included (used to cut the rounded corners). */
    void put(int x, int y, int argb) {
        if (x < 0 || y < 0 || x >= w || y >= h) return;
        px[y * w + x] = argb;
    }

    int get(int x, int y) {
        return x < 0 || y < 0 || x >= w || y >= h ? 0 : px[y * w + x];
    }

    void fill(int x0, int y0, int x1, int y1, int argb) {
        for (int y = Math.max(0, y0); y < Math.min(h, y1); y++)
            for (int x = Math.max(0, x0); x < Math.min(w, x1); x++) set(x, y, argb);
    }

    void gradientV(int x0, int y0, int x1, int y1, int top, int bottom) {
        int n = Math.max(1, y1 - y0 - 1);
        for (int y = y0; y < y1; y++) fill(x0, y, x1, y + 1, mix(top, bottom, (y - y0) / (float) n));
    }

    void border(int x0, int y0, int x1, int y1, int argb) {
        fill(x0, y0, x1, y0 + 1, argb);
        fill(x0, y1 - 1, x1, y1, argb);
        fill(x0, y0 + 1, x0 + 1, y1 - 1, argb);
        fill(x1 - 1, y0 + 1, x1, y1 - 1, argb);
    }

    void disc(float cx, float cy, float r, int argb) {
        for (int y = (int) Math.floor(cy - r); y <= (int) Math.ceil(cy + r); y++)
            for (int x = (int) Math.floor(cx - r); x <= (int) Math.ceil(cx + r); x++) {
                float dx = x + 0.5f - cx, dy = y + 0.5f - cy;
                if (dx * dx + dy * dy <= r * r) set(x, y, argb);
            }
    }

    /** Rounded rectangle (radius 1-2 px corners cut), for pills and bars. */
    void pill(int x0, int y0, int x1, int y1, int argb) {
        fill(x0 + 1, y0, x1 - 1, y1, argb);
        fill(x0, y0 + 1, x0 + 1, y1 - 1, argb);
        fill(x1 - 1, y0 + 1, x1, y1 - 1, argb);
    }

    // ------------------------------------------------------------------ colors

    static int mix(int a, int b, float t) {
        t = Math.max(0, Math.min(1, t));
        int aa = a >>> 24, ar = (a >> 16) & 0xFF, ag = (a >> 8) & 0xFF, ab = a & 0xFF;
        int ba = b >>> 24, br = (b >> 16) & 0xFF, bg = (b >> 8) & 0xFF, bb = b & 0xFF;
        return (Math.round(aa + (ba - aa) * t) << 24) | (Math.round(ar + (br - ar) * t) << 16)
                | (Math.round(ag + (bg - ag) * t) << 8) | Math.round(ab + (bb - ab) * t);
    }

    static int alpha(int argb, float a) {
        return (Math.round(Math.max(0, Math.min(1, a)) * 255) << 24) | (argb & 0xFFFFFF);
    }

    static int lighten(int argb, float t) {
        return mix(argb, 0xFFFFFFFF, t);
    }

    static int darken(int argb, float t) {
        return mix(argb, argb & 0xFF000000, t); // toward black, same alpha
    }

    /** Perceived brightness 0-255. */
    static int luma(int argb) {
        return (((argb >> 16) & 0xFF) * 3 + ((argb >> 8) & 0xFF) * 6 + (argb & 0xFF)) / 10;
    }
}
