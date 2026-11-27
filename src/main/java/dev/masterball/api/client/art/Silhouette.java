package dev.masterball.api.client.art;

import java.util.ArrayList;
import java.util.List;
import java.util.Random;

/**
 * Procedural pixel-art silhouettes on a small grid ({@link #GW} x {@link #GH} cells): original monsters built from a seed
 * (body archetype + parts chosen and sized at random, so every card looks different but the same card is always the
 * same), and the symbols of Trainer cards (a person, an item, a tool, a building). Nothing is traced from existing art.
 */
final class Silhouette {
    static final int GW = 36, GH = 26;

    final boolean[][] cells = new boolean[GH][GW];
    /** Eye cells (x, y) of monsters. */
    final List<int[]> eyes = new ArrayList<>();
    /** true = it stands on the ground (bottom row); false = it floats (centered). */
    boolean grounded = true;

    private final Random r;
    /** While true, every primitive is also drawn mirrored on the other half (symmetric front views). */
    private boolean mirror;
    private boolean clear;

    private Silhouette(long seed) {
        this.r = new Random(seed);
    }

    // ------------------------------------------------------------------ monsters

    private enum Body { BIPED, BLOB, BIRD, QUAD, SERPENT, FISH, GHOST }

    /** type = TCG type letter (G R W L P F D M N Y C): it only biases which body shapes are likely. */
    static Silhouette monster(long seed, char type) {
        Silhouette s = new Silhouette(seed);
        int[] w = {3, 2, 2, 3, 1, 1, 1};
        switch (type) {
            case 'W' -> { w[5] += 4; w[4] += 2; }
            case 'R' -> { w[3] += 3; w[0] += 1; }
            case 'G' -> { w[1] += 3; w[3] += 1; }
            case 'L' -> { w[3] += 2; w[1] += 1; }
            case 'P' -> { w[6] += 3; w[0] += 2; }
            case 'F' -> w[0] += 5;
            case 'D' -> { w[3] += 2; w[6] += 2; }
            case 'M' -> { w[1] += 1; w[0] += 2; }
            case 'N' -> { w[4] += 4; w[3] += 1; w[2] += 1; }
            case 'Y' -> { w[1] += 3; w[0] += 1; }
            case 'C' -> { w[2] += 4; w[3] += 1; }
            default -> {}
        }
        int total = 0;
        for (int x : w) total += x;
        int pick = s.r.nextInt(total);
        Body body = Body.values()[0];
        for (int i = 0; i < w.length; i++) {
            if (pick < w[i]) { body = Body.values()[i]; break; }
            pick -= w[i];
        }
        switch (body) {
            case BIPED -> s.biped();
            case BLOB -> s.blob();
            case BIRD -> s.bird();
            case QUAD -> s.quad();
            case SERPENT -> s.serpent();
            case FISH -> s.fish();
            case GHOST -> s.ghost();
        }
        s.bumps(body == Body.BIPED || body == Body.BLOB || body == Body.BIRD || body == Body.GHOST);
        s.smooth();
        s.fit();
        return s;
    }

    private float f(float min, float max) {
        return min + r.nextFloat() * (max - min);
    }

