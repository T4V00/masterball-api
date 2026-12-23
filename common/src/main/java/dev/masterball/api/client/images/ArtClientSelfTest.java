package dev.masterball.api.client.images;

import com.mojang.blaze3d.platform.NativeImage;
import dev.masterball.api.card.CardInfo;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import net.minecraft.resources.ResourceLocation;

/**
 * art: client-only checks of the official art display path (needs LWJGL / NativeImage, so only on a client or an
 * integrated server; {@code dev.masterball.api.diag.OfficialArtSelfTest} calls it reflectively when it can). Every sample
 * image is generated here, none is official art.
 * <ul>
 *   <li>decode: a PNG (NativeImage), a JPEG (JDK ImageIO writer, decoded by stb_image) and a lossless WEBP (a hand-made
 *       VP8L stream), pixels compared; garbage, a GIF header, a broken JPEG and a too-small PNG are rejected;</li>
 *   <li>fitHeight / trim geometry;</li>
 *   <li>texture ids: products/ ids split and are tracked by the texture LRU.</li>
 * </ul>
 */
public final class ArtClientSelfTest {
    private ArtClientSelfTest() {}

    private static void check(boolean ok, String what) {
        if (!ok) throw new IllegalStateException("official_art client: " + what);
    }

    private static int abgr(int a, int r, int g, int b) {
        return (a << 24) | (b << 16) | (g << 8) | r;
    }

    private static boolean near(int abgr, int r, int g, int b, int tol) {
        int pr = abgr & 0xFF, pg = (abgr >> 8) & 0xFF, pb = (abgr >> 16) & 0xFF;
        return Math.abs(pr - r) <= tol && Math.abs(pg - g) <= tol && Math.abs(pb - b) <= tol;
    }

    public static String run() throws Exception {
        List<String> notes = new ArrayList<>();
        // ---- PNG
        byte[] png;
        try (NativeImage src = new NativeImage(80, 100, false)) {
            for (int y = 0; y < 100; y++)
                for (int x = 0; x < 80; x++) src.setPixelRGBA(x, y, x < 40 ? abgr(255, 220, 30, 40) : abgr(128, 10, 200, 90));
            png = src.asByteArray();
        }
        check(ArtFetcher.sniff(png) == ArtFetcher.Format.PNG, "png sniff");
        try (NativeImage img = ArtDecoder.decode(png)) {
            check(img.getWidth() == 80 && img.getHeight() == 100, "png size");
            check(img.getPixelRGBA(5, 5) == abgr(255, 220, 30, 40) && img.getPixelRGBA(70, 90) == abgr(128, 10, 200, 90), "png pixels");
        }
        notes.add("png");

        // ---- JPEG (stb_image)
        byte[] jpg = jpeg(96, 128, 200, 40, 30);
        check(ArtFetcher.sniff(jpg) == ArtFetcher.Format.JPEG, "jpeg sniff");
        try (NativeImage img = ArtDecoder.decode(jpg)) {
            check(img.getWidth() == 96 && img.getHeight() == 128, "jpeg size");
            check(near(img.getPixelRGBA(48, 64), 200, 40, 30, 10) && (img.getPixelRGBA(48, 64) >>> 24) == 255, "jpeg pixel " + Integer.toHexString(img.getPixelRGBA(48, 64)));
        }
        notes.add("jpeg");

        // ---- WEBP (TwelveMonkeys)
        byte[] webp = webpSolid(90, 120, 255, 10, 200, 30);
        check(ArtFetcher.sniff(webp) == ArtFetcher.Format.WEBP, "webp sniff");
        if (ArtDecoder.webpSupported()) {
            try (NativeImage img = ArtDecoder.decode(webp)) {
                check(img.getWidth() == 90 && img.getHeight() == 120, "webp size " + img.getWidth() + "x" + img.getHeight());
                check(img.getPixelRGBA(45, 60) == abgr(255, 10, 200, 30), "webp pixel " + Integer.toHexString(img.getPixelRGBA(45, 60)));
            }
            notes.add("webp");
        } else {
            notes.add("WEBP DECODER MISSING (TwelveMonkeys not on this classpath: Pocket art falls back to PNG URLs)");
        }

        // ---- rejects
        check(rejects("GIF89a............".getBytes()), "gif rejected");
        check(rejects("<html><body>error</body></html>".getBytes()), "html rejected");
        byte[] brokenJpeg = new byte[256]; // a JPEG signature followed by zeros (stb tolerates a truncated tail, not this)
        brokenJpeg[0] = (byte) 0xFF;
        brokenJpeg[1] = (byte) 0xD8;
        brokenJpeg[2] = (byte) 0xFF;
        brokenJpeg[3] = (byte) 0xE0;
        check(rejects(brokenJpeg), "broken jpeg rejected");
        byte[] tiny;
        try (NativeImage t = new NativeImage(32, 32, false)) {
            tiny = t.asByteArray();
        }
        check(rejects(tiny), "32x32 png rejected for cards");
        try (NativeImage ok = ArtDecoder.decode(tiny, 16)) {
            check(ok.getWidth() == 32, "32x32 accepted with min 16 (logos)");
        }
        notes.add("rejects");

        // ---- geometry
        try (NativeImage tall = new NativeImage(100, 1000, false)) {
            NativeImage fit = ArtDecoder.fitHeight(tall, 512);
            try {
                check(fit != tall && fit.getHeight() == 512 && fit.getWidth() == 51, "fitHeight " + fit.getWidth() + "x" + fit.getHeight());
            } finally {
                fit.close();
            }
            check(ArtDecoder.fitHeight(tall, 2000) == tall, "fitHeight keeps small images");
        }
        try (NativeImage card = new NativeImage(100, 140, false)) {
            for (int y = 0; y < 140; y++)
                for (int x = 0; x < 100; x++) {
                    boolean border = x < 6 || y < 6 || x >= 94 || y >= 134;
                    card.setPixelRGBA(x, y, border ? abgr(255, 252, 252, 252) : abgr(255, 30, 60, 120));
                }
            NativeImage t = ArtDecoder.trim(card, 245);
            try {
                check(t != card && t.getWidth() == 88 && t.getHeight() == 128, "trim " + t.getWidth() + "x" + t.getHeight());
            } finally {
                if (t != card) t.close();
            }
        }
        notes.add("geometry");

        // ---- ids
        ResourceLocation product = ResourceLocation.fromNamespaceAndPath(CardInfo.NS, "textures/products/mew151/etb.png");
        String[] k = ImageResourcePack.split(product);
        check(k != null && "products".equals(k[0]) && "mew151/etb.png".equals(k[1]), "products id split");
        check(CardTextures.tracked(product), "products ids are tracked by the texture LRU");
        check(OfficialArt.Kind.byFolder("products") == OfficialArt.Kind.PRODUCT && OfficialArt.Kind.byFolder("x") == null, "kind folders");
        check("sealed_mew151.png".equals(OfficialArt.fileName(OfficialArt.Kind.PACK, "mew151", "anything"))
                || dev.masterball.api.card.CardCatalog.set("mew151") == null, "pack file name from the catalog pack field");
        // 1.2.1: only a set's own pack pictures are generated; variant names probed by other mods (ETF) stay missing
        if (dev.masterball.api.card.CardCatalog.set("tcgp_b3a") != null) {
            check(ImageResourcePack.generatedKind("tcgp_b3a/sealed_tcgp_b3a2.png") == ImageResourcePack.GEN_NONE
                    && ImageResourcePack.generatedKind("tcgp_b3a/riped_tcgp_b3a3.png") == ImageResourcePack.GEN_NONE
                    && ImageResourcePack.generatedKind("tcgp_b3a/sealed_x.png") == ImageResourcePack.GEN_NONE, "variant pack names are not generated");
        }
        if (dev.masterball.api.card.CardCatalog.set("sve") != null)
            check(ImageResourcePack.generatedKind("sve/sealed_" + dev.masterball.api.card.CardCatalog.set("sve").pack() + ".png") == ImageResourcePack.GEN_ENERGY,
                    "energy pack still generated");
        notes.add("ids");
        return String.join(", ", notes);
    }

