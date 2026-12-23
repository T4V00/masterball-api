package dev.masterball.api.client.art;

/**
 * 2.2.0: the basic Energy symbols as round logos, shared by the generated Energy packs ({@link EnergyPackArt}) and the
 * Energy cards of original art mode ({@link OriginalArt}), so a pack and its cards show the same eight symbols.
 *
 * <p>Every glyph is our own simplification, described as a shape test in a unit square (u, v in -1..1, v pointing down):
 * grass = leaf, fire = three-tongued flame, water = droplet, lightning = bolt, psychic = eye, fighting = fist,
 * darkness = crescent moon with an eye, metal = gear around a triangle. Colorless (star), dragon (fang) and fairy
 * (sparkle) are included so every type letter has one. {@link #emblem} draws the full logo: a white rim, a radial
 * gradient disc in the type colour and the glyph with a soft shadow, anti-aliased by 4 x 4 supersampling.
 * Pure Java: no Minecraft classes, safe on any thread.
 */
public final class EnergyGlyphs {
    /** 2.2.0: the eight basic Energy types in pack order (TCG type letters). */
    public static final char[] BASIC = {'G', 'R', 'W', 'L', 'P', 'F', 'D', 'M'};
    /** 2.2.0: supersampling per axis. */
    private static final int SS = 4;

    private EnergyGlyphs() {}

    /** 2.2.0: the emblem colour of a type letter (ARGB). */
    public static int color(char type) {
        return switch (type) {
            case 'G' -> 0xFF3FA34D;
            case 'R' -> 0xFFE8452C;
            case 'W' -> 0xFF2D7FD3;
            case 'L' -> 0xFFF5C518;
            case 'P' -> 0xFF9B4FC9;
            case 'F' -> 0xFFC2652A;
            case 'D' -> 0xFF3A3A4A;
            case 'M' -> 0xFF9AA4B0;
            case 'N' -> 0xFFC9A227;
            case 'Y' -> 0xFFF28CC4;
            default -> 0xFFE4E1D6; // colorless
        };
    }

    /** 2.2.0: glyph ink for a type: dark on the bright discs (lightning, metal, colorless), white elsewhere. */
    public static int ink(char type) {
        return switch (type) {
            case 'L', 'M', 'C' -> 0xFF26262E;
            default -> 0xFFFFFFFF;
        };
    }

    /** 2.2.0: the type letter of a basic Energy card name ("Basic Fire Energy" -> 'R'), or 'C' when none matches. */
    public static char typeOfName(String name) {
        String n = name == null ? "" : name.toLowerCase(java.util.Locale.ROOT);
        if (n.contains("grass")) return 'G';
        if (n.contains("fire")) return 'R';
        if (n.contains("water")) return 'W';
        if (n.contains("lightning")) return 'L';
        if (n.contains("psychic")) return 'P';
        if (n.contains("fighting")) return 'F';
        if (n.contains("darkness")) return 'D';
        if (n.contains("metal")) return 'M';
        if (n.contains("fairy")) return 'Y';
        if (n.contains("dragon")) return 'N';
        return 'C';
    }

    // ------------------------------------------------------------------ shapes (u, v in -1..1, v down)

    /** 2.2.0: is (u, v) inside the glyph of this type? */
    public static boolean inside(char type, float u, float v) {
        return switch (type) {
            case 'G' -> leaf(u, v);
            case 'R' -> flame(u, v);
            case 'W' -> droplet(u, v);
            case 'L' -> poly(u, v, BOLT);
            case 'P' -> eye(u, v);
            case 'F' -> fist(u, v);
            case 'D' -> moon(u, v);
            case 'M' -> gear(u, v);
            case 'N' -> poly(u, v, FANG);
            case 'Y' -> sparkle(u, v);
            default -> poly(u, v, STAR);
        };
    }

    private static boolean circle(float u, float v, float cx, float cy, float r) {
        float dx = u - cx, dy = v - cy;
        return dx * dx + dy * dy <= r * r;
    }

    /** Teardrop: the circle (cx, cy, r) plus the cone from its tangent points to the tip (tx, ty). */
    private static boolean tear(float u, float v, float cx, float cy, float r, float tx, float ty) {
        if (circle(u, v, cx, cy, r)) return true;
        float ax = cx - tx, ay = cy - ty;
        float d = (float) Math.sqrt(ax * ax + ay * ay);
        if (d <= r) return false;
        ax /= d;
        ay /= d;
        float px = u - tx, py = v - ty;
        float along = px * ax + py * ay;
        float limit = (d * d - r * r) / d; // axial distance of the tangent points
        if (along < 0 || along > limit) return false;
        float across = Math.abs(px * -ay + py * ax);
        float half = (float) (r / Math.sqrt(d * d - r * r)) * along; // tan(half angle) * along
        return across <= half;
    }