    private void biped() {
        mirror = true;
        float bx = 18, bry = f(4.5f, 7f), brx = f(4f, 7.5f), leg = f(2.5f, 5.5f);
        float by = GH - 1 - leg - bry + 1.5f;
        ellipse(bx, by, brx, bry);
        float hr = f(3.5f, 5.5f), hy = by - bry - hr * f(0.2f, 0.6f);
        if (hy - hr < 1) hy = 1 + hr;
        ellipse(bx, hy, hr * f(1f, 1.35f), hr);
        float lx = bx - brx * f(0.35f, 0.55f), lt = f(1.6f, 2.6f);
        line(lx, by + bry * 0.6f, lx - f(0, 1.5f), GH - 1, lt);
        ellipse(lx - 1, GH - 1, lt + 0.6f, 1.1f);
        float ax = bx - brx * 0.85f, ay = by - bry * 0.3f;
        float ex = ax - f(2.5f, 6f), ey = ay + f(-5f, 5f);
        line(ax, ay, ex, ey, f(1.3f, 2.2f));
        if (r.nextBoolean()) disc(ex, ey, f(1f, 1.8f));
        switch (r.nextInt(6)) {
            case 0 -> tri(bx - hr * 0.75f, hy - hr * 0.4f, bx - hr * 0.15f, hy - hr * 0.85f, bx - hr - f(0.5f, 3f), hy - hr - f(3f, 6f));
            case 1 -> line(bx - hr * 0.45f, hy - hr * 0.6f, bx - hr * 0.6f - f(0, 2.5f), hy - hr - f(4f, 7f), 2f);
            case 2 -> ellipse(bx - hr * 0.8f, hy - hr * 0.8f, f(1.4f, 2.2f), f(1.4f, 2.2f));
            case 3 -> line(bx - hr * 0.4f, hy - hr * 0.8f, bx - hr - f(1f, 3f), hy - hr - f(2.5f, 5f), 1.2f);
            case 4 -> tri(bx - 1.6f, hy - hr + 1, bx + 1.6f, hy - hr + 1, bx, hy - hr - f(2.5f, 5f));
            default -> {}
        }
        if (r.nextInt(3) == 0) { // tail peeking out on both sides (spikes)
            tri(bx - brx + 0.5f, by + 1, bx - brx + 0.5f, by + 3, bx - brx - f(2f, 4f), by + f(-1f, 3f));
        }
        float ed = Math.max(1f, hr * f(0.3f, 0.5f));
        eye(bx - ed, hy + f(-1f, 0.5f), true);
        mirror = false;
    }

    private void blob() {
        mirror = true;
        float rx = f(6.5f, 11.5f), ry = f(5.5f, 9.5f), cy = GH - 1 - ry + 0.5f;
        ellipse(18, cy, rx, ry);
        ellipse(18 - rx * 0.55f, GH - 1, f(1.8f, 2.8f), 1.2f);
        switch (r.nextInt(5)) {
            case 0 -> { // antennae with a ball
                float tx = 18 - f(1.5f, 4f), ty = cy - ry - f(3f, 6f);
                line(18 - f(1f, 2.5f), cy - ry + 1, tx, ty, 1f);
                disc(tx, ty, f(1.2f, 1.9f));
            }
            case 1 -> { // sprout
                line(18, cy - ry + 1, 18, cy - ry - 3, 1f);
                tri(18, cy - ry - 3, 18 - f(3f, 6f), cy - ry - f(5f, 8f), 18 - 1, cy - ry - 1);
            }
            case 2 -> { // spikes along the top
                int n = 2 + r.nextInt(3);
                for (int i = 0; i < n; i++) {
                    double a = Math.PI * (0.55 + 0.4 * i / Math.max(1, n - 1));
                    float px = 18 + (float) Math.cos(a) * rx * 0.9f, py = cy - (float) Math.sin(a) * ry * 0.9f;
                    tri(px - 1.5f, py + 1, px + 1.5f, py + 1, px + (float) Math.cos(a) * 3, py - (float) Math.sin(a) * f(2.5f, 4.5f));
                }
            }
            case 3 -> ellipse(18 - rx * 0.7f, cy - ry * 0.75f, f(2f, 3.2f), f(2.5f, 4f)); // big ears
            default -> {}
        }
        if (r.nextBoolean()) line(18 - rx * 0.95f, cy + 1, 18 - rx - f(1.5f, 3.5f), cy + f(-2f, 2f), 1.6f); // little arms
        eye(18 - Math.max(1.5f, rx * f(0.25f, 0.4f)), cy - ry * f(0.1f, 0.4f), true);
        mirror = false;
    }

