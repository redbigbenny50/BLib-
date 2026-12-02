package com.blib.api.client.model.v1.facade;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.block.model.BakedQuad;
import net.minecraft.client.renderer.block.model.ItemOverrides;
import net.minecraft.client.renderer.block.model.ItemTransforms;
import net.minecraft.client.renderer.texture.TextureAtlasSprite;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.Nullable;

import java.util.List;

import com.blib.api.common.block.v1.facade.FacadeCover;

/**
 * ⭐ A COVERED PIPE OR CABLE: its own model plus the facade cover it carries ({@link FacadeCover}). BLib swaps this in
 * for every covered block state of a {@code FacadeCoverable} block. The cover's faces come straight from the facade's
 * own model ({@link FacadeBakedModel}), so a cover looks exactly like that facade placed on its own, frame or disguise.
 * <p>
 * Plain {@link #getQuads(BlockState, Direction, RandomSource)} returns only the pipe: the cover lives in the block
 * entity, which vanilla's model API cannot see. Each loader's subclass reads it at render time and adds
 * {@link #coverQuads}.
 * </p>
 * Where the cover is a see-through frame the pipe shows through its gaps; where it is disguised, its solid faces hide
 * whatever of the pipe is inside, and any part outside the shape stays visible, as ruled.
 */
public class FacadeCoveredBakedModel implements BakedModel {

    /**
     * Dec 1 - a cover on ANOTHER mod's pipe tints its disguise through tint indices moved up by this much, so they
     * never collide with the pipe's own tinted faces; BLib's wrapper round the pipe's colour handler answers them
     * ({@code FacadeModels.wrapExternalColors}).
     */
    public static final int EXTERNAL_TINT_OFFSET = 1000;

    protected final BakedModel base;

    public FacadeCoveredBakedModel(BakedModel base) {
        this.base = base;
    }

    public BakedModel getBase() {
        return base;
    }

    /** The cover's faces: the facade's frame, or its disguise when it has one. */
    public static List<BakedQuad> coverQuads(
        BlockState facadeState,
        @Nullable BlockState disguise,
        @Nullable Direction side,
        RandomSource random
    ) {
        if (!(Minecraft.getInstance().getBlockRenderer().getBlockModel(facadeState) instanceof FacadeBakedModel facade)) {
            return List.of();
        }

        return disguise == null ? facade.getQuads(facadeState, side, random) : facade.getDisguiseQuads(facadeState, disguise, side);
    }

    /**
     * The cover's faces for a pipe: on another mod's pipe (not {@code FacadeCoverable}) the disguise's tinted faces get
     * {@link #EXTERNAL_TINT_OFFSET} added to their tint index.
     */
    public static List<BakedQuad> coverQuads(
        BlockState pipe,
        BlockState facadeState,
        @Nullable BlockState disguise,
        @Nullable Direction side,
        RandomSource random
    ) {
        var quads = coverQuads(facadeState, disguise, side, random);

        if (disguise == null || pipe.getBlock() instanceof com.blib.api.common.block.v1.facade.FacadeCoverable) {
            return quads;
        }

        java.util.ArrayList<BakedQuad> shifted = null;

        for (var i = 0; i < quads.size(); i++) {
            var quad = quads.get(i);

            if (quad.getTintIndex() < 0) {
                if (shifted != null) {
                    shifted.add(quad);
                }

                continue;
            }

            if (shifted == null) {
                shifted = new java.util.ArrayList<>(quads.size());
                shifted.addAll(quads.subList(0, i));
            }

            shifted.add(
                new BakedQuad(
                    quad.getVertices(),
                    quad.getTintIndex() + EXTERNAL_TINT_OFFSET,
                    quad.getDirection(),
                    quad.getSprite(),
                    quad.isShade()
                )
            );
        }

        return shifted == null ? quads : shifted;
    }

    /**
     * True when the pipe itself should not be drawn: another mod's pipe sitting inside a disguised cover, poking out by
     * a pixel or less ({@code FacadeCover#hides}). Our own pipes keep their existing drawing.
     */
    public static boolean hidesPipe(
        com.blib.api.common.block.v1.facade.FacadeCover cover,
        BlockState pipe,
        net.minecraft.world.level.BlockGetter level,
        net.minecraft.core.BlockPos pos
    ) {
        return !(pipe.getBlock() instanceof com.blib.api.common.block.v1.facade.FacadeCoverable)
            && com.blib.api.common.block.v1.facade.ExternalFacadeCovers.hidesPipe(cover, pipe, level, pos);
    }

    @Override
    public List<BakedQuad> getQuads(@Nullable BlockState state, @Nullable Direction side, RandomSource random) {
        return base.getQuads(state, side, random);
    }

    @Override
    public boolean useAmbientOcclusion() {
        return base.useAmbientOcclusion();
    }

    @Override
    public boolean isGui3d() {
        return base.isGui3d();
    }

    @Override
    public boolean usesBlockLight() {
        return base.usesBlockLight();
    }

    @Override
    public boolean isCustomRenderer() {
        return base.isCustomRenderer();
    }

    @Override
    public TextureAtlasSprite getParticleIcon() {
        return base.getParticleIcon();
    }

    @Override
    public ItemTransforms getTransforms() {
        return base.getTransforms();
    }

    @Override
    public ItemOverrides getOverrides() {
        return base.getOverrides();
    }
}
