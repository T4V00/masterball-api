package dev.masterball.api.client;

import com.mojang.blaze3d.vertex.PoseStack;
import dev.masterball.api.MasterballApi;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * API 1.2.0 (2.2.0): lets an add-on draw some pack items itself (e.g. MasterBall Traders Co. draws trainer kits as a 3D
 * deck box and promos as a sleeved card in a blister). {@link CardItemRenderer} asks every registered drawer first, in
 * registration order; the first one returning true wins and the flat pack is skipped.
 *
 * <p>Each drawer gets its own copy of the current pose (so a drawer that throws half way cannot unbalance the caller's
 * PoseStack). A drawer that throws is disabled for the rest of the session and logged once. Register and draw from the
 * client thread.
 */
public final class PackDrawers {
    @FunctionalInterface
    public interface Drawer {
        /** Draw the pack item yourself. Return true = drawn (CardItemRenderer skips its flat pack). */
        boolean draw(ItemStack stack, ResourceLocation packId, String set, int tier, ItemDisplayContext ctx,
                     PoseStack pose, MultiBufferSource buffers, int light, int overlay);
    }

    private static final Map<String, Drawer> DRAWERS = new LinkedHashMap<>();
    private static final Set<String> DISABLED = ConcurrentHashMap.newKeySet();
    /** Snapshot read by the render thread; rebuilt on (un)register. */
    private static volatile Map.Entry<String, Drawer>[] snapshot = newArray(0);

    private PackDrawers() {}

    @SuppressWarnings("unchecked")
    private static Map.Entry<String, Drawer>[] newArray(int n) {
        return (Map.Entry<String, Drawer>[]) new Map.Entry[n];
    }

    /** key unique per drawer; registering the same key again replaces it (and re-enables it). Client thread. */
    public static synchronized void register(String key, Drawer drawer) {
        if (key == null || drawer == null) return;
        DRAWERS.put(key, drawer);
        DISABLED.remove(key);
        rebuild();
    }

    /** 2.2.0: removes a drawer (selftests, add-ons that turn a feature off). */
    public static synchronized void unregister(String key) {
        if (DRAWERS.remove(key) != null) rebuild();
        DISABLED.remove(key);
    }

    /** 2.2.0: is a drawer registered under this key (enabled or not)? */
    public static synchronized boolean isRegistered(String key) {
        return DRAWERS.containsKey(key);
    }

    /** 2.2.0: was this drawer disabled after throwing? */
    public static boolean isDisabled(String key) {
        return DISABLED.contains(key);
    }

    private static void rebuild() {
        Map.Entry<String, Drawer>[] a = newArray(DRAWERS.size());
        int i = 0;
        for (Map.Entry<String, Drawer> e : DRAWERS.entrySet()) a[i++] = Map.entry(e.getKey(), e.getValue());
        snapshot = a;
    }

    /** Called first by CardItemRenderer for packs. Never throws (a failing drawer is disabled + logged once). */
    public static boolean tryDraw(ItemStack stack, ResourceLocation packId, String set, int tier, ItemDisplayContext ctx,
                                  PoseStack pose, MultiBufferSource buffers, int light, int overlay) {
        Map.Entry<String, Drawer>[] list = snapshot;
        if (list.length == 0) return false;
        for (Map.Entry<String, Drawer> e : list) {
            if (DISABLED.contains(e.getKey())) continue;
            try {
                PoseStack own = new PoseStack();
                own.last().pose().set(pose.last().pose());
                own.last().normal().set(pose.last().normal());
                if (e.getValue().draw(stack, packId, set, tier, ctx, own, buffers, light, overlay)) return true;
            } catch (Throwable t) {
                if (DISABLED.add(e.getKey()))
                    MasterballApi.LOGGER.error("Pack drawer '{}' failed and was disabled for this session", e.getKey(), t);
            }
        }
        return false;
    }
}
