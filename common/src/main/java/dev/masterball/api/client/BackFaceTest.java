package dev.masterball.api.client;

import com.mojang.blaze3d.systems.RenderSystem;
import org.joml.Matrix4f;

/**
 * 1.5.0: can the back quad of a card (facing -Z in model space) be seen? It is drawn with back-face culling on, so it
 * shows exactly when its projected winding is counter-clockwise. This repeats that test on the CPU with the matrices
 * the draw will use (projection x model-view x pose), so it is right in every context with no per-context rules: GUI
 * slots and wall-hung or flat cards seen from the front skip the back, a card turned around (world, hand, a flipping
 * card in a screen) still gets it. In world space this is the same as "camera behind the card plane". Whenever the
 * answer is not reliable (off the render thread, a vertex at or behind the camera plane, nearly edge-on) the back is
 * drawn, as before. Render thread only (shared scratch matrix).
 */
final class BackFaceTest {
    /** Signed NDC area below which the back surely faces away; around zero (edge-on) the back is drawn. */
    private static final float EPS = 1.0e-7f;
    private static final Matrix4f MVP = new Matrix4f();

    private BackFaceTest() {}

    /** Back quad of the rectangle (x0,y0)-(x1,y1) at depth z, vertices in the order CardItemRenderer emits them. */
    static boolean backVisible(Matrix4f pose, float x0, float y0, float x1, float y1, float z) {
        if (!RenderSystem.isOnRenderThread()) return true;
        Matrix4f m = MVP.set(RenderSystem.getProjectionMatrix()).mul(RenderSystem.getModelViewMatrix()).mul(pose);
        // back quad vertex order: (x1,y0) (x0,y0) (x0,y1) (x1,y1); the first three give the triangle winding
        float w0 = m.m03() * x1 + m.m13() * y0 + m.m23() * z + m.m33();
        float w1 = m.m03() * x0 + m.m13() * y0 + m.m23() * z + m.m33();
        float w2 = m.m03() * x0 + m.m13() * y1 + m.m23() * z + m.m33();
        if (w0 <= 1.0e-6f || w1 <= 1.0e-6f || w2 <= 1.0e-6f) return true;
        float ax = (m.m00() * x1 + m.m10() * y0 + m.m20() * z + m.m30()) / w0;
        float ay = (m.m01() * x1 + m.m11() * y0 + m.m21() * z + m.m31()) / w0;
        float bx = (m.m00() * x0 + m.m10() * y0 + m.m20() * z + m.m30()) / w1;
        float by = (m.m01() * x0 + m.m11() * y0 + m.m21() * z + m.m31()) / w1;
        float cx = (m.m00() * x0 + m.m10() * y1 + m.m20() * z + m.m30()) / w2;
        float cy = (m.m01() * x0 + m.m11() * y1 + m.m21() * z + m.m31()) / w2;
        float area = (bx - ax) * (cy - ay) - (by - ay) * (cx - ax);
        if (!Float.isFinite(area)) return true;
        // counter-clockwise (OpenGL's default front face) = the back quad faces the viewer
        return area > -EPS;
    }
}
