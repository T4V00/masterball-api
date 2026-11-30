package dev.masterball.api.neoforge.platform;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.model.BakedModelWrapper;
import net.neoforged.neoforge.client.model.IQuadTransformer;
import net.neoforged.neoforge.client.model.QuadTransformers;
import net.neoforged.neoforge.client.model.data.ModelData;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * {@link dev.masterball.api.platform.ClientPlatform#emissiveFaces} on NeoForge: the unshaded quads
 * ({@code "shade": false} elements) of the wrapped block model get the maximum baked light. Converted quads are cached
 * (a baked model's quads never change until the next resource reload, which bakes a new wrapper).
 */
final class NeoForgeEmissiveModel extends BakedModelWrapper<BakedModel> {
    private static final IQuadTransformer MAX_LIGHT = QuadTransformers.settingMaxEmissivity();

    private final Map<BakedQuad, BakedQuad> converted = new ConcurrentHashMap<>();

    NeoForgeEmissiveModel(BakedModel original) {
        super(original);
    }

    private List<BakedQuad> convert(List<BakedQuad> quads) {
        List<BakedQuad> out = null;
        for (int i = 0; i < quads.size(); i++) {
            BakedQuad q = quads.get(i);
            if (q.isShade()) {
                if (out != null) out.add(q);
                continue;
            }
            if (out == null) out = new ArrayList<>(quads.subList(0, i));
            out.add(converted.computeIfAbsent(q, MAX_LIGHT::process));
        }
        return out == null ? quads : out;
    }

    @Override
    public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource rand) {
        return convert(super.getQuads(state, side, rand));
    }

    @Override
    public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource rand, ModelData extraData, @Nullable RenderType renderType) {
        return convert(super.getQuads(state, side, rand, extraData, renderType));
    }
}
