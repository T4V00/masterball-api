package dev.masterball.api.client.images;

import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;

/**
 * 1.5.0: limits how many card / pack textures may be loaded for the first time in one frame. The TextureManager decodes
 * and uploads a texture synchronously the first time it is bound, so a freshly scrolled grid used to load ~60 in one
 * frame. Now at most {@link #PER_FRAME} new ones are let through per frame; the rest draw a placeholder and wait in a
 * FIFO queue (oldest request first, so nothing starves). Render thread only; any other thread is never throttled.
 *
 * <p>Frames are told apart by {@link Minecraft#getFrameTimeNs()}, which the game sets once per frame (after the frame
 * is drawn) to that frame's duration in nanoseconds: no render hook is needed. Two consecutive frames with the very
 * same duration only share one budget, which is harmless.
 */
public final class TextureUploadThrottle {
    /** New texture loads allowed per frame. */
    public static final int PER_FRAME = 8;
    /** A queued id not asked for in this many frames is dropped (scrolled away, item gone). */
    private static final int STALE_FRAMES = 20;

    /** id -> last frame it was asked for, in first-request order (the FIFO). */
    private static final LinkedHashMap<ResourceLocation, Long> PENDING = new LinkedHashMap<>();
    /** Ids let through this frame: their load happens when the buffer is flushed, later in the same frame. */
    private static final Set<ResourceLocation> GRANTED = new HashSet<>();
    private static long frameKey = Long.MIN_VALUE;
    private static long frame;
    private static int budget = PER_FRAME;

    private TextureUploadThrottle() {}

    /**
     * Can {@code tex} be drawn this frame? True if it is already loaded, if it was let through earlier this frame, or if
     * the budget still allows a new load (which this call then spends). False means: draw a placeholder this frame.
     */
    public static boolean ready(ResourceLocation tex) {
        Minecraft mc = Minecraft.getInstance();
        if (mc == null || !mc.isSameThread() || !CardTextures.tracked(tex)) return true;
        // the two-argument getTexture never loads (and is not the overload TextureManagerMixin counts as a use)
        if (mc.getTextureManager().getTexture(tex, null) != null) {
            if (!PENDING.isEmpty()) PENDING.remove(tex);
            return true;
        }
        newFrame(mc.getFrameTimeNs());
        if (GRANTED.contains(tex)) return true;
        if (budget > 0) {
            // leftover budget means the queue was drained at the start of this frame
            budget--;
            GRANTED.add(tex);
            if (!PENDING.isEmpty()) PENDING.remove(tex);
            return true;
        }
        PENDING.put(tex, frame); // keeps its place in the queue if already there
        return false;
    }

    /** {@code tex} if it can be drawn this frame, otherwise {@code placeholder}. */
    public static ResourceLocation orPlaceholder(ResourceLocation tex, ResourceLocation placeholder) {
        return ready(tex) ? tex : placeholder;
    }

    private static void newFrame(long key) {
        if (key == frameKey) return;
        frameKey = key;
        frame++;
        budget = PER_FRAME;
        GRANTED.clear();
        // grant the oldest waiting ids first; drop ids nobody asked for lately
        Iterator<Map.Entry<ResourceLocation, Long>> it = PENDING.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<ResourceLocation, Long> e = it.next();
            if (frame - e.getValue() > STALE_FRAMES) {
                it.remove();
            } else if (budget > 0) {
                budget--;
                GRANTED.add(e.getKey());
                it.remove();
            } else {
                break;
            }
        }
    }

    /** Waiting ids (selftests). */
    public static int pendingCount() {
        return PENDING.size();
    }
}
