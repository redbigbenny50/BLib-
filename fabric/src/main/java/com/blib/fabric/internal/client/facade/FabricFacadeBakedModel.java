package com.blib.fabric.internal.client.facade;

import net.fabricmc.fabric.api.renderer.v1.RendererAccess;
import net.fabricmc.fabric.api.renderer.v1.material.BlendMode;
import net.fabricmc.fabric.api.renderer.v1.material.RenderMaterial;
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

import com.blib.api.client.model.v1.facade.FacadeBakedModel;
import com.blib.api.common.block.v1.facade.FacadeBlock;
import com.blib.api.common.block.v1.facade.FacadeBlockEntity;
import com.blib.api.common.block.v1.facade.FacadeShape;

/**
 * Fabric facade model: Fabric's renderer API hands the model the world and position, so the facade's block entity is
 * read while meshing and the disguise's faces are emitted with a material in the disguise's own layer (stone solid,
 * glass translucent, leaves cutout); the plain frame is emitted in cutout. Works under Indigo and Sodium.
 */
@ApiStatus.Internal
public final class FabricFacadeBakedModel extends FacadeBakedModel implements FabricBakedModel {

    private static final Direction[] SIDES = {
        Direction.DOWN,
        Direction.UP,
        Direction.NORTH,
        Direction.SOUTH,
        Direction.WEST,
        Direction.EAST,
        null };

    public FabricFacadeBakedModel(BakedModel original, FacadeShape shape) {
        super(original, shape);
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
        BlockState disguise = null;

        if (
            state.getBlock() instanceof FacadeBlock
                && state.getValue(FacadeBlock.DISGUISED)
                && blockView.getBlockEntity(pos) instanceof FacadeBlockEntity facade
        ) {
            disguise = facade.getDisguise();
        }

        var material = material(disguise == null ? RenderType.cutout() : ItemBlockRenderTypes.getChunkRenderType(disguise));
        var emitter = context.getEmitter();

        for (var side : SIDES) {
            var quads = disguise == null
                ? getQuads(state, side, randomSupplier.get())
                : getDisguiseQuads(state, disguise, side);

            for (var quad : quads) {
                emitter.fromVanilla(quad, material, side);
                emitter.emit();
            }
        }
    }

    /** Items are never disguised: the plain frame, in whatever layer the item renderer picks. */
    @Override
    public void emitItemQuads(ItemStack stack, Supplier<RandomSource> randomSupplier, RenderContext context) {
        var material = RendererAccess.INSTANCE.getRenderer().materialFinder().find();
        var emitter = context.getEmitter();

        for (var side : SIDES) {
            for (var quad : getQuads(null, side, randomSupplier.get())) {
                emitter.fromVanilla(quad, material, side);
                emitter.emit();
            }
        }
    }

    private static RenderMaterial material(RenderType layer) {
        return RendererAccess.INSTANCE.getRenderer().materialFinder().blendMode(BlendMode.fromRenderLayer(layer)).find();
    }
}
