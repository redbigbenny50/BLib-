package com.blib.internal.mixin;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.blib.api.common.pathfinding.v1.cache.TerrainCacheRegistry;

@Mixin(LevelChunk.class)
public abstract class MixinLevelChunk_TerrainCacheInvalidation {

    @Shadow
    public abstract Level getLevel();

    @Inject(at = @At("RETURN"), method = "setBlockState")
    private void onSetBlockState(BlockPos pos, BlockState state, boolean flag, CallbackInfoReturnable<BlockState> cir) {
        var previous = cir.getReturnValue();

        if (previous == null) {
            return;
        }

        // Every real change goes into the change log, before the same-shape shortcut below. The path evaluator keeps
        // its lookup caches between searches and asks this log whether anything changed in its area; those caches
        // include block-break decisions, which a same-shape swap (stone to resin) does change. Server levels only: the
        // client never searches.
        if (!getLevel().isClientSide()) {
            com.blib.api.common.pathfinding.v1.cache.BlockChangeLog.record(getLevel(), pos);
        }

        // Invalidation drops a whole 16^3 section on every setBlockState, so skip changes that keep the block,
        // collision
        // shape and fluid. Shape reference equality is fine: shapes are cached per state, and a miss just invalidates.
        if (previous.getBlock() == state.getBlock()) {
            var level = getLevel();

            // The fluid must match too: waterlogging doesn't change the collision shape, but classifiers tell water
            // from ground (e.g. GROUND_AND_WATER), so a flooded node would keep its old "dry ground" classification.
            if (
                previous.getFluidState() == state.getFluidState()
                    && previous.getCollisionShape(level, pos) == state.getCollisionShape(level, pos)
            ) {
                return;
            }
        }

        TerrainCacheRegistry.onBlockChanged(getLevel(), pos);
    }
}
