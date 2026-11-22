package com.blib.api.common.pathfinding.v1.evaluator;

/**
 * How a mob climbs walls and ceilings, for the pathfinder's surface moves.
 * <p>
 * Nov 9 - the pathfinder only knew floors, water, ladders and leaps, so a target on a ledge with no stairs, or across a
 * gap with no floor, was out of reach for anything that could not leap it. A mob with this config enabled can also plan
 * routes that cling to walls and, if {@link #ceilings} is set, hang from ceilings. The body stays an upright box; any
 * block with a collision shape is a grip unless it is in the {@code blib:pathfinding/unclimbable} block tag.
 * </p>
 * <p>
 * ⭐ CONTROLLED, NOT ALWAYS ON. Surface nodes are never part of an ordinary search. The pathfinder first searches the
 * normal way; only when the navigator has been told climbing is allowed for this request
 * ({@code PathNavigator.setSurfaceClimbAllowed}) AND that search could not reach the target, or reached it only by a
 * long detour to a target above, does it run a second search that may climb. A mob that never enables this config, or
 * never allows climbing, paths exactly as before.
 * </p>
 * <p>
 * Opt-in per mob: {@link #DISABLED} is the default.
 * </p>
 *
 * @param enabled      whether this mob can climb at all
 * @param ceilings     whether it may also hang from ceilings (walls only when false)
 * @param mantleDepth  how deep an overhanging lip it can crest by swinging out and pulling up onto it, in blocks (0 to
 *                     2). A walls-only climber is stopped by a deeper overhang; a ceiling climber can still go under it
 * @param cost         path cost per block climbed, relative to 1.0 for a block walked; at least 1. A slow climber gets
 *                     a higher cost, so it takes a reasonable walk round more often than a fast one does
 * @param maxLetGoDrop the furthest it lets go and drops from a wall or ceiling to the ground, in blocks
 * @param maxRange     the furthest horizontal distance to a target, in blocks, for which the climbing search is tried
 *                     at all; a far target is approached on foot first and re-planned closer in
 * @param flatHeight   Nov 13 - how tall this mob's body really is lying flat under a ceiling, in blocks; 0 (the
 *                     default) means "its crawl height", as before. See {@link #withFlatHeight}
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

    /** The deepest overhanging lip a walls-only climber can crest, per the design. */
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
     * As before Nov 13: a body that lies flat at its crawl height.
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
     * 🚨 Nov 13 - A TALL BODY ON A CEILING. [stated] "Everything seems to work except for the larger caste ceiling
     * climbing ... the predalien should be the only larger caste that can do it."
     * <p>
     * The planner hung every ceiling climber from a ceiling with a body as tall as its CRAWL height - one block for
     * every xenomorph but the royals. That is right for a body two blocks tall, which lies flat at one. A predalien is
     * four tall and lies flat at two (its box halves), so its routes were planned through a row of holds one block
     * under the ceiling that its body, two blocks thick, could never get into; and a body that tall could not even get
     * from a wall to that row (see UnifiedTerrainEvaluator.SURFACE_FLAT_WALL). A mob whose flat body is taller than its
     * crawl height says so here, and the planner and the body then agree.
     * </p>
     *
     * @param flatHeight the body's real height lying flat, in blocks
     * @return this config with that flat height
     */
    public PathSurfaceConfig withFlatHeight(double flatHeight) {
        return new PathSurfaceConfig(enabled, ceilings, mantleDepth, cost, maxLetGoDrop, maxRange, flatHeight);
    }

    /**
     * A wall climber that may also hang from ceilings - and, Nov 10, may mantle over a lip up to
     * {@link #MAX_MANTLE_DEPTH} deep as well as crawl under it, whichever route is shorter. [tester] a drone stuck
     * under a one-block shelf round a pillar "should be able to just crawl around this or mantle over but it doesnt":
     * crawling under had been its only way past one.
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
