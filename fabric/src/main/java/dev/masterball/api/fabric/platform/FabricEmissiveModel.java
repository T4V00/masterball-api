package dev.masterball.api.fabric.platform;

import net.fabricmc.fabric.api.renderer.v1.Renderer;
import net.fabricmc.fabric.api.renderer.v1.RendererAccess;
import net.fabricmc.fabric.api.renderer.v1.material.RenderMaterial;
import net.fabricmc.fabric.api.renderer.v1.mesh.QuadEmitter;
import net.fabricmc.fabric.api.renderer.v1.model.ForwardingBakedModel;
import net.fabricmc.fabric.api.renderer.v1.render.RenderContext;
import net.fabricmc.fabric.api.util.TriState;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;

import java.util.function.Supplier;

/**
 * {@link dev.masterball.api.platform.ClientPlatform#emissiveFaces} on Fabric: a block model wrapper that re-emits the
 * wrapped model's quads through the Fabric Renderer API, the unshaded ones ({@code "shade": false} elements) with an
 * emissive material (full brightness, no diffuse shading, no ambient occlusion) and the rest with the default one.
 */
final class FabricEmissiveModel extends ForwardingBakedModel {
    private static final Direction[] SIDES = Direction.values();

    private final RenderMaterial standard, glow;

    private FabricEmissiveModel(BakedModel wrapped, RenderMaterial standard, RenderMaterial glow) {
        this.wrapped = wrapped;
        this.standard = standard;
        this.glow = glow;
    }

    /** The wrapped model, or the model itself if no renderer implements the Fabric Renderer API. */
    static BakedModel wrap(BakedModel model) {
        if (model == null || model instanceof FabricEmissiveModel) return model;
        Renderer renderer = RendererAccess.INSTANCE.getRenderer();
        if (renderer == null) return model;
        RenderMaterial standard = renderer.materialFinder().find();
        RenderMaterial glow = renderer.materialFinder().emissive(true).disableDiffuse(true).ambientOcclusion(TriState.FALSE).find();
        return new FabricEmissiveModel(model, standard, glow);
    }

    @Override
    public boolean isVanillaAdapter() {
        return false;
    }

    @Override
    public void emitBlockQuads(BlockAndTintGetter blockView, BlockState state, BlockPos pos, Supplier<RandomSource> randomSupplier, RenderContext context) {
        QuadEmitter emitter = context.getEmitter();
        for (int i = 0; i <= SIDES.length; i++) {
            Direction side = i < SIDES.length ? SIDES[i] : null;
            for (BakedQuad quad : wrapped.getQuads(state, side, randomSupplier.get())) {
                emitter.fromVanilla(quad, quad.isShade() ? standard : glow, side);
                emitter.emit();
            }
        }
    }
}
