package com.blib.neoforge.internal.client.facade;

import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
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

import java.util.List;

import com.blib.api.client.model.v1.facade.FacadeBakedModel;
import com.blib.api.common.block.v1.facade.FacadeBlock;
import com.blib.api.common.block.v1.facade.FacadeBlockEntity;
import com.blib.api.common.block.v1.facade.FacadeShape;

/**
 * NeoForge facade model: the disguise travels as model data. NeoForge asks {@link #getModelData} with the world and
 * position while meshing a section, so the facade's block entity is read right there; the disguise's faces are then
 * served in the disguise's own render layer (stone solid, glass translucent, leaves cutout), the plain frame in cutout.
 */
@ApiStatus.Internal
public final class NeoForgeFacadeBakedModel extends FacadeBakedModel {

    private static final ModelProperty<BlockState> DISGUISE = new ModelProperty<>();

    private static final ChunkRenderTypeSet FRAME_LAYER = ChunkRenderTypeSet.of(RenderType.cutout());

    public NeoForgeFacadeBakedModel(BakedModel original, FacadeShape shape) {
        super(original, shape);
    }

    @Override
    public ModelData getModelData(BlockAndTintGetter level, BlockPos pos, BlockState state, ModelData modelData) {
        if (
            state.getBlock() instanceof FacadeBlock
                && state.getValue(FacadeBlock.DISGUISED)
                && level.getBlockEntity(pos) instanceof FacadeBlockEntity facade
                && facade.getDisguise() != null
        ) {
            return ModelData.of(DISGUISE, facade.getDisguise());
        }

        return ModelData.EMPTY;
    }

    @Override
    public List<BakedQuad> getQuads(
        @Nullable BlockState state,
        @Nullable Direction side,
        RandomSource random,
        ModelData data,
        @Nullable RenderType renderType
    ) {
        var disguise = data.get(DISGUISE);

        if (disguise == null) {
            return renderType == null || renderType == RenderType.cutout() ? getQuads(state, side, random) : List.of();
        }

        if (renderType != null && renderType != primaryLayer(disguise)) {
            return List.of();
        }

        return getDisguiseQuads(state, disguise, side);
    }

    @Override
    public ChunkRenderTypeSet getRenderTypes(BlockState state, RandomSource random, ModelData data) {
        var disguise = data.get(DISGUISE);

        return disguise == null ? FRAME_LAYER : ChunkRenderTypeSet.of(primaryLayer(disguise));
    }

    @Override
    public TextureAtlasSprite getParticleIcon(ModelData data) {
        var disguise = data.get(DISGUISE);

        return disguise == null ? getParticleIcon() : disguiseModel(disguise).getParticleIcon(ModelData.EMPTY);
    }

    /** The disguise's own chunk layer; a block that draws in several layers uses its first, once (never duplicated). */
    private static RenderType primaryLayer(BlockState disguise) {
        return com.blib.internal.client.facade.FacadeModels.DISGUISE_LAYERS.computeIfAbsent(disguise, state -> {
            var layers = disguiseModel(state).getRenderTypes(state, RandomSource.create(42L), ModelData.EMPTY).asList();

            return layers.isEmpty() ? RenderType.solid() : layers.get(0);
        });
    }
}