    private void bird() {
        mirror = true;
        float brx = f(3.2f, 5f), bry = f(4.5f, 6.5f), by = f(12f, 15f);
        ellipse(18, by, brx, bry);
        float hr = f(2.8f, 4.2f), hy = by - bry - hr * 0.5f;
        if (hy - hr < 1) hy = 1 + hr;
        disc(18, hy, hr);
        boolean up = r.nextBoolean();
        float tipX = 18 - f(10f, 16.5f), tipY = up ? by - f(5f, 11f) : by + f(-1f, 4f);
        tri(18 - brx + 1, by - bry * 0.5f, 18 - brx + 1, by + bry * 0.4f, tipX, tipY);
        for (int i = 0; i < 3; i++) { // ragged feathers under the wing
            float t = 0.3f + 0.25f * i;
            float fx = 18 - brx + (tipX - 18 + brx) * t, fy = by + bry * 0.4f + (tipY - by - bry * 0.4f) * t;
            tri(fx - 1.2f, fy - 1, fx + 1.2f, fy - 1, fx - 0.5f, fy + f(1.5f, 3f));
        }
        tri(18 - 2, by + bry - 1, 18, by + bry - 1, 18 - f(1.5f, 3.5f), by + bry + f(2.5f, 5f));
        line(18 - 1.5f, by + bry - 0.5f, 18 - 1.8f, GH - 1, 1f);
        if (r.nextBoolean()) line(18 - 0.5f, hy - hr + 0.5f, 18 - f(2f, 4f), hy - hr - f(2f, 4.5f), 1.1f); // crest
        eye(18 - Math.max(1f, hr * 0.45f), hy - 0.3f, true);
        mirror = false;
        tri(17, hy + hr * 0.35f, 19, hy + hr * 0.35f, 18, hy + hr * 0.35f + f(1.5f, 2.5f)); // beak
        grounded = !up;
    }

    private void quad() {
        float brx = f(6.5f, 9.5f), bry = f(3.2f, 5f), leg = f(2.5f, 5f), bx = 14;
        float by = GH - 1 - leg - bry * 0.6f;
        ellipse(bx, by, brx, bry);
        float hr = f(2.8f, 4.2f), hx = bx + brx * 0.85f + 1.5f, hy = by - bry - f(0.5f, 3f);
        line(bx + brx * 0.6f, by - 1, hx, hy, f(2f, 3.2f));
        disc(hx, hy, hr);
        ellipse(hx + hr * 0.85f, hy + hr * 0.35f, hr * f(0.5f, 0.9f), hr * 0.5f);
        float lt = f(1.6f, 2.4f);
        for (float k : new float[]{-0.65f, -0.3f, 0.3f, 0.65f}) {
            float lx = bx + brx * k;
            line(lx, by + bry * 0.3f, lx + f(-0.6f, 0.6f), GH - 1, lt);
        }
        float tx = bx - brx + 0.5f, ty = by - 0.5f;
        switch (r.nextInt(4)) {
            case 0 -> { // long curled tail with a tip
                float mx = tx - f(2f, 4f), my = ty - f(1.5f, 4f), ex = mx - f(0.5f, 2f), ey = my - f(3f, 6f);
                line(tx, ty, mx, my, 1.4f);
                line(mx, my, ex, ey, 1.2f);
                disc(ex, ey, f(1.4f, 2.4f));
            }
            case 1 -> ellipse(tx - 2.5f, ty - 2, f(2.5f, 3.5f), f(1.8f, 2.6f)); // bushy
            case 2 -> tri(tx + 1, ty - 1.5f, tx + 1, ty + 1.5f, tx - f(4f, 7f), ty - f(-1f, 3f)); // pointy
            default -> {}
        }
        tri(hx - hr * 0.6f, hy - hr * 0.5f, hx, hy - hr * 0.8f, hx - hr * 0.5f - f(0, 2f), hy - hr - f(2f, 5f));
        if (r.nextBoolean()) tri(hx + hr * 0.1f, hy - hr * 0.7f, hx + hr * 0.6f, hy - hr * 0.5f, hx + f(0f, 1.5f), hy - hr - f(1.5f, 4f));
        if (r.nextInt(3) == 0) { // back spikes / mane
            int n = 2 + r.nextInt(3);
            for (int i = 0; i < n; i++) {
                float sx = bx - brx * 0.5f + i * brx * 1.0f / n;
                tri(sx - 1.3f, by - bry + 0.8f, sx + 1.3f, by - bry + 0.8f, sx - 0.6f, by - bry - f(1.5f, 3.5f));
            }
        }
        eye(hx + 0.6f, hy - 0.8f, false);
        if (r.nextBoolean()) flip();
    }

