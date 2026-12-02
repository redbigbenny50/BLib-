package com.blib.internal.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.piston.PistonBaseBlock;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;
import com.blib.internal.facade.ExternalFacadeCoverCarrier;
import com.blib.internal.facade.ExternalFacadeCoverableState;

/**
 * [stated] Dec 1 - a piston keeps a covered pipe's cover on it. As each pushed or pulled block becomes a moving block,
 * a covered pipe's cover is taken off its old spot (before that spot is cleared, so it never drops) and handed to the
 * moving block, which lands it ({@link MixinPistonMovingBlockEntity_ExternalFacadeCover}). Runs on both sides: the
 * client animates pistons itself, so it carries its own copy and the cover shows the whole way.
 */
@Mixin(PistonBaseBlock.class)
public abstract class MixinPistonBaseBlock_ExternalFacadeCover {

    @WrapOperation(
        method = "moveBlocks",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/block/piston/MovingPistonBlock;newMovingBlockEntity(Lnet/minecraft/core/BlockPos;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/world/level/block/state/BlockState;Lnet/minecraft/core/Direction;ZZ)Lnet/minecraft/world/level/block/entity/BlockEntity;"
        )
    )
    private BlockEntity blib$carryCover(
        BlockPos pos,
        BlockState movingState,
        BlockState movedState,
        Direction direction,
        boolean extending,
        boolean isSourcePiston,
        Operation<BlockEntity> original,
        @Local(argsOnly = true) Level level
    ) {
        var entity = original.call(pos, movingState, movedState, direction, extending, isSourcePiston);

        if (
            !isSourcePiston
                && ((ExternalFacadeCoverableState) movedState).blib$isExternalCoverable()
                && entity instanceof PistonMovingBlockEntity moving
                && moving instanceof ExternalFacadeCoverCarrier carrier
        ) {
            var from = pos.relative(moving.getMovementDirection().getOpposite());
            var cover = ExternalFacadeCovers.takeForMove(level, from);

            if (cover != null) {
                carrier.blib$carriedCovers().put(BlockPos.ZERO, cover);
            }
        }

        return entity;
    }
}