    private static boolean roundRect(float u, float v, float x0, float y0, float x1, float y1, float r) {
        if (u < x0 || u > x1 || v < y0 || v > y1) return false;
        float cx = Math.max(x0 + r, Math.min(x1 - r, u)), cy = Math.max(y0 + r, Math.min(y1 - r, v));
        return circle(u, v, cx, cy, r);
    }

    private static boolean poly(float u, float v, float[] pts) {
        boolean c = false;
        int n = pts.length / 2;
        for (int i = 0, j = n - 1; i < n; j = i++) {
            float xi = pts[i * 2], yi = pts[i * 2 + 1], xj = pts[j * 2], yj = pts[j * 2 + 1];
            if ((yi > v) != (yj > v) && u < (xj - xi) * (v - yi) / (yj - yi) + xi) c = !c;
        }
        return c;
    }

    private static float[] star(int n, float ro, float ri, float cy) {
        float[] p = new float[n * 4];
        for (int i = 0; i < n * 2; i++) {
            double a = -Math.PI / 2 + i * Math.PI / n;
            float r = i % 2 == 0 ? ro : ri;
            p[i * 2] = (float) Math.cos(a) * r;
            p[i * 2 + 1] = cy + (float) Math.sin(a) * r;
        }
        return p;
    }

    private static final float[] BOLT = {0.18f, -0.92f, -0.46f, 0.10f, -0.06f, 0.10f, -0.26f, 0.92f, 0.50f, -0.22f, 0.10f, -0.22f, 0.40f, -0.92f};
    private static final float[] STAR = star(5, 0.86f, 0.36f, 0.06f);
    private static final float[] SPARK = star(4, 0.88f, 0.24f, 0f);
    private static final float[] FANG = {0f, -0.9f, 0.42f, -0.2f, 0.2f, 0.1f, 0.34f, 0.86f, -0.08f, 0.3f, -0.4f, 0.12f, -0.16f, -0.24f};

    /** Leaf on a diagonal: a lens (two circles), an accent midrib cut out, a short stem. */
    private static boolean leaf(float u, float v) {
        // rotate 45 degrees so the leaf runs bottom-left -> top-right
        float a = (u - v) * 0.7071f, b = (u + v) * 0.7071f;
        a /= 0.92f;
        b /= 0.92f;
        boolean lens = circle(a, b, 0, 0.52f, 0.98f) && circle(a, b, 0, -0.52f, 0.98f);
        if (lens) {
            if (Math.abs(b) < 0.055f && a > -0.66f && a < 0.62f) return false; // midrib
            // two pairs of side veins
            for (float vx : new float[]{-0.22f, 0.18f}) {
                float t = a - vx;
                if (t > 0 && t < 0.26f && Math.abs(Math.abs(b) - t * 0.9f) < 0.045f) return false;
            }
            return true;
        }
        return a < -0.62f && a > -0.98f && Math.abs(b) < 0.07f; // stem
    }

    private static boolean flame(float u, float v) {
        boolean body = tear(u, v, 0f, 0.30f, 0.46f, 0.06f, -0.92f) || tear(u, v, -0.30f, 0.40f, 0.30f, -0.62f, -0.30f)
                || tear(u, v, 0.30f, 0.40f, 0.30f, 0.64f, -0.20f);
        if (!body) return false;
        return !tear(u, v, 0f, 0.46f, 0.21f, -0.02f, -0.12f); // inner flame cut out
    }

    private static boolean droplet(float u, float v) {
        if (!tear(u, v, 0f, 0.26f, 0.56f, 0f, -0.9f)) return false;
        // highlight: a thin curved cut on the left
        float dx = u + 0.24f, dy = v - 0.24f;
        float d = (float) Math.sqrt(dx * dx + dy * dy);
        return !(u < -0.06f && v > -0.02f && v < 0.5f && Math.abs(d - 0.20f) < 0.055f && dx < 0.0f);
    }

    private static boolean eye(float u, float v) {
        boolean almond = circle(u, v, 0, 0.62f, 1.0f) && circle(u, v, 0, -0.62f, 1.0f);
        float r2 = u * u + v * v;
        if (r2 < 0.15f * 0.15f) return true;              // pupil
        if (r2 < 0.31f * 0.31f) return false;             // iris cut out
        if (almond) return !(Math.abs(Math.sqrt(r2) - 0.48f) < 0.035f); // thin inner ring
        // three lashes above
        for (float lx : new float[]{-0.42f, 0f, 0.42f}) {
            float top = -0.42f - (lx == 0 ? 0.12f : 0f);
            if (v < -0.3f && v > top - 0.26f && Math.abs(u - lx - (v - top) * lx * 0.4f) < 0.06f) return true;
        }
        return false;
    }