    private void serpent() {
        float a = f(1.8f, 4f), t0 = f(2.2f, 3.4f), base = f(18f, 21f), waves = f(1.2f, 2.2f), phase = f(0, 6.28f);
        float lastX = 0, lastY = 0;
        for (int i = 0; i <= 60; i++) {
            float s = i / 60f;
            float x = 3 + s * 24, y = base - a * (float) Math.sin(phase + s * Math.PI * waves);
            disc(x, y, t0 * (0.45f + 0.55f * s));
            lastX = x;
            lastY = y;
        }
        float hx = lastX + f(1.5f, 3f), hy = f(6f, 10f);
        line(lastX, lastY, hx, hy, t0);
        ellipse(hx + 1.5f, hy, f(3.2f, 4.2f), f(2.2f, 3f));
        ellipse(hx + 4f, hy + 1.2f, 1.8f, 1.1f);
        if (r.nextBoolean()) line(hx, hy - 1.5f, hx - f(2f, 4f), hy - f(3f, 5f), 1.1f); // horn
        if (r.nextBoolean()) {
            for (int i = 1; i <= 3; i++) {
                float s = 0.25f * i, x = 3 + s * 24, y = base - a * (float) Math.sin(phase + s * Math.PI * waves) - t0 * (0.45f + 0.55f * s);
                tri(x - 1.5f, y + 1, x + 1.5f, y + 1, x - 1, y - f(2f, 3.5f));
            }
        }
        eye(hx + 2f, hy - 0.8f, false);
        if (r.nextBoolean()) flip();
    }

    private void fish() {
        float rx = f(7f, 10f), ry = f(4.5f, 7f), cx = 17, cy = 13;
        ellipse(cx, cy, rx, ry);
        float tx = cx - rx + 1;
        tri(tx, cy, tx - f(4f, 6.5f), cy - f(3.5f, 6f), tx - f(4f, 6.5f), cy + f(3.5f, 6f));
        tri(cx - rx * 0.3f, cy - ry + 1, cx + rx * 0.3f, cy - ry + 1, cx - rx * f(0f, 0.4f), cy - ry - f(2.5f, 5f));
        tri(cx, cy + ry * 0.3f, cx + 2.5f, cy + ry * 0.3f, cx - f(1f, 3f), cy + ry + f(0.5f, 2.5f));
        if (r.nextBoolean()) line(cx + rx * 0.8f, cy + 1, cx + rx + f(2f, 4f), cy + f(2f, 4f), 1f); // whisker
        eye(cx + rx * f(0.45f, 0.65f), cy - ry * 0.25f, false);
        grounded = false;
        if (r.nextBoolean()) flip();
    }

    private void ghost() {
        mirror = true;
        float rx = f(5.5f, 8.5f), ry = f(5.5f, 7.5f), cy = f(9f, 11f);
        ellipse(18, cy, rx, ry);
        float freq = f(0.8f, 1.6f), amp = f(1f, 2.5f), bottom = cy + ry + f(2f, 5f);
        for (int x = 0; x < GW / 2; x++) {
            float X = x + 0.5f, dx = Math.abs(X - 18);
            if (dx > rx * 0.95f) continue;
            float end = bottom + amp * (float) Math.sin(dx * freq);
            line(X, cy, X, end, 0.55f);
        }
        line(18 - rx * 0.9f, cy + 1, 18 - rx - f(2f, 4f), cy + f(-3f, 2f), 1.4f);
        if (r.nextBoolean()) tri(18 - rx * 0.5f, cy - ry * 0.6f, 18 - rx * 0.1f, cy - ry, 18 - rx * 0.7f - f(0, 2f), cy - ry - f(2f, 4f));
        float ed = Math.max(1.5f, rx * f(0.25f, 0.4f));
        eye(18 - ed, cy - f(0f, 1.5f), true);
        mirror = false;
        grounded = false;
    }

