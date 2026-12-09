package com.blib.api.common.pathfinding.v1.evaluator;

/**
 * How a mob climbs walls and ceilings, for the pathfinder's surface moves. Off by default ({@link #DISABLED}).
 * Any collision block grips unless tagged {@code blib:pathfinding/unclimbable}.
 *
 * @param enabled      whether this mob can climb at all
 * @param ceilings     whether it may also hang from ceilings (walls only when false)
 * @param mantleDepth  how deep an overhang it can climb over, in blocks (0 to 2)
 * @param cost         path cost per block climbed, relative to 1.0 for a block walked; at least 1
 * @param maxLetGoDrop the furthest it lets go and drops from a wall or ceiling to the ground, in blocks
 * @param maxRange     the furthest horizontal distance to a target, in blocks, for which climbing is tried
 * @param flatHeight   body height lying flat under a ceiling, in blocks; 0 means its crawl height
 */
public record PathSurfaceConfig(
    boolean enabled,
    boolean ceilings,
    int mantleDepth,
    float cost,
    int maxLetGoDrop,
    int maxRange,
    double flatHeight
) {

    /** No climbing. */
    public static final PathSurfaceConfig DISABLED = new PathSurfaceConfig(false, false, 0, 1.0f, 0, 0);

    /** The deepest overhanging lip a walls-only climber can crest. */
    public static final int MAX_MANTLE_DEPTH = 2;

    /** Default horizontal reach of the climbing search. */
    public static final int DEFAULT_MAX_RANGE = 48;

    public PathSurfaceConfig {
        mantleDepth = Math.max(0, Math.min(MAX_MANTLE_DEPTH, mantleDepth));
        cost = Math.max(1.0f, cost);
        maxLetGoDrop = Math.max(1, maxLetGoDrop);
        maxRange = Math.max(1, maxRange);
        flatHeight = Math.max(0.0, flatHeight);
    }

    /**
     * A config whose body lies flat at its crawl height.
     *
     * @param enabled      whether this mob can climb at all
     * @param ceilings     whether it may also hang from ceilings
     * @param mantleDepth  how deep an overhanging lip it can crest
     * @param cost         path cost per block climbed
     * @param maxLetGoDrop the furthest it lets go and drops
     * @param maxRange     the furthest horizontal distance for which the climbing search is tried
     */
    public PathSurfaceConfig(boolean enabled, boolean ceilings, int mantleDepth, float cost, int maxLetGoDrop, int maxRange) {
        this(enabled, ceilings, mantleDepth, cost, maxLetGoDrop, maxRange, 0.0);
    }

    /**
     * Sets the body's real height lying flat under a ceiling, for mobs taller than their crawl height, so the planner
     * does not route them through holds they cannot fit into.
     *
     * @param flatHeight the body's real height lying flat, in blocks
     * @return this config with that flat height
     */
    public PathSurfaceConfig withFlatHeight(double flatHeight) {
        return new PathSurfaceConfig(enabled, ceilings, mantleDepth, cost, maxLetGoDrop, maxRange, flatHeight);
    }

    /**
     * A wall climber that may also hang from ceilings, and may mantle over a lip up to {@link #MAX_MANTLE_DEPTH} deep as
     * well as crawl under it, whichever route is shorter.
     *
     * @param cost         path cost per block climbed (1 = as cheap as walking)
     * @param maxLetGoDrop the furthest it drops from a wall or ceiling to the ground
     * @return the config
     */
    public static PathSurfaceConfig wallsAndCeilings(float cost, int maxLetGoDrop) {
        return new PathSurfaceConfig(true, true, MAX_MANTLE_DEPTH, cost, maxLetGoDrop, DEFAULT_MAX_RANGE);
    }

    /**
     * A climber that holds walls only and crests an overhanging lip up to {@link #MAX_MANTLE_DEPTH} deep.
     *
     * @param cost         path cost per block climbed (1 = as cheap as walking)
     * @param maxLetGoDrop the furthest it drops from a wall to the ground
     * @return the config
     */
    public static PathSurfaceConfig wallsOnly(float cost, int maxLetGoDrop) {
        return new PathSurfaceConfig(true, false, MAX_MANTLE_DEPTH, cost, maxLetGoDrop, DEFAULT_MAX_RANGE);
    }
}
