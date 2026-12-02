package com.blib.internal.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.WalkNodeEvaluator;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;
import com.blib.internal.facade.ExternalFacadeCoverableState;

/**
 * Dec 1 - vanilla's pathfinder (zombies, villagers, golems) decides a block's path type from its block STATE, which
 * knows nothing about a facade cover on another mod's pipe. So a mob would try to walk through a full cover. Here the
 * pipe's state is swapped for its cover's facade state when one is there, so the path type is the facade's: blocked for
 * a full block, walkable for a slab. This also feeds Lithium's per-state path cache the facade, not the pipe. Only
 * covered pipes are touched; every other block pays one stored-byte read.
 */
@Mixin(WalkNodeEvaluator.class)
public abstract class MixinWalkNodeEvaluator_ExternalFacadeCover {

    @WrapOperation(
        method = "getPathTypeFromState",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/BlockGetter;getBlockState(Lnet/minecraft/core/BlockPos;)Lnet/minecraft/world/level/block/state/BlockState;",
            ordinal = 0
        )
    )
    private static BlockState blib$coverPathState(BlockGetter level, BlockPos pos, Operation<BlockState> original) {
        var state = original.call(level, pos);
        return ((ExternalFacadeCoverableState) state).blib$isExternalCoverable()
            ? ExternalFacadeCovers.pathState(state, level, pos)
            : state;
    }
}