    // ------------------------------------------------------------------ trainer symbols

    /** A person (Supporter / generic Trainer): body, pose and hair or hat chosen by the seed. */
    static Silhouette person(long seed) {
        Silhouette s = new Silhouette(seed);
        s.mirror = true;
        float hx = 18, hy = 5.5f, hr = s.f(2.9f, 3.5f);
        s.disc(hx, hy, hr);
        s.line(18, hy + hr - 0.5f, 18, 10, 2f);
        float sh = s.f(4.5f, 6f), wa = s.f(3f, 4f);
        for (int y = 10; y <= 17; y++) {
            float t = (y - 10) / 7f, half = sh + (wa - sh) * t;
            s.line(18 - half, y + 0.5f, 18, y + 0.5f, 0.6f);
        }
        boolean coat = s.r.nextInt(3) == 0;
        if (coat) s.tri(18 - wa, 16, 18, 16, 18 - wa - s.f(1.5f, 3f), 21.5f);
        float lx = 18 - s.f(1.6f, 2.4f);
        s.line(lx, 17, lx - s.f(0, 1f), GH - 1, 2.2f);
        s.ellipse(lx - 0.6f, GH - 1, 2f, 1f);
        int pose = s.r.nextInt(3); // 0 arms down, 1 hands on hips, 2 one arm raised (asymmetric, below)
        if (pose == 1) {
            s.line(18 - sh + 0.5f, 10.8f, 18 - sh - 2.2f, 14f, 1.6f);
            s.line(18 - sh - 2.2f, 14f, 18 - wa - 0.3f, 16.5f, 1.6f);
        } else {
            s.line(18 - sh + 0.5f, 10.8f, 18 - sh - s.f(0.8f, 1.8f), 18f, 1.7f);
        }
        switch (s.r.nextInt(4)) {
            case 0 -> { // cap with brim
                s.ellipse(hx, hy - hr * 0.55f, hr + 0.3f, hr * 0.6f);
                s.mirror = false;
                s.line(hx, hy - 1.2f, hx + hr + 2.5f, hy - 1.2f, 0.8f);
                s.mirror = true;
            }
            case 1 -> { // spiky hair
                for (int i = 0; i < 3; i++) {
                    float px = hx - hr * (0.2f + 0.35f * i);
                    s.tri(px - 1.3f, hy - hr * 0.4f, px + 1.3f, hy - hr * 0.4f, px - 0.8f * i, hy - hr - s.f(1.5f, 3f));
                }
            }
            case 2 -> s.ellipse(hx, hy + 2.5f, hr + 1.2f, hr + 1.8f); // long hair behind the head
            default -> s.ellipse(hx, hy - hr * 0.7f, hr * 0.9f, hr * 0.5f); // short hair
        }
        s.mirror = false;
        if (pose == 2) s.line(18 + sh - 0.5f, 10.8f, 18 + sh + s.f(2f, 4f), s.f(1.5f, 4f), 1.7f);
        else if (pose == 0 && s.r.nextBoolean()) s.ellipse(18 + sh + 1.5f, 17.5f, 1.8f, 2.4f); // bag / clipboard in hand
        s.fit();
        return s;
    }

