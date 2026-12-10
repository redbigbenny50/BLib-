package com.blib.neoforge.internal.client.facade;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.client.ChunkRenderTypeSet;
import net.neoforged.neoforge.client.model.data.ModelData;
import net.neoforged.neoforge.client.model.data.ModelProperty;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

import com.blib.api.client.model.v1.facade.FacadeBakedModel;
import com.blib.api.client.model.v1.facade.FacadeCoveredBakedModel;
import com.blib.api.common.block.v1.facade.FacadeCover;

/**
 * NeoForge covered pipe or cable: the pipe's own model with its own model data and layers, plus the cover read from the
 * block entity as model data and served in the cover's layer (cutout frame, or the disguise's own layer).
 */
@ApiStatus.Internal
public final class NeoForgeFacadeCoveredBakedModel extends FacadeCoveredBakedModel {

    private static final ModelProperty<BlockState> COVER_FACADE = new ModelProperty<>();

    private static final ModelProperty<BlockState> COVER_DISGUISE = new ModelProperty<>();

    /** Another mod's pipe hidden inside its disguised cover is not drawn. */
    private static final ModelProperty<Boolean> HIDE_PIPE = new ModelProperty<>();

    public NeoForgeFacadeCoveredBakedModel(BakedModel base) {
        super(base);
    }

    @Override
    public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData modelData) {
        var data = base.getModelData(level, pos, state, modelData);
        return withCover(data, FacadeCover.of(level, pos), state, level, pos);
    }

    /**
     * Adds a cover's look to model data without asking the pipe's own model. Used for a piston-moved pipe in flight,
     * where the pipe's model would be asked about a spot it is not at (some mods expect their block entity there).
     */
    public ModelData withCover(ModelData data, @Nullable FacadeCover cover, BlockState state, BlockAndTintGetter level, BlockPos pos) {
        if (cover == null || cover.getFacade() == null) {
            return data;
        }

        var builder = data.derive().with(COVER_FACADE, cover.getFacade());

        if (cover.getDisguise() != null) {
            builder.with(COVER_DISGUISE, cover.getDisguise());
        }

        if (hidesPipe(cover, state, level, pos)) {
            builder.with(HIDE_PIPE, Boolean.TRUE);
        }

        return builder.build();
    }

    @Override
    public List<BakedQuad> getQuads(
        @Nullable BlockState state,
        @Nullable Direction side,
        RandomSource random,
        ModelData data,
        @Nullable RenderType renderType
    ) {
        var facade = data.get(COVER_FACADE);
        var pipe = facade != null && Boolean.TRUE.equals(data.get(HIDE_PIPE))
            ? List.<BakedQuad>of()
            : base.getQuads(state, side, random, data, renderType);

        if (facade == null) {
            return pipe;
        }

        var disguise = data.get(COVER_DISGUISE);

        if (renderType != null && renderType != coverLayer(disguise)) {
            return pipe;
        }

        var cover = state == null ? coverQuads(facade, disguise, side, random) : coverQuads(state, facade, disguise, side, random);

        if (cover.isEmpty()) {
            return pipe;
        }

        var all = new ArrayList<BakedQuad>(pipe.size() + cover.size());
        all.addAll(pipe);
        all.addAll(cover);

        return all;
    }

    @Override
    public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
        var pipe = base.getRenderTypes(state, random, data);
        var facade = data.get(COVER_FACADE);

        return facade == null ? pipe : ChunkRenderTypeSet.union(pipe, ChunkRenderTypeSet.of(coverLayer(data.get(COVER_DISGUISE))));
    }

    /**
     * Other mods' pipes often decide their particle texture and shading from their model data (Create, Refined Storage,
     * AE2), so the wrapper hands those questions straight to the pipe's own model.
     */
    @Override
    public net.minecraft.client.renderer.texture.TextureAtlasSprite getParticleIcon(ModelData data) {
        return base.getParticleIcon(data);
    }

    @Override
    public net.neoforged.neoforge.common.util.TriState useAmbientOcclusion(BlockState state, ModelData data, RenderType renderType) {
        return base.useAmbientOcclusion(state, data, renderType);
    }

    /** The frame draws in cutout; a disguise in its own first layer (once, never duplicated). */
    private static RenderType coverLayer(@Nullable BlockState disguise) {
        if (disguise == null) {
            return RenderType.cutout();
        }

        // The same per-disguise answer as the facade's own (one cached lookup, see FacadeModels.DISGUISE_LAYERS).
        return com.blib.internal.client.facade.FacadeModels.DISGUISE_LAYERS.computeIfAbsent(disguise, state -> {
            var layers = FacadeBakedModel.disguiseModel(state).getRenderTypes(state, RandomSource.create(42L), ModelData.EMPTY).asList();

            return layers.isEmpty() ? RenderType.solid() : layers.get(0);
        });
    }
}
