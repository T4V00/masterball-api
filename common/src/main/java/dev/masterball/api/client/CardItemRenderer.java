package dev.masterball.api.client;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import dev.masterball.api.card.CardInfo;
import dev.masterball.api.platform.ClientPlatform;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

/**
 * Draws cards and packs (builtin/entity models: card_template / pack_template).
 *
 * <p>Geometry (model space, 0-1): the card is {@link #CARD_H} tall and {@link #CARD_W} wide, centered at
 * (0.5; 0.625; 0) with the face toward +Z; the back faces -Z. With the "fixed" transform (scale 2.2) a card is
 * {@link #FIXED_HEIGHT} blocks tall in a frame. MasterBall Traders Co. uses these measurements for display cases and sleeves.
 */
public final class CardItemRenderer implements ClientPlatform.ItemRenderer {
    public static final float CARD_H = 0.85f;
    public static final float CARD_RATIO = 63f / 88f;
    public static final float CARD_W = CARD_H * CARD_RATIO;
    public static final float CENTER_X = 0.5f, CENTER_Y = 0.625f;
    public static final float FIXED_SCALE = 2.2f;
    /** Height of the card drawn with ModelTransformationMode.FIXED. */
    public static final float FIXED_HEIGHT = CARD_H * FIXED_SCALE;
    public static final float PACK_RATIO = 0.56f, PACK_H = 0.9f;
    public static final ResourceLocation CARD_BACK = ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "textures/misc/card_back.png");

    private final boolean pack;

    public CardItemRenderer(boolean pack) {
        this.pack = pack;
    }

    @Override
    public void render(ItemStack stack, ItemDisplayContext mode, PoseStack m, MultiBufferSource vcp, int light, int overlay) {
        ResourceLocation id = CardInfo.id(stack);
        String set = CardInfo.setId(id);
        // API 1.2.0 (2.2.0): add-ons may draw some packs themselves (trainer kits, promos...)
        if (pack && PackDrawers.tryDraw(stack, id, set, CardInfo.packTier(id), mode, m, vcp, light, overlay)) return;
        boolean pocket = PocketLook.isPocketSet(set);
        float h = pack ? PACK_H : CARD_H, w = pack ? PACK_H * PACK_RATIO : CARD_W;
        float cy = pack ? 0.5f : CENTER_Y;
        // card art mode (original / official) is resolved by CardArt: same ids, the image pack serves the right picture
        ResourceLocation front = pack ? dev.masterball.api.client.images.CardTextures.orBack(CardInfo.packTexture(id), true)
                : dev.masterball.api.client.art.CardArt.faceOrBack(id);
        // art: no wrapper on disk yet: the generic pack is drawn, so ask for the official one (opt-in, throttled, off-thread)
        if (pack && front == dev.masterball.api.client.images.CardTextures.PACK_BACK)
            dev.masterball.api.client.images.PackArt.requestPack(CardInfo.setId(id));
        // 1.5.0: a face not loaded yet waits for the per-frame upload budget (CardTextures.throttled) behind the placeholder
        front = dev.masterball.api.client.images.CardTextures.throttled(front,
                pack ? dev.masterball.api.client.images.CardTextures.PACK_BACK : dev.masterball.api.client.art.CardArt.back());
        ResourceLocation back = pack ? front : dev.masterball.api.client.art.CardArt.back();
        float x0 = CENTER_X - w / 2, y0 = cy - h / 2, x1 = CENTER_X + w / 2, y1 = cy + h / 2;
        if (pocket && !pack) {
            pocketCard(stack, id, mode, m, vcp, front, back, x0, y0, x1, y1, light, overlay);
            return;
        }
        quad(m, vcp.getBuffer(dev.masterball.api.client.RenderTypeCache.entityCutout(front)), x0, y0, x1, y1, 0f, false, light, overlay);
        // 1.5.0: the back quad only when it can face the viewer (GUI slots, wall-hung cards: never), saving a draw call
        if (BackFaceTest.backVisible(m.last().pose(), x0, y0, x1, y1, BACK_Z))
            quad(m, vcp.getBuffer(dev.masterball.api.client.RenderTypeCache.entityCutout(back)), x0, y0, x1, y1, BACK_Z, true, light, overlay);
        // 2.2.0: a generated TCG Pocket pack gets the moving light sweep over its (slimmer) body
        if (pocket && pack && PocketLook.isGeneratedPocketTexture(CardInfo.packTexture(id))) {
            float inset = (x1 - x0) * dev.masterball.api.client.art.PocketPackArt.insetFraction();
            float u0 = PocketLook.sheenPhase(id) * 0.5f;
            sheet(m, vcp.getBuffer(dev.masterball.api.client.RenderTypeCache.entityTranslucent(PocketLook.SHEEN)), x0 + inset, y0, x1 - inset, y1, Z_SHEEN,
                    u0, 0f, u0 + 0.5f, 1f, 0x8CFFFFFF, FULL_BRIGHT, overlay);
        }
    }

    // ------------------------------------------------------------------ 2.2.0: TCG Pocket look

    /** 2.2.0: Pocket corner radius: the printed card's (about 6 % of the width) times 1.6. */
    public static final float POCKET_RADIUS = CARD_W * 0.06f * 1.6f;
    private static final float Z_RIM = 0.0006f, Z_SHEEN = 0.0012f, Z_PILL = 0.0018f;
    private static final int FULL_BRIGHT = 0xF000F0;
    private static final int ARC = 5;
    /**
     * 2.2.0: a TCG Pocket card: rounder corners (real geometry, not a mask), a thin silver-cyan rim on official images
     * (generated faces paint their own), a faint animated holographic sheen on every card (stronger on rares) and, in
     * inventory slots, the cyan POCKET tag in the top-right corner.
     */
    private static void pocketCard(ItemStack stack, ResourceLocation id, ItemDisplayContext mode, PoseStack m, MultiBufferSource vcp,
                                   ResourceLocation front, ResourceLocation back, float x0, float y0, float x1, float y1, int light, int overlay) {
        float r = POCKET_RADIUS;
        rounded(m, vcp.getBuffer(dev.masterball.api.client.RenderTypeCache.entityCutout(front)), x0, y0, x1, y1, r, 0f, false, 0xFFFFFFFF, light, overlay);
        if (BackFaceTest.backVisible(m.last().pose(), x0, y0, x1, y1, BACK_Z))
            rounded(m, vcp.getBuffer(dev.masterball.api.client.RenderTypeCache.entityCutout(back)), x0, y0, x1, y1, r, BACK_Z, true, 0xFFFFFFFF, light, overlay);
        if (!dev.masterball.api.client.art.CardArt.original())
            rim(m, vcp.getBuffer(dev.masterball.api.client.RenderTypeCache.entityCutout(PocketLook.MARKS)), x0, y0, x1, y1, r, (x1 - x0) * 0.022f, Z_RIM, light, overlay);
        dev.masterball.api.card.Rarity rarity = dev.masterball.api.card.Rarity.of(id);
        int alpha = rarity.tier >= 2 ? 0xB4 : rarity.tier == 1 ? 0x78 : 0x48;
        float u0 = PocketLook.sheenPhase(id) * 0.5f;
        VertexConsumer sheen = vcp.getBuffer(dev.masterball.api.client.RenderTypeCache.entityTranslucent(PocketLook.SHEEN));
        roundedUv(m, sheen, x0, y0, x1, y1, r, Z_SHEEN, u0, 0f, u0 + 0.5f, 1f, (alpha << 24) | 0xFFFFFF, FULL_BRIGHT, overlay);
        if (mode == ItemDisplayContext.GUI) {
            float pw = (x1 - x0) * 0.62f, ph = pw * 12f / 32f, inset = (x1 - x0) * 0.02f;
            sheet(m, vcp.getBuffer(dev.masterball.api.client.RenderTypeCache.entityCutout(PocketLook.PILL)), x1 - pw - inset, y1 - ph - inset, x1 - inset, y1 - inset, Z_PILL,
                    0f, 0f, 1f, 1f, 0xFFFFFFFF, FULL_BRIGHT, overlay);
        }
    }

    /** 2.2.0: unit-circle cos / sin of every outline point (4 corners x ARC + 1), computed once. */
    private static final float[] OUTLINE_COS = new float[4 * (ARC + 1)], OUTLINE_SIN = new float[4 * (ARC + 1)];

    static {
        int n = 0;
        for (int c = 0; c < 4; c++)
            for (int k = 0; k <= ARC; k++, n++) {
                double a = Math.toRadians(-90 + 90 * c + 90.0 * k / ARC);
                OUTLINE_COS[n] = (float) Math.cos(a);
                OUTLINE_SIN[n] = (float) Math.sin(a);
            }
    }

    /** 2.2.0: one memoized outline (the card size is constant, so a few slots cover the front, sheen and rim). */
    private record Outline(float x0, float y0, float x1, float y1, float r, float[] p) {}

    private static final Outline[] OUTLINES = new Outline[4];
    private static int outlineNext;

    /** Outline of a rounded rectangle, counter-clockwise (y up), ARC + 1 points per corner. Read-only (memoized). */
    private static float[] outline(float x0, float y0, float x1, float y1, float r) {
        for (Outline o : OUTLINES)
            if (o != null && o.x0 == x0 && o.y0 == y0 && o.x1 == x1 && o.y1 == y1 && o.r == r) return o.p;
        float[] p = new float[4 * (ARC + 1) * 2];
        float[] cx = {x1 - r, x1 - r, x0 + r, x0 + r}, cy = {y0 + r, y1 - r, y1 - r, y0 + r};
        int n = 0;
        for (int c = 0; c < 4; c++)
            for (int k = 0; k <= ARC; k++) {
                int i = c * (ARC + 1) + k;
                p[n++] = cx[c] + OUTLINE_COS[i] * r;
                p[n++] = cy[c] + OUTLINE_SIN[i] * r;
            }
        int s = outlineNext;
        outlineNext = (s + 1) & 3;
        OUTLINES[s] = new Outline(x0, y0, x1, y1, r, p);
        return p;
    }

    /** Rounded card face (front or back), UV mapped like {@link #quad}, as a fan of degenerate quads. */
    private static void rounded(PoseStack m, VertexConsumer vc, float x0, float y0, float x1, float y1, float r, float z, boolean back,
                                int color, int light, int overlay) {
        PoseStack.Pose e = m.last();
        float[] p = outline(x0, y0, x1, y1, r);
        float cx = (x0 + x1) / 2, cy = (y0 + y1) / 2, w = x1 - x0, h = y1 - y0, nz = back ? -1 : 1;
        int n = p.length / 2;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            float ax = p[i * 2], ay = p[i * 2 + 1], bx = p[j * 2], by = p[j * 2 + 1];
            if (!back) {
                cv(vc, e, cx, cy, z, (cx - x0) / w, 1 - (cy - y0) / h, nz, color, light, overlay);
                cv(vc, e, ax, ay, z, (ax - x0) / w, 1 - (ay - y0) / h, nz, color, light, overlay);
                cv(vc, e, bx, by, z, (bx - x0) / w, 1 - (by - y0) / h, nz, color, light, overlay);
                cv(vc, e, bx, by, z, (bx - x0) / w, 1 - (by - y0) / h, nz, color, light, overlay);
            } else { // mirrored u, reversed winding (faces -Z)
                cv(vc, e, cx, cy, z, (x1 - cx) / w, 1 - (cy - y0) / h, nz, color, light, overlay);
                cv(vc, e, bx, by, z, (x1 - bx) / w, 1 - (by - y0) / h, nz, color, light, overlay);
                cv(vc, e, ax, ay, z, (x1 - ax) / w, 1 - (ay - y0) / h, nz, color, light, overlay);
                cv(vc, e, ax, ay, z, (x1 - ax) / w, 1 - (ay - y0) / h, nz, color, light, overlay);
            }
        }
    }

    /** Rounded front-facing sheet with its own UV window (the sheen). */
    private static void roundedUv(PoseStack m, VertexConsumer vc, float x0, float y0, float x1, float y1, float r, float z,
                                  float u0, float v0, float u1, float v1, int color, int light, int overlay) {
        PoseStack.Pose e = m.last();
        float[] p = outline(x0, y0, x1, y1, r);
        float cx = (x0 + x1) / 2, cy = (y0 + y1) / 2, w = x1 - x0, h = y1 - y0;
        int n = p.length / 2;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            float ax = p[i * 2], ay = p[i * 2 + 1], bx = p[j * 2], by = p[j * 2 + 1];
            cv(vc, e, cx, cy, z, u0 + (u1 - u0) * (cx - x0) / w, v0 + (v1 - v0) * (1 - (cy - y0) / h), 1, color, light, overlay);
            cv(vc, e, ax, ay, z, u0 + (u1 - u0) * (ax - x0) / w, v0 + (v1 - v0) * (1 - (ay - y0) / h), 1, color, light, overlay);
            cv(vc, e, bx, by, z, u0 + (u1 - u0) * (bx - x0) / w, v0 + (v1 - v0) * (1 - (by - y0) / h), 1, color, light, overlay);
            cv(vc, e, bx, by, z, u0 + (u1 - u0) * (bx - x0) / w, v0 + (v1 - v0) * (1 - (by - y0) / h), 1, color, light, overlay);
        }
    }

    /** The silver-cyan rim: a ring between the outline and the outline inset by {@code t}, lighter at the top. */
    private static void rim(PoseStack m, VertexConsumer vc, float x0, float y0, float x1, float y1, float r, float t, float z, int light, int overlay) {
        PoseStack.Pose e = m.last();
        float[] o = outline(x0, y0, x1, y1, r), in = outline(x0 + t, y0 + t, x1 - t, y1 - t, Math.max(0.0001f, r - t));
        int n = o.length / 2;
        // white cell of pocket_marks.png (u 0..0.2), tinted by the vertex colour
        float u = 0.1f, v = 0.5f;
        for (int i = 0; i < n; i++) {
            int j = (i + 1) % n;
            int ci = rimColor(o[i * 2 + 1], y0, y1), cj = rimColor(o[j * 2 + 1], y0, y1);
            cv(vc, e, o[i * 2], o[i * 2 + 1], z, u, v, 1, ci, light, overlay);
            cv(vc, e, o[j * 2], o[j * 2 + 1], z, u, v, 1, cj, light, overlay);
            cv(vc, e, in[j * 2], in[j * 2 + 1], z, u, v, 1, cj, light, overlay);
            cv(vc, e, in[i * 2], in[i * 2 + 1], z, u, v, 1, ci, light, overlay);
        }
    }

    private static int rimColor(float y, float y0, float y1) {
        return PocketLook.mix(0xFF8FB8D0, PocketLook.POCKET_RIM, (y - y0) / (y1 - y0));
    }

    /** A front-facing rectangle with a UV window and a vertex colour (sheen, pill). */
    private static void sheet(PoseStack m, VertexConsumer vc, float x0, float y0, float x1, float y1, float z,
                              float u0, float v0, float u1, float v1, int color, int light, int overlay) {
        PoseStack.Pose e = m.last();
        cv(vc, e, x0, y0, z, u0, v1, 1, color, light, overlay);
        cv(vc, e, x1, y0, z, u1, v1, 1, color, light, overlay);
        cv(vc, e, x1, y1, z, u1, v0, 1, color, light, overlay);
        cv(vc, e, x0, y1, z, u0, v0, 1, color, light, overlay);
    }

    private static void cv(VertexConsumer vc, PoseStack.Pose e, float x, float y, float z, float u, float v, float nz, int color, int light, int overlay) {
        vc.addVertex(e, x, y, z).setColor(color).setUv(u, v).setOverlay(overlay).setLight(light).setNormal(e, 0, 0, nz);
    }

    private static final float BACK_Z = -0.002f;

    /** One face of the rectangle; back = facing -Z (card back). The VertexConsumer is never kept between getBuffer calls. */
    private static void quad(PoseStack m, VertexConsumer vc, float x0, float y0, float x1, float y1, float z, boolean back, int light, int overlay) {
        PoseStack.Pose e = m.last();
        float n = back ? -1 : 1;
        if (!back) {
            v(vc, e, x0, y0, z, 0, 1, n, light, overlay);
            v(vc, e, x1, y0, z, 1, 1, n, light, overlay);
            v(vc, e, x1, y1, z, 1, 0, n, light, overlay);
            v(vc, e, x0, y1, z, 0, 0, n, light, overlay);
        } else {
            v(vc, e, x1, y0, z, 0, 1, n, light, overlay);
            v(vc, e, x0, y0, z, 1, 1, n, light, overlay);
            v(vc, e, x0, y1, z, 1, 0, n, light, overlay);
            v(vc, e, x1, y1, z, 0, 0, n, light, overlay);
        }
    }

    private static void v(VertexConsumer vc, PoseStack.Pose e, float x, float y, float z, float u, float v, float nz, int light, int overlay) {
        vc.addVertex(e, x, y, z).setColor(0xFFFFFFFF).setUv(u, v).setOverlay(overlay).setLight(light).setNormal(e, 0, 0, nz);
    }
}