    /** An item (Item / Pokémon Tool): ball, potion, flask, rod, case, berry, scroll; tools: belt, helmet, cape, charm. */
    static Silhouette item(long seed, boolean tool, String name) {
        Silhouette s = new Silhouette(seed);
        int kind = tool ? 7 + s.r.nextInt(4) : s.r.nextInt(7);
        int hinted = itemHint(name);
        if (hinted >= 0) kind = hinted;
        switch (kind) {
            case 0 -> { // ball: band and button cut out
                s.disc(18, 13, 10f);
                s.clear = true;
                s.line(7, 13.5f, 29, 13.5f, 1.2f);
                s.disc(18, 13, 3.4f);
                s.clear = false;
                s.disc(18, 13, 2.1f);
            }
            case 1 -> { // potion with a label
                s.ellipse(18, 18, 6f, 6.5f);
                s.line(18, 12, 18, 6, 3.4f);
                s.line(14.5f, 5, 21.5f, 5, 1.4f);
                s.clear = true;
                s.line(14, 18.5f, 22, 18.5f, 1f);
                s.clear = false;
            }
            case 2 -> { // flask
                s.tri(18, 8, 7, GH - 1, 29, GH - 1);
                s.line(18, 10, 18, 3, 3.6f);
                s.line(15, 2.5f, 21, 2.5f, 1.2f);
            }
            case 3 -> { // rod with a ring
                s.line(10, GH - 2, 24, 7, 2f);
                s.disc(25.5f, 5, 4.2f);
                s.clear = true;
                s.disc(25.5f, 5, 2.2f);
                s.clear = false;
            }
            case 4 -> { // case with a handle
                s.fillRect(7, 11, 29, GH - 1);
                s.disc(18, 9.5f, 4.5f);
                s.clear = true;
                s.disc(18, 9.5f, 2.6f);
                s.line(7, 16.5f, 29, 16.5f, 1f);
                s.clear = false;
            }
            case 5 -> { // berry with leaves
                s.disc(18, 16, 8f);
                s.line(18, 8, 18, 4, 1f);
                s.tri(18, 5, 26, 1, 23, 7);
                s.tri(18, 5, 11, 2, 13, 7);
            }
            case 6 -> { // scroll
                s.fillRect(9, 6, 27, 21);
                s.line(8, 5.5f, 28, 5.5f, 1.8f);
                s.line(8, 21.5f, 28, 21.5f, 1.8f);
                s.clear = true;
                for (int y = 9; y <= 17; y += 3) s.line(12, y + 0.5f, 24, y + 0.5f, 1f);
                s.clear = false;
            }
            case 7 -> { // belt / band
                s.ellipse(18, 14, 13f, 6f);
                s.clear = true;
                s.ellipse(18, 13.5f, 10.5f, 3.6f);
                s.clear = false;
                s.fillRect(15, 15, 21, 21);
            }
            case 8 -> { // helmet with a visor
                s.ellipse(18, 15, 11f, 10f);
                s.clear = true;
                s.fillRect(0, 16, GW, GH);
                s.line(11, 13.5f, 25, 13.5f, 1f);
                s.clear = false;
                s.fillRect(7, 16, 29, 18);
            }
            case 9 -> { // cape
                s.mirror = true;
                s.tri(18, 3, 18, GH - 1, 7, GH - 1);
                s.ellipse(18, 4, 6f, 2.5f);
                s.mirror = false;
            }
            default -> { // charm on a chain
                for (int i = 0; i < 6; i++) s.disc(10 + i * 1.6f, 2 + i * 1.7f, 0.9f);
                for (int i = 0; i < 6; i++) s.disc(26 - i * 1.6f, 2 + i * 1.7f, 0.9f);
                s.disc(18, 17, 6.5f);
                s.clear = true;
                s.disc(18, 17, 3f);
                s.clear = false;
                s.tri(16, 15, 20, 15, 18, 20);
            }
        }
        s.grounded = false;
        s.fit();
        return s;
    }

