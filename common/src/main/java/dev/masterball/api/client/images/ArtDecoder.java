package dev.masterball.api.client.images;

import com.mojang.blaze3d.platform.NativeImage;
import dev.masterball.api.MasterballApi;
import org.lwjgl.stb.STBImage;
import org.lwjgl.system.MemoryStack;
import org.lwjgl.system.MemoryUtil;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.IntBuffer;

/**
 * art: decodes downloaded official art into a {@link NativeImage} (RGBA), off the render thread (2.0 art contract, 3.3).
 * The format is sniffed from the magic bytes ({@link ArtFetcher#sniff}), never taken from the URL:
 * <ul>
 *   <li>PNG: {@code NativeImage.read(RGBA, stream)} (the only format NativeImage reads by itself);</li>
 *   <li>JPEG (baseline and progressive): LWJGL {@code stb_image} from a direct buffer, copied into a NativeImage; if stb
 *       refuses it (CMYK, 12-bit...), the JDK's ImageIO JPEG reader when java.desktop is present;</li>
 *   <li>WEBP (VP8, VP8L, VP8X with alpha): TwelveMonkeys imageio-webp (pure Java, bundled by the loader jars), created
 *       directly through its SPI class, never through the ImageIO registry (which breaks under jar-in-jar class loaders).
 *       {@link #webpSupported()} guards it: without it, webp entries are skipped and the next URL is used.</li>
 * </ul>
 * Rejected: any other format, a side over {@value #MAX_SIDE} or under the minimum, any decode error.
 */
public final class ArtDecoder {
    public static final int MAX_SIDE = 4096, MIN_SIDE = 64;
    private static volatile Boolean webp, desktop;

    private ArtDecoder() {}

    /** PNG / JPEG / WEBP by magic bytes; sides in [{@value #MIN_SIDE}, {@value #MAX_SIDE}]. */
    public static NativeImage decode(byte[] data) throws IOException {
        return decode(data, MIN_SIDE);
    }

    /** art: same with another minimum side (logos and Pocket wrappers can be small). */
    public static NativeImage decode(byte[] data, int minSide) throws IOException {
        ArtFetcher.Format f = ArtFetcher.sniff(data);
        NativeImage img = switch (f) {
            case PNG -> png(data, minSide);
            case JPEG -> jpeg(data, minSide);
            case WEBP -> {
                if (!webpSupported()) throw new IOException("webp decoder not available");
                try {
                    yield WebP.decode(data, minSide);
                } catch (LinkageError e) {
                    webp = false;
                    throw new IOException("webp decoder failed to load", e);
                }
            }
            default -> throw new IOException("unknown image format");
        };
        if (img.format() != NativeImage.Format.RGBA) {
            img.close();
            throw new IOException("not RGBA");
        }
        return img;
    }

    static void checkSize(int w, int h, int minSide) throws IOException {
        if (w > MAX_SIDE || h > MAX_SIDE || w < minSide || h < minSide) throw new IOException("bad image size " + w + "x" + h);
    }

    private static NativeImage png(byte[] d, int minSide) throws IOException {
        if (d.length < 24) throw new IOException("short png");
        int w = ((d[16] & 0xFF) << 24) | ((d[17] & 0xFF) << 16) | ((d[18] & 0xFF) << 8) | (d[19] & 0xFF);
        int h = ((d[20] & 0xFF) << 24) | ((d[21] & 0xFF) << 16) | ((d[22] & 0xFF) << 8) | (d[23] & 0xFF);
        checkSize(w, h, minSide);
        // read(InputStream) copies to native memory (read(byte[]) would use the 64 KB LWJGL stack)
        return NativeImage.read(NativeImage.Format.RGBA, new ByteArrayInputStream(d));
    }

    private static NativeImage jpeg(byte[] d, int minSide) throws IOException {
        ByteBuffer src = MemoryUtil.memAlloc(d.length);
        try {
            src.put(d).flip();
            try (MemoryStack stack = MemoryStack.stackPush()) {
                IntBuffer w = stack.mallocInt(1), h = stack.mallocInt(1), comp = stack.mallocInt(1);
                if (!STBImage.stbi_info_from_memory(src, w, h, comp)) return jpegImageIO(d, minSide, STBImage.stbi_failure_reason());
                checkSize(w.get(0), h.get(0), minSide);
                ByteBuffer px = STBImage.stbi_load_from_memory(src, w, h, comp, 4);
                if (px == null) return jpegImageIO(d, minSide, STBImage.stbi_failure_reason());
                try {
                    int iw = w.get(0), ih = h.get(0);
                    NativeImage out = new NativeImage(iw, ih, false);
                    // stb gives R,G,B,A bytes; read little-endian that is A<<24|B<<16|G<<8|R, NativeImage's ABGR pixel int
                    ByteBuffer le = px.order(ByteOrder.LITTLE_ENDIAN);
                    int i = 0;
                    for (int y = 0; y < ih; y++)
                        for (int x = 0; x < iw; x++, i += 4) out.setPixelRGBA(x, y, le.getInt(i));
                    return out;
                } finally {
                    STBImage.stbi_image_free(px);
                }
            }
        } finally {
            MemoryUtil.memFree(src);
        }
    }

    private static NativeImage jpegImageIO(byte[] d, int minSide, String stbReason) throws IOException {
        if (!desktopPresent()) throw new IOException("jpeg: " + stbReason);
        return Desktop.readJdk(d, minSide);
    }