    private static boolean fist(float u, float v) {
        // fingers (four rounded bars, gaps between them), palm, thumb across the front
        float[][] f = {{-0.58f, -0.31f}, {-0.29f, -0.02f}, {0.00f, 0.27f}, {0.29f, 0.54f}};
        for (float[] s : f) if (roundRect(u, v, s[0], -0.66f, s[1], -0.02f, 0.13f)) return true;
        if (roundRect(u, v, -0.58f, -0.16f, 0.54f, 0.78f, 0.2f)) {
            // knuckle line + thumb outline cut out
            if (Math.abs(v - 0.06f) < 0.03f && u > -0.5f && u < 0.46f) return false;
            if (Math.abs(v - 0.30f) < 0.03f && u > -0.58f && u < 0.16f) return false;
            return true;
        }
        return roundRect(u, v, -0.78f, 0.06f, -0.4f, 0.46f, 0.16f);
    }

    private static boolean moon(float u, float v) {
        boolean crescent = circle(u, v, -0.06f, 0f, 0.82f) && !circle(u, v, 0.30f, -0.22f, 0.66f);
        if (crescent) return true;
        // a small eye in the hollow of the crescent
        float ex = 0.34f, ey = 0.22f;
        boolean almond = circle(u, v, ex, ey + 0.20f, 0.34f) && circle(u, v, ex, ey - 0.20f, 0.34f);
        return almond && !circle(u, v, ex, ey, 0.08f);
    }

    private static boolean gear(float u, float v) {
        float r = (float) Math.sqrt(u * u + v * v);
        double ang = Math.atan2(v, u) + Math.PI / 8;
        double seg = ((ang / (Math.PI * 2) * 8) % 1 + 1) % 1;
        float outer = seg < 0.5 ? 0.9f : 0.72f;
        if (r > outer) return false;
        if (r > 0.44f) return true; // gear ring
        // a triangle (pointing up) inside the hole
        return poly(u, v, TRI);
    }

    private static final float[] TRI = {0f, -0.34f, 0.30f, 0.20f, -0.30f, 0.20f};

    private static boolean sparkle(float u, float v) {
        return poly(u, v, SPARK) || circle(u, v, 0.52f, -0.52f, 0.14f) || circle(u, v, -0.5f, 0.5f, 0.1f);
    }

    // ------------------------------------------------------------------ emblem