    /** Item shape suggested by the (normalized, uppercase) card name, or -1 to let the seed choose. */
    private static int itemHint(String name) {
        if (name == null) return -1;
        String[][] words = {
                {"BALL"}, {"POTION", "SPRAY", "HEAL", "WATER", "JUICE", "TEA", "MILK", "LEMONADE"}, {"FLASK", "VESSEL", "BOTTLE", "JAR"},
                {"ROD", "STAFF", "WAND", "STICK", "CANE"}, {"BOX", "CASE", "BAG", "CAPSULE", "MACHINE", "DEVICE", "KIT"},
                {"BERRY", "APPLE", "FRUIT"}, {"SCROLL", "CARD", "TICKET", "PASS", "MAP", "LETTER", "BOOK", "NOTE", "ORDERS"},
                {"BELT", "BAND", "RING"}, {"HELMET", "GOGGLES", "MASK", "HAT", "GLASSES"}, {"CAPE", "VEST", "CLOAK"},
                {"CHARM", "AMULET", "STONE", "PENDANT", "CRYSTAL", "SHARD", "GEM", "ORB"}};
        for (String w : name.split("[^A-Z]+"))
            for (int k = 0; k < words.length; k++)
                for (String x : words[k]) if (w.equals(x)) return k;
        return -1;
    }

    /** A building (Stadium): hall with columns, tower or dome. */
    static Silhouette stadium(long seed) {
        Silhouette s = new Silhouette(seed);
        int kind = s.r.nextInt(3);
        if (kind == 0) {
            float apex = s.f(5f, 7.5f);
            s.fillRect(5, 14, 31, GH);
            s.tri(2, 14.5f, 34, 14.5f, 18, apex);
            s.clear = true;
            for (int x = 8; x <= 26; x += 6) s.fillRect(x, 17, x + 2, GH - 1);
            s.clear = false;
            s.line(18, apex, 18, apex - 4.5f, 0.7f); // flag
            s.tri(18.5f, apex - 5, 18.5f, apex - 2.5f, 23, apex - 3.8f);
        } else if (kind == 1) {
            s.fillRect(13, 6, 23, GH);
            s.fillRect(5, 15, 31, GH);
            s.tri(12, 6.5f, 24, 6.5f, 18, 1);
            s.clear = true;
            s.fillRect(16, 9, 20, 12);
            s.fillRect(16, 20, 20, GH);
            s.clear = false;
        } else {
            s.ellipse(18, GH - 1, 14f, 13f);
            s.clear = true;
            s.line(5, 18.5f, 31, 18.5f, 1f);
            s.fillRect(15, 20, 21, GH);
            s.clear = false;
        }
        s.fit();
        return s;
    }

    // ------------------------------------------------------------------ primitives

    private void cell(int x, int y) {
        if (x < 0 || y < 0 || x >= GW || y >= GH) return;
        cells[y][x] = !clear;
        if (mirror) {
            int mx = GW - 1 - x;
            cells[y][mx] = !clear;
        }
    }

    private void ellipse(float cx, float cy, float rx, float ry) {
        if (rx <= 0 || ry <= 0) return;
        for (int y = 0; y < GH; y++)
            for (int x = 0; x < GW; x++) {
                float dx = (x + 0.5f - cx) / rx, dy = (y + 0.5f - cy) / ry;
                if (dx * dx + dy * dy <= 1f) cell(x, y);
            }
    }

    private void disc(float cx, float cy, float r) {
        ellipse(cx, cy, r, r);
    }

    private void line(float x0, float y0, float x1, float y1, float thick) {
        float len = (float) Math.hypot(x1 - x0, y1 - y0);
        int n = Math.max(1, Math.round(len * 3));
        float rad = Math.max(0.5f, thick / 2f);
        for (int i = 0; i <= n; i++) {
            float t = i / (float) n;
            disc(x0 + (x1 - x0) * t, y0 + (y1 - y0) * t, rad);
        }
    }

    private void tri(float ax, float ay, float bx, float by, float cx, float cy) {
        float d = (by - cy) * (ax - cx) + (cx - bx) * (ay - cy);
        if (Math.abs(d) < 1e-4f) return;
        for (int y = 0; y < GH; y++)
            for (int x = 0; x < GW; x++) {
                float px = x + 0.5f, py = y + 0.5f;
                float l1 = ((by - cy) * (px - cx) + (cx - bx) * (py - cy)) / d;
                float l2 = ((cy - ay) * (px - cx) + (ax - cx) * (py - cy)) / d;
                if (l1 >= -0.02f && l2 >= -0.02f && 1 - l1 - l2 >= -0.02f) cell(x, y);
            }
    }

