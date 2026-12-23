package dev.masterball.api.client;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;

import java.util.HashMap;
import java.util.Map;
import java.util.function.Function;

/**
 * 1.2.0 (2.2.1 hotfix): render types for card / pack / box textures, memoized per texture. RenderType's own factories are
 * memoized too, but mods that inject into them (Entity Texture Features) run their own lookup on every call, which for our
 * generated or not-yet-downloaded textures probed every resource pack each time: thousands of probes per frame froze the
 * game. Render thread only.
 */
public final class RenderTypeCache {
    private RenderTypeCache() {}

    private static final int MAX = 8192;
    private static final Map<ResourceLocation, RenderType> CUT = new HashMap<>(), CUT_NC = new HashMap<>(), TR = new HashMap<>(), EM = new HashMap<>();

    private static RenderType get(Map<ResourceLocation, RenderType> m, ResourceLocation id, Function<ResourceLocation, RenderType> f) {
        RenderType rt = m.get(id);
        if (rt == null) {
            if (m.size() >= MAX) m.clear();
            rt = f.apply(id);
            m.put(id, rt);
        }
        return rt;
    }

    public static RenderType entityCutout(ResourceLocation id) { return get(CUT, id, RenderType::entityCutout); }
    public static RenderType entityCutoutNoCull(ResourceLocation id) { return get(CUT_NC, id, RenderType::entityCutoutNoCull); }
    public static RenderType entityTranslucent(ResourceLocation id) { return get(TR, id, RenderType::entityTranslucent); }
    public static RenderType entityTranslucentEmissive(ResourceLocation id) { return get(EM, id, RenderType::entityTranslucentEmissive); }
}