    /** art: is the bundled TwelveMonkeys webp reader (and java.desktop) usable in this runtime? */
    public static boolean webpSupported() {
        Boolean b = webp;
        if (b == null) {
            try {
                ClassLoader cl = ArtDecoder.class.getClassLoader();
                Class.forName("com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi", false, cl);
                Class.forName("com.twelvemonkeys.imageio.plugins.webp.WebPImageReader", false, cl);
                b = desktopPresent();
            } catch (Throwable e) {
                b = false;
            }
            if (!b) MasterballApi.LOGGER.info("Official art: no webp decoder in this runtime, webp sources are skipped");
            webp = b;
        }
        return b;
    }

    static boolean desktopPresent() {
        Boolean b = desktop;
        if (b == null) {
            try {
                Class.forName("java.awt.image.BufferedImage", false, ArtDecoder.class.getClassLoader());
                Class.forName("javax.imageio.ImageReader", false, ArtDecoder.class.getClassLoader());
                b = true;
            } catch (Throwable e) {
                b = false;
            }
            desktop = b;
        }
        return b;
    }

    /** {@code src} if it is at most maxH tall, otherwise a new downscaled copy (src is never closed here). */
    public static NativeImage fitHeight(NativeImage src, int maxH) {
        if (src.getHeight() <= maxH) return src;
        int w = Math.max(1, Math.round(src.getWidth() * (float) maxH / src.getHeight()));
        NativeImage dst = new NativeImage(w, maxH, false);
        src.resizeSubRectTo(0, 0, src.getWidth(), src.getHeight(), dst);
        return dst;
    }

    /**
     * Crops near-white (luma &gt; lumaThreshold) or transparent margins of at least 2 px. A row / column counts as margin
     * while fewer than 1 % of its pixels are content. Returns src when there is nothing to trim (or the result would be
     * under half the size); otherwise a new image (src is never closed here).
     */
    public static NativeImage trim(NativeImage src, int lumaThreshold) {
        int w = src.getWidth(), h = src.getHeight();
        int top = 0, bottom = h - 1, left = 0, right = w - 1;
        int rowNeed = Math.max(2, w / 100), colNeed = Math.max(2, h / 100);
        while (top < bottom && rowContent(src, top, lumaThreshold) < rowNeed) top++;
        while (bottom > top && rowContent(src, bottom, lumaThreshold) < rowNeed) bottom--;
        while (left < right && colContent(src, left, top, bottom, lumaThreshold) < colNeed) left++;
        while (right > left && colContent(src, right, top, bottom, lumaThreshold) < colNeed) right--;
        int nw = right - left + 1, nh = bottom - top + 1;
        boolean margins = top >= 2 || left >= 2 || h - 1 - bottom >= 2 || w - 1 - right >= 2;
        if (!margins || nw < w / 2 || nh < h / 2 || nw <= 0 || nh <= 0) return src;
        NativeImage out = new NativeImage(nw, nh, false);
        for (int y = 0; y < nh; y++)
            for (int x = 0; x < nw; x++) out.setPixelRGBA(x, y, src.getPixelRGBA(left + x, top + y));
        return out;
    }

    static boolean background(int abgr, int lumaThreshold) {
        int a = abgr >>> 24, b = (abgr >> 16) & 0xFF, g = (abgr >> 8) & 0xFF, r = abgr & 0xFF;
        return a < 16 || (299 * r + 587 * g + 114 * b) / 1000 > lumaThreshold;
    }

    private static int rowContent(NativeImage img, int y, int t) {
        int n = 0;
        for (int x = 0; x < img.getWidth(); x++) if (!background(img.getPixelRGBA(x, y), t)) n++;
        return n;
    }

    private static int colContent(NativeImage img, int x, int y0, int y1, int t) {
        int n = 0;
        for (int y = y0; y <= y1; y++) if (!background(img.getPixelRGBA(x, y), t)) n++;
        return n;
    }

    /** java.desktop users, loaded only when {@link #desktopPresent()}. */
    static final class Desktop {
        private Desktop() {}

        static NativeImage readJdk(byte[] d, int minSide) throws IOException {
            java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(new ByteArrayInputStream(d));
            if (img == null) throw new IOException("jpeg: no reader");
            return fromBuffered(img, minSide);
        }

        static NativeImage fromBuffered(java.awt.image.BufferedImage img, int minSide) throws IOException {
            int w = img.getWidth(), h = img.getHeight();
            checkSize(w, h, minSide);
            NativeImage out = new NativeImage(w, h, false);
            int[] row = new int[w];
            for (int y = 0; y < h; y++) {
                img.getRGB(0, y, w, 1, row, 0, w);
                for (int x = 0; x < w; x++) {
                    int argb = row[x];
                    out.setPixelRGBA(x, y, (argb & 0xFF00FF00) | ((argb & 0xFF) << 16) | ((argb >> 16) & 0xFF));
                }
            }
            return out;
        }
    }

    /** TwelveMonkeys users, loaded only when {@link #webpSupported()}. */
    static final class WebP {
        private WebP() {}

        static NativeImage decode(byte[] d, int minSide) throws IOException {
            javax.imageio.ImageReader r = new com.twelvemonkeys.imageio.plugins.webp.WebPImageReaderSpi().createReaderInstance();
            try (javax.imageio.stream.ImageInputStream in = new javax.imageio.stream.MemoryCacheImageInputStream(new ByteArrayInputStream(d))) {
                r.setInput(in, true, true);
                checkSize(r.getWidth(0), r.getHeight(0), minSide);
                return Desktop.fromBuffered(r.read(0), minSide);
            } finally {
                r.dispose();
            }
        }
    }
}