    /**
     * 2.2.0: draws the round Energy logo centred at (cx, cy) with radius r onto the canvas (alpha-blended): a soft shadow,
     * a white rim, the type colour as a radial gradient and the glyph with its shadow. {@code rim} = false leaves the
     * white rim out (small badges).
     */
    static void emblem(Canvas c, float cx, float cy, float r, char type, boolean rim) {
        int col = color(type), ink = ink(type);
        int light = Canvas.lighten(col, 0.42f), dark = Canvas.darken(col, 0.38f);
        int rimOuter = type == 'D' ? 0xFFC9CCD6 : 0xFFF6F7F9, rimShade = type == 'D' ? 0xFF8F93A0 : 0xFFC4C9D2;
        float rimW = rim ? Math.max(1.2f, r * 0.13f) : 0f, inner = r - rimW, glyphR = inner * 0.80f;
        float shadowR = r + Math.max(1f, r * 0.06f);
        int x0 = (int) Math.floor(cx - shadowR - 1), x1 = (int) Math.ceil(cx + shadowR + 1);
        int y0 = (int) Math.floor(cy - shadowR - 1), y1 = (int) Math.ceil(cy + shadowR + 2);
        float sh = Math.max(0.04f, 1.2f / glyphR); // glyph shadow offset in glyph units
        for (int y = y0; y <= y1; y++)
            for (int x = x0; x <= x1; x++) {
                float ra = 0, ga = 0, ba = 0, aa = 0;
                for (int sy = 0; sy < SS; sy++)
                    for (int sx = 0; sx < SS; sx++) {
                        float px = x + (sx + 0.5f) / SS, py = y + (sy + 0.5f) / SS;
                        float dx = px - cx, dy = py - cy, d = (float) Math.sqrt(dx * dx + dy * dy);
                        int s;
                        if (d > r) {
                            // drop shadow below the disc
                            float dy2 = py - (cy + r * 0.05f), d2 = (float) Math.sqrt(dx * dx + dy2 * dy2);
                            if (d2 > shadowR) continue;
                            s = Canvas.alpha(0xFF000000, 0.22f * (1 - (d2 - r) / (shadowR - r + 0.001f)));
                        } else if (d > inner) {
                            // rim: light at the top, a little grey toward the bottom, a thin dark outer line
                            s = Canvas.mix(rimOuter, rimShade, (dy / r + 1) * 0.5f);
                            if (d > r - Math.max(0.6f, r * 0.025f)) s = Canvas.darken(s, 0.35f);
                        } else {
                            // disc: radial gradient from a highlight at the upper left
                            float hx = px - (cx - inner * 0.35f), hy = py - (cy - inner * 0.42f);
                            float t = Math.min(1f, (float) Math.sqrt(hx * hx + hy * hy) / (inner * 1.45f));
                            s = t < 0.5f ? Canvas.mix(light, col, t * 2) : Canvas.mix(col, dark, (t - 0.5f) * 2);
                            if (d > inner - Math.max(0.8f, inner * 0.05f)) s = Canvas.darken(s, 0.25f); // inner edge
                            float u = dx / glyphR, v = dy / glyphR;
                            if (inside(type, u, v)) s = ink;
                            else if (inside(type, u - sh, v - sh * 1.3f)) s = Canvas.darken(s, 0.32f); // glyph shadow
                        }
                        float a = (s >>> 24) / 255f;
                        ra += ((s >> 16) & 0xFF) * a;
                        ga += ((s >> 8) & 0xFF) * a;
                        ba += (s & 0xFF) * a;
                        aa += a;
                    }
                if (aa <= 0) continue;
                int n = SS * SS;
                int out = (Math.round(aa / n * 255) << 24) | (Math.round(ra / aa) << 16) | (Math.round(ga / aa) << 8) | Math.round(ba / aa);
                c.set(x, y, out);
            }
        // gloss: a soft white crescent on the upper part of the disc
        if (inner > 6) {
            for (int y = (int) (cy - inner); y < cy; y++)
                for (int x = (int) (cx - inner); x <= cx + inner; x++) {
                    float dx = x + 0.5f - cx, dy = y + 0.5f - cy;
                    if (dx * dx + dy * dy > (inner - 1) * (inner - 1)) continue;
                    float gx = dx, gy = dy + inner * 0.55f;
                    if (gx * gx + gy * gy > inner * inner * 0.62f) continue;
                    float k = 0.16f * (1 - (dy + inner) / inner);
                    if (k > 0) c.set(x, y, Canvas.alpha(0xFFFFFFFF, k));
                }
        }
    }

    /** 2.2.0: fills a polygon (absolute canvas coordinates, x/y pairs) anti-aliased 4 x 4 (Pocket rarity marks). */
    static void fillPoly(Canvas c, float[] pts, int argb) {
        float minX = Float.MAX_VALUE, minY = Float.MAX_VALUE, maxX = -Float.MAX_VALUE, maxY = -Float.MAX_VALUE;
        for (int i = 0; i < pts.length; i += 2) {
            minX = Math.min(minX, pts[i]);
            maxX = Math.max(maxX, pts[i]);
            minY = Math.min(minY, pts[i + 1]);
            maxY = Math.max(maxY, pts[i + 1]);
        }
        float a = (argb >>> 24) / 255f;
        for (int y = (int) Math.floor(minY); y <= (int) Math.ceil(maxY); y++)
            for (int x = (int) Math.floor(minX); x <= (int) Math.ceil(maxX); x++) {
                int hit = 0;
                for (int sy = 0; sy < SS; sy++)
                    for (int sx = 0; sx < SS; sx++)
                        if (poly(x + (sx + 0.5f) / SS, y + (sy + 0.5f) / SS, pts)) hit++;
                if (hit > 0) c.set(x, y, Canvas.alpha(argb, a * hit / (SS * SS)));
            }
    }

    /** 2.2.0: a star polygon centred at (cx, cy) in canvas coordinates. */
    static float[] starAt(float cx, float cy, int points, float ro, float ri) {
        float[] p = star(points, ro, ri, 0f);
        for (int i = 0; i < p.length; i += 2) {
            p[i] += cx;
            p[i + 1] += cy;
        }
        return p;
    }

    /** 2.2.0: a point inside the disc but clear of every glyph (for colour checks): centre + (0, r * 0.74). */
    public static float[] probe(float cx, float cy, float r) {
        return new float[]{cx, cy + r * 0.74f};
    }
}
