package com.blib.api.common.pathfinding.v1.terrain;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.LevelReader;
import org.jetbrains.annotations.Nullable;

/**
 * Default {@link TerrainClassifier} implementations.
 */
public final class TerrainClassifiers {

    /**
     * Classifies positions for ground-only pathfinding. A position is GROUND if the block at feet level is passable and
     * the block below is solid.
     */
    public static final TerrainClassifier GROUND_ONLY = TerrainClassifiers::classifyGroundOnly;

    /**
     * Classifies standable ground and water volumes. Water is returned only when ground classification fails, so
     * shallow dry ground remains preferred over swimming.
     */
    public static final TerrainClassifier GROUND_AND_WATER = TerrainClassifiers::classifyGroundAndWater;

    /**
     * Nov 10 - like {@link #GROUND_AND_WATER}, with lava classified as swimmable too: for mobs that swim in lava (the
     * nether strains), whose evaluator config sets {@code PathAquaticConfig#swimsInLava}. A separate classifier keeps a
     * separate terrain cache, so ordinary mobs still see lava as impassable.
     */
    public static final TerrainClassifier GROUND_AND_SWIM_FLUIDS = TerrainClassifiers::classifyGroundAndSwimFluids;

    private static @Nullable TerrainType classifyGroundAndSwimFluids(LevelReader level, BlockPos pos) {
        var ground = classifyAsGround(level, pos);

        if (ground != null) {
            return ground;
        }

        var fluid = level.getBlockState(pos).getFluidState();

        return fluid.is(FluidTags.WATER) || fluid.is(FluidTags.LAVA) ? TerrainType.WATER : null;
    }

    private static @Nullable TerrainType classifyGroundOnly(LevelReader level, BlockPos pos) {
        return classifyAsGround(level, pos);
    }

    private static @Nullable TerrainType classifyGroundAndWater(LevelReader level, BlockPos pos) {
        var ground = classifyAsGround(level, pos);

        if (ground != null) {
            return ground;
        }

        return classifyAsWater(level, pos);
    }

    private static @Nullable TerrainType classifyAsGround(LevelReader level, BlockPos pos) {
        var stateAtFeet = level.getBlockState(pos);
        var stateBelow = level.getBlockState(pos.below());

        if (!stateAtFeet.isSolid() && !stateAtFeet.liquid() && stateBelow.isSolid() && !stateBelow.liquid()) {
            return TerrainType.GROUND;
        }

        return null;
    }

    private static @Nullable TerrainType classifyAsWater(LevelReader level, BlockPos pos) {
        var stateAtFeet = level.getBlockState(pos);

        if (stateAtFeet.getFluidState().is(FluidTags.WATER)) {
            return TerrainType.WATER;
        }

        return null;
    }

    private TerrainClassifiers() {
        throw new UnsupportedOperationException();
    }
}
