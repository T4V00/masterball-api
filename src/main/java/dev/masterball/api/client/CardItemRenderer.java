package dev.masterball.api.client;

import dev.masterball.api.card.CardInfo;
import net.fabricmc.fabric.api.client.rendering.v1.BuiltinItemRendererRegistry;
import net.minecraft.client.render.RenderLayer;
import net.minecraft.client.render.VertexConsumer;
import net.minecraft.client.render.VertexConsumerProvider;
import net.minecraft.client.render.model.json.ModelTransformationMode;
import net.minecraft.client.util.math.MatrixStack;
import net.minecraft.item.ItemStack;
import net.minecraft.util.Identifier;

/**
 * Draws cards and packs (builtin/entity models: card_template / pack_template).
 *
 * <p>Geometry (model space, 0-1): the card is {@link #CARD_H} tall and {@link #CARD_W} wide, centered at
 * (0.5; 0.625; 0) with the face toward +Z; the back faces -Z. With the "fixed" transform (scale 2.2) a card is
 * {@link #FIXED_HEIGHT} blocks tall in a frame. MasterBall Traders Co. uses these measurements for display cases and sleeves.
 */
public final class CardItemRenderer implements BuiltinItemRendererRegistry.DynamicItemRenderer {
    public static final float CARD_H = 0.85f;
    public static final float CARD_RATIO = 63f / 88f;
    public static final float CARD_W = CARD_H * CARD_RATIO;
    public static final float CENTER_X = 0.5f, CENTER_Y = 0.625f;
    public static final float FIXED_SCALE = 2.2f;
    /** Height of the card drawn with ModelTransformationMode.FIXED. */
    public static final float FIXED_HEIGHT = CARD_H * FIXED_SCALE;
    public static final float PACK_RATIO = 0.56f, PACK_H = 0.9f;
    public static final Identifier CARD_BACK = Identifier.of(CardInfo.NS, "textures/misc/card_back.png");

    private final boolean pack;

    public CardItemRenderer(boolean pack) {
        this.pack = pack;
    }

    @Override
    public void render(ItemStack stack, ModelTransformationMode mode, MatrixStack m, VertexConsumerProvider vcp, int light, int overlay) {
        Identifier id = CardInfo.id(stack);
        float h = pack ? PACK_H : CARD_H, w = pack ? PACK_H * PACK_RATIO : CARD_W;
        float cy = pack ? 0.5f : CENTER_Y;
        // card art mode (original / official) is resolved by CardArt: same ids, the image pack serves the right picture
        Identifier front = pack ? dev.masterball.api.client.images.CardTextures.orBack(CardInfo.packTexture(id), true)
                : dev.masterball.api.client.art.CardArt.faceOrBack(id);
        Identifier back = pack ? front : dev.masterball.api.client.art.CardArt.back();
        quad(m, vcp.getBuffer(RenderLayer.getEntityCutout(front)), CENTER_X - w / 2, cy - h / 2, CENTER_X + w / 2, cy + h / 2, 0f, false, light, overlay);
        quad(m, vcp.getBuffer(RenderLayer.getEntityCutout(back)), CENTER_X - w / 2, cy - h / 2, CENTER_X + w / 2, cy + h / 2, -0.002f, true, light, overlay);
    }

    /** One face of the rectangle; back = facing -Z (card back). The VertexConsumer is never kept between getBuffer calls. */
    private static void quad(MatrixStack m, VertexConsumer vc, float x0, float y0, float x1, float y1, float z, boolean back, int light, int overlay) {
        MatrixStack.Entry e = m.peek();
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

    private static void v(VertexConsumer vc, MatrixStack.Entry e, float x, float y, float z, float u, float v, float nz, int light, int overlay) {
        vc.vertex(e, x, y, z).color(0xFFFFFFFF).texture(u, v).overlay(overlay).light(light).normal(e, 0, 0, nz);
    }
}