    private void fillRect(int x0, int y0, int x1, int y1) {
        for (int y = y0; y < y1; y++) for (int x = x0; x < x1; x++) cell(x, y);
    }

    private void eye(float x, float y, boolean pair) {
        int ex = (int) Math.floor(x), ey = (int) Math.floor(y);
        eyes.add(new int[]{ex, ey});
        if (pair) eyes.add(new int[]{GW - 1 - ex, ey});
    }

    // ------------------------------------------------------------------ finishing

    /** A few random lumps on the outline (mirrored when symmetric), so similar bodies still differ. */
    private void bumps(boolean symmetric) {
        int n = r.nextInt(4);
        mirror = symmetric;
        for (int i = 0; i < n; i++) {
            int tries = 0;
            while (tries++ < 40) {
                int x = r.nextInt(symmetric ? GW / 2 : GW), y = r.nextInt(GH);
                if (cells[y][x] && edge(x, y)) {
                    disc(x + 0.5f + f(-1, 1), y + 0.5f + f(-1, 1), f(0.8f, 1.5f));
                    break;
                }
            }
        }
        mirror = false;
    }

    private boolean edge(int x, int y) {
        return !at(x - 1, y) || !at(x + 1, y) || !at(x, y - 1) || !at(x, y + 1);
    }

    boolean at(int x, int y) {
        return x >= 0 && y >= 0 && x < GW && y < GH && cells[y][x];
    }

    /** Removes lonely cells and fills one-cell holes (cleaner pixel art). */
    private void smooth() {
        boolean[][] out = new boolean[GH][GW];
        for (int y = 0; y < GH; y++)
            for (int x = 0; x < GW; x++) {
                int n = (at(x - 1, y) ? 1 : 0) + (at(x + 1, y) ? 1 : 0) + (at(x, y - 1) ? 1 : 0) + (at(x, y + 1) ? 1 : 0);
                out[y][x] = cells[y][x] ? n >= 1 : n >= 4;
            }
        for (int y = 0; y < GH; y++) System.arraycopy(out[y], 0, cells[y], 0, GW);
    }

    private void flip() {
        for (boolean[] row : cells)
            for (int x = 0; x < GW / 2; x++) {
                boolean t = row[x];
                row[x] = row[GW - 1 - x];
                row[GW - 1 - x] = t;
            }
        for (int[] e : eyes) e[0] = GW - 1 - e[0];
    }

    /** Centers the shape horizontally; grounded shapes touch the bottom row, floating ones are centered. */
    private void fit() {
        int minX = GW, maxX = -1, minY = GH, maxY = -1;
        for (int y = 0; y < GH; y++)
            for (int x = 0; x < GW; x++)
                if (cells[y][x]) {
                    minX = Math.min(minX, x);
                    maxX = Math.max(maxX, x);
                    minY = Math.min(minY, y);
                    maxY = Math.max(maxY, y);
                }
        if (maxX < 0) return;
        int dx = (GW - 1 - maxX - minX) / 2;
        int dy = grounded ? GH - 1 - maxY : (GH - 1 - maxY - minY) / 2;
        if (dx == 0 && dy == 0) return;
        boolean[][] out = new boolean[GH][GW];
        for (int y = 0; y < GH; y++)
            for (int x = 0; x < GW; x++)
                if (cells[y][x]) {
                    int nx = x + dx, ny = y + dy;
                    if (nx >= 0 && ny >= 0 && nx < GW && ny < GH) out[ny][nx] = true;
                }
        for (int y = 0; y < GH; y++) System.arraycopy(out[y], 0, cells[y], 0, GW);
        for (int[] e : eyes) {
            e[0] += dx;
            e[1] += dy;
        }
    }
}
