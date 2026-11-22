package com.blib.internal.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.CrossCollisionBlock;
import net.minecraft.world.level.block.FenceBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.blib.api.common.pathfinding.v1.movement.ThinBarrierPasser;

/**
 * Nov 12 - a fence has no collision for a {@link ThinBarrierPasser} (the large xenomorph castes): see that interface
 * for why, and for what was read from the game's code about where an entity's collision is decided.
 * <p>
 * ⚠ {@code require = 0}: if another mod has replaced this method and this cannot be applied, the game still starts -
 * the block then stops those mobs as it always did.
 * </p>
 */
@Mixin(CrossCollisionBlock.class)
public abstract class MixinCrossCollisionBlock_ThinBarrierPass {

    @Inject(method = "getCollisionShape", at = @At("HEAD"), cancellable = true, require = 0)
    private void blib$noCollisionForThinBarrierPassers(
        BlockState state,
        BlockGetter level,
        BlockPos pos,
        CollisionContext context,
        CallbackInfoReturnable<VoxelShape> callback
    ) {
        if (
            // CrossCollisionBlock is fences AND panes and bars; only a fence is passed - a window or a cage still
            // holds.
            state.getBlock() instanceof FenceBlock && ThinBarrierPasser.passes(context)
        ) {
            callback.setReturnValue(Shapes.empty());
        }
    }
}
