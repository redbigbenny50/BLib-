package com.blib.fabric.internal.client.facade;

import net.fabricmc.fabric.api.renderer.v1.RendererAccess;
import net.fabricmc.fabric.api.renderer.v1.material.BlendMode;
import net.fabricmc.fabric.api.renderer.v1.model.FabricBakedModel;
import net.fabricmc.fabric.api.renderer.v1.render.RenderContext;
import net.minecraft.client.renderer.ItemBlockRenderTypes;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.util.RandomSource;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.level.BlockAndTintGetter;
import net.minecraft.world.level.block.state.BlockState;
import org.jetbrains.annotations.ApiStatus;

import java.util.function.Supplier;

import com.blib.api.client.model.v1.facade.FacadeCoveredBakedModel;
import com.blib.api.common.block.v1.facade.FacadeCover;

/**
 * Fabric covered pipe or cable: the pipe's own model emits itself as usual, then the cover is read from the block
 * entity and emitted in its layer (cutout frame, or the disguise's own layer). Works under Indigo and Sodium.
 */
@ApiStatus.Internal
public final class FabricFacadeCoveredBakedModel extends FacadeCoveredBakedModel implements FabricBakedModel {

    private static final Direction[] SIDES = {
        Direction.DOWN,
        Direction.UP,
        Direction.NORTH,
        Direction.SOUTH,
        Direction.WEST,
        Direction.EAST,
        null };

    public FabricFacadeCoveredBakedModel(BakedModel base) {
        super(base);
    }

    @Override
    public boolean isVanillaAdapter() {
        return false;
    }

    @Override
    public void emitBlockQuads(
        BlockAndTintGetter blockView,
        BlockState state,
        BlockPos pos,
        Supplier<RandomSource> randomSupplier,
        RenderContext context
    ) {
        var cover = FacadeCover.of(blockView, pos);

        // Dec 1 - another mod's pipe hidden inside its disguised cover is not drawn.
        if (cover == null || cover.getFacade() == null || !hidesPipe(cover, state, blockView, pos)) {
            ((FabricBakedModel) base).emitBlockQuads(blockView, state, pos, randomSupplier, context);
        }

        if (cover == null || cover.getFacade() == null) {
            return;
        }

        var disguise = cover.getDisguise();
        RenderType layer = disguise == null ? RenderType.cutout() : ItemBlockRenderTypes.getChunkRenderType(disguise);
        var material = RendererAccess.INSTANCE.getRenderer().materialFinder().blendMode(BlendMode.fromRenderLayer(layer)).find();
        var emitter = context.getEmitter();

        for (var side : SIDES) {
            for (var quad : coverQuads(state, cover.getFacade(), disguise, side, randomSupplier.get())) {
                emitter.fromVanilla(quad, material, side);
                emitter.emit();
            }
        }
    }

    @Override
    public void emitItemQuads(ItemStack stack, Supplier<RandomSource> randomSupplier, RenderContext context) {
        ((FabricBakedModel) base).emitItemQuads(stack, randomSupplier, context);
    }
}
