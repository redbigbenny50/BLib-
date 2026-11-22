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

    public NeoForgeFacadeCoveredBakedModel(BakedModel base) {
        super(base);
    }

    @Override
    public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData modelData) {
        var data = base.getModelData(level, pos, state, modelData);
        var cover = FacadeCover.of(level, pos);

        if (cover == null || cover.getFacade() == null) {
            return data;
        }

        var builder = data.derive().with(COVER_FACADE, cover.getFacade());

        if (cover.getDisguise() != null) {
            builder.with(COVER_DISGUISE, cover.getDisguise());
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
        var pipe = base.getQuads(state, side, random, data, renderType);
        var facade = data.get(COVER_FACADE);

        if (facade == null) {
            return pipe;
        }

        var disguise = data.get(COVER_DISGUISE);

        if (renderType != null && renderType != coverLayer(disguise)) {
            return pipe;
        }

        var cover = coverQuads(facade, disguise, side, random);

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

    /** The frame draws in cutout; a disguise in its own first layer (once, never duplicated). */
    private static RenderType coverLayer(@Nullable BlockState disguise) {
        if (disguise == null) {
            return RenderType.cutout();
        }

        var layers = FacadeBakedModel.disguiseModel(disguise).getRenderTypes(disguise, RandomSource.create(42L), ModelData.EMPTY).asList();

        return layers.isEmpty() ? RenderType.solid() : layers.get(0);
    }
}
