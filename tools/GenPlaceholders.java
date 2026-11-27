import javax.imageio.ImageIO;
import java.awt.BasicStroke;
import java.awt.Color;
import java.awt.Font;
import java.awt.GradientPaint;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.awt.geom.Ellipse2D;
import java.awt.geom.RoundRectangle2D;
import java.awt.image.BufferedImage;
import java.io.File;

/**
 * Generates the API's own images (original design, no official art):
 * card back, generic pack (when no image has been downloaded yet) and the mod icon.
 * Usage: java tools/GenPlaceholders.java common/src/main/resources/assets/masterball
 */
public class GenPlaceholders {
    public static void main(String[] a) throws Exception {
        File root = new File(a[0]);
        ImageIO.write(card(367, 512), "png", new File(root, "textures/misc/card_back.png"));
        ImageIO.write(pack(287, 512), "png", new File(root, "textures/misc/pack_back.png"));
        ImageIO.write(icon(128), "png", new File(root, "icon.png"));
    }

    static Graphics2D g(BufferedImage img) {
        Graphics2D g = img.createGraphics();
        g.setRenderingHint(RenderingHints.KEY_ANTIALIASING, RenderingHints.VALUE_ANTIALIAS_ON);
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON);
        return g;
    }

    static void emblem(Graphics2D g, float cx, float cy, float r) {
        g.setColor(new Color(255, 255, 255, 40));
        for (int i = 0; i < 3; i++) {
            float rr = r * (1.35f + i * 0.28f);
            g.setStroke(new BasicStroke(r * 0.04f));
            g.draw(new Ellipse2D.Float(cx - rr, cy - rr, rr * 2, rr * 2));
        }
        g.setPaint(new GradientPaint(cx, cy - r, new Color(150, 70, 230), cx, cy + r, new Color(70, 20, 140)));
        g.fill(new Ellipse2D.Float(cx - r, cy - r, r * 2, r * 2));
        g.setColor(new Color(245, 240, 255));
        g.fill(new java.awt.geom.Rectangle2D.Float(cx - r, cy - r * 0.09f, r * 2, r * 0.18f));
        g.setStroke(new BasicStroke(r * 0.07f));
        g.setColor(new Color(30, 10, 60));
        g.draw(new Ellipse2D.Float(cx - r, cy - r, r * 2, r * 2));
        float br = r * 0.3f;
        g.setColor(new Color(245, 240, 255));
        g.fill(new Ellipse2D.Float(cx - br, cy - br, br * 2, br * 2));
        g.setColor(new Color(30, 10, 60));
        g.draw(new Ellipse2D.Float(cx - br, cy - br, br * 2, br * 2));
        g.setColor(new Color(255, 215, 90));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.round(r * 0.75f)));
        String m = "M";
        int w = g.getFontMetrics().stringWidth(m);
        g.drawString(m, cx - w / 2f, cy - r * 0.28f);
    }

    static BufferedImage card(int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = g(img);
        RoundRectangle2D shape = new RoundRectangle2D.Float(0, 0, w, h, w * 0.09f, w * 0.09f);
        g.setPaint(new GradientPaint(0, 0, new Color(40, 16, 80), w, h, new Color(110, 30, 120)));
        g.fill(shape);
        g.setColor(new Color(255, 215, 90));
        g.setStroke(new BasicStroke(w * 0.035f));
        g.draw(new RoundRectangle2D.Float(w * 0.05f, w * 0.05f, w * 0.9f, h - w * 0.1f, w * 0.07f, w * 0.07f));
        emblem(g, w / 2f, h / 2f, w * 0.28f);
        g.setColor(new Color(255, 255, 255, 170));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.round(w * 0.07f)));
        String t = "MASTERBALL TRADERS";
        g.drawString(t, (w - g.getFontMetrics().stringWidth(t)) / 2f, h * 0.88f);
        g.dispose();
        return img;
    }

    static BufferedImage pack(int w, int h) {
        BufferedImage img = new BufferedImage(w, h, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = g(img);
        g.setPaint(new GradientPaint(0, 0, new Color(60, 70, 110), w, h, new Color(30, 30, 50)));
        g.fill(new java.awt.geom.Rectangle2D.Float(0, h * 0.04f, w, h * 0.92f));
        g.setColor(new Color(200, 200, 215));
        for (int x = 0; x < w; x += 10) {
            g.fillPolygon(new int[]{x, x + 5, x + 10}, new int[]{(int) (h * 0.04f), 0, (int) (h * 0.04f)}, 3);
            g.fillPolygon(new int[]{x, x + 5, x + 10}, new int[]{(int) (h * 0.96f), h, (int) (h * 0.96f)}, 3);
        }
        emblem(g, w / 2f, h * 0.45f, w * 0.26f);
        g.setColor(new Color(255, 255, 255, 190));
        g.setFont(new Font(Font.SANS_SERIF, Font.BOLD, Math.round(w * 0.09f)));
        String t = "BOOSTER";
        g.drawString(t, (w - g.getFontMetrics().stringWidth(t)) / 2f, h * 0.8f);
        g.dispose();
        return img;
    }

    static BufferedImage icon(int s) {
        BufferedImage img = new BufferedImage(s, s, BufferedImage.TYPE_INT_ARGB);
        Graphics2D g = g(img);
        emblem(g, s / 2f, s / 2f, s * 0.36f);
        g.dispose();
        return img;
    }
}