    private static boolean rejects(byte[] data) {
        try (NativeImage img = ArtDecoder.decode(data)) {
            return false;
        } catch (IOException | RuntimeException e) {
            return true;
        }
    }

    /** A solid baseline JPEG written by the JDK's ImageIO (java.desktop). */
    private static byte[] jpeg(int w, int h, int r, int g, int b) throws IOException {
        if (!ArtDecoder.desktopPresent()) throw new IllegalStateException("official_art client: java.desktop missing (needed to write the JPEG sample)");
        java.awt.image.BufferedImage img = new java.awt.image.BufferedImage(w, h, java.awt.image.BufferedImage.TYPE_INT_RGB);
        int rgb = (r << 16) | (g << 8) | b;
        for (int y = 0; y < h; y++) for (int x = 0; x < w; x++) img.setRGB(x, y, rgb);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        check(javax.imageio.ImageIO.write(img, "jpg", out), "ImageIO jpeg writer");
        return out.toByteArray();
    }

    /**
     * A lossless WEBP of one colour: a VP8L stream with no transform, no colour cache, no meta codes and five
     * single-symbol prefix codes (green, red, blue, alpha, distance), so every pixel costs zero bits.
     */
    static byte[] webpSolid(int w, int h, int a, int r, int g, int b) {
        Bits bits = new Bits();
        bits.put(0x2F, 8);       // VP8L signature
        bits.put(w - 1, 14);
        bits.put(h - 1, 14);
        bits.put(a != 255 ? 1 : 0, 1); // alpha_is_used
        bits.put(0, 3);          // version
        bits.put(0, 1);          // no transform
        bits.put(0, 1);          // no colour cache
        bits.put(0, 1);          // no meta prefix codes
        for (int sym : new int[]{g, r, b, a, 0}) {
            bits.put(1, 1);      // simple code
            bits.put(0, 1);      // one symbol
            bits.put(1, 1);      // 8-bit symbol
            bits.put(sym, 8);
        }
        byte[] data = bits.bytes();
        int pad = data.length & 1;
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        out.writeBytes("RIFF".getBytes());
        le32(out, 4 + 8 + data.length + pad);
        out.writeBytes("WEBPVP8L".getBytes());
        le32(out, data.length);
        out.writeBytes(data);
        if (pad == 1) out.write(0);
        return out.toByteArray();
    }

    private static void le32(ByteArrayOutputStream out, int v) {
        out.write(v & 0xFF);
        out.write((v >> 8) & 0xFF);
        out.write((v >> 16) & 0xFF);
        out.write((v >> 24) & 0xFF);
    }

    /** LSB-first bit writer (VP8L order). */
    private static final class Bits {
        private final ByteArrayOutputStream out = new ByteArrayOutputStream();
        private int cur, n;

        void put(int value, int count) {
            for (int i = 0; i < count; i++) {
                cur |= ((value >> i) & 1) << n;
                if (++n == 8) {
                    out.write(cur);
                    cur = 0;
                    n = 0;
                }
            }
        }

        byte[] bytes() {
            if (n > 0) {
                out.write(cur);
                cur = 0;
                n = 0;
            }
            return out.toByteArray();
        }
    }
}
