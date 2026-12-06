package com.blib.api.common.block.v1.facade;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.StairsShape;
import org.jetbrains.annotations.Nullable;

/**
 * Dec 6 - stair facades turning corners. [stated] "they dont bend properly next to other stairs like normal stairs do
 * when i try to place them over cables".
 * <p>
 * A Stairs facade bends exactly as a vanilla staircase does - an inside or an outside corner, left or right - by the
 * same rules, looking at the stair facades in front of and behind it. What is different is WHERE a stair facade can be:
 * standing as its own block, or lying over a pipe or cable as that block's cover (one of our own, or another mod's).
 * {@link #at} finds it in all three places, so a run of stairs bends the same whether or not there is a cable under any
 * part of it.
 * </p>
 * <p>
 * A placed facade is told about its neighbours by the game. A cover is not - it is not the block in that space, and it
 * arrives a moment after the block's own change - so every place that puts a cover on, takes one off or changes a stair
 * facade calls {@link #refreshAround} and the bend is worked out again then. Nothing here runs per tick.
 * </p>
 */
public final class FacadeStairs {

    private FacadeStairs() {}

    /** {@return whether this is a Stairs facade state} (one that can bend). */
    public static boolean isStairs(@Nullable BlockState state) {
        return state != null && state.getBlock() instanceof FacadeBlock && state.hasProperty(FacadeBlock.STAIRS_SHAPE);
    }

    /**
     * The Stairs facade at {@code pos}, as a block or as the cover of the pipe or cable there, or null. Reads the block
     * state first; the cover (a block entity or a stored cover) is only looked up where a covered block stands.
     */
    public static @Nullable BlockState at(BlockGetter level, BlockPos pos) {
        var state = level.getBlockState(pos);

        if (isStairs(state)) {
            return state;
        }

        if (state.isAir() || FacadeCover.state(level, pos, state) == FacadeCover.State.NONE) {
            return null;
        }

        var cover = FacadeCover.of(level, pos);
        var facade = cover == null ? null : cover.getFacade();
        return isStairs(facade) ? facade : null;
    }

    /**
     * How the stairs {@code state} at {@code pos} bend: vanilla's own rule (StairBlock.getStairsShape), read from the
     * stair facades around it. A stair behind it (the way it faces) turned sideways makes an outside corner, one in
     * front of it an inside corner, unless a stair beside it already continues the straight run.
     */
    public static StairsShape shapeFor(BlockState state, BlockGetter level, BlockPos pos) {
        var facing = state.getValue(FacadeBlock.FACING);
        var half = state.getValue(FacadeBlock.HALF);
        var back = at(level, pos.relative(facing));

        if (back != null && back.getValue(FacadeBlock.HALF) == half) {
            var backFacing = back.getValue(FacadeBlock.FACING);

            if (backFacing.getAxis() != facing.getAxis() && canTakeShape(state, level, pos, backFacing.getOpposite())) {
                return backFacing == facing.getCounterClockWise() ? StairsShape.OUTER_LEFT : StairsShape.OUTER_RIGHT;
            }
        }

        var front = at(level, pos.relative(facing.getOpposite()));

        if (front != null && front.getValue(FacadeBlock.HALF) == half) {
            var frontFacing = front.getValue(FacadeBlock.FACING);

            if (frontFacing.getAxis() != facing.getAxis() && canTakeShape(state, level, pos, frontFacing)) {
                return frontFacing == facing.getCounterClockWise() ? StairsShape.INNER_LEFT : StairsShape.INNER_RIGHT;
            }
        }

        return StairsShape.STRAIGHT;
    }

    private static boolean canTakeShape(BlockState state, BlockGetter level, BlockPos pos, Direction side) {
        var beside = at(level, pos.relative(side));
        return beside == null
            || beside.getValue(FacadeBlock.FACING) != state.getValue(FacadeBlock.FACING)
            || beside.getValue(FacadeBlock.HALF) != state.getValue(FacadeBlock.HALF);
    }

    /**
     * Works out the bend of the stair facade at {@code pos} again, whether it is a block or a cover, and applies it if
     * it changed. Server side only; a client is told through the usual block and cover updates.
     */
    public static void refresh(Level level, BlockPos pos) {
        // ⚠ Never reaches into a chunk that is not loaded: asking for its block would load it.
        if (!(level instanceof ServerLevel serverLevel) || !level.isLoaded(pos)) {
            return;
        }

        var state = level.getBlockState(pos);

        if (isStairs(state)) {
            var bent = state.setValue(FacadeBlock.STAIRS_SHAPE, shapeFor(state, level, pos));

            if (bent != state) {
                level.setBlock(pos, bent, Block.UPDATE_ALL);
            }

            return;
        }

        if (state.isAir() || FacadeCover.state(level, pos, state) == FacadeCover.State.NONE) {
            return;
        }

        var cover = FacadeCover.of(level, pos);
        var facade = cover == null ? null : cover.getFacade();

        if (!isStairs(facade)) {
            return;
        }

        var bent = facade.setValue(FacadeBlock.STAIRS_SHAPE, shapeFor(facade, level, pos));

        if (bent == facade) {
            return;
        }

        if (level.getBlockEntity(pos) instanceof FacadeCoverHolder) {
            cover.reshape(bent);
            FacadeCover.markUpdated(level, pos);
            // The cover's collision changed without a block change: paths and terrain caches must hear of it.
            com.blib.api.common.pathfinding.v1.cache.BlockChangeLog.record(serverLevel, pos);
            com.blib.api.common.pathfinding.v1.cache.TerrainCacheRegistry.onBlockChanged(serverLevel, pos);
        } else {
            ExternalFacadeCovers.reshape(serverLevel, pos, cover, bent);
        }
    }

    /** {@link #refresh} for the four blocks beside {@code pos}: call when a stair facade arrives, leaves or changes. */
    public static void refreshAround(Level level, BlockPos pos) {
        if (level.isClientSide) {
            return;
        }

        for (var side : Direction.Plane.HORIZONTAL) {
            refresh(level, pos.relative(side));
        }
    }

    /** {@link #refresh} at {@code pos} and {@link #refreshAround} it: a stair cover has just been put on here. */
    public static void refreshWithNeighbours(Level level, BlockPos pos) {
        refresh(level, pos);
        refreshAround(level, pos);
    }
}
