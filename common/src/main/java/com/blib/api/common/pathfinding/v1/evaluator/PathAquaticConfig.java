package com.blib.api.common.pathfinding.v1.evaluator;

/**
 * How a mob lives in water (and, for nether creatures, lava): Nov 10.
 * <p>
 * [stated] the aquamorph is "a fully aquatic species ... it can follow prey onto land and if forced walk on its arms
 * and drag its tail but it will only go so far before turning back around"; the nauticomorph "will be able to fully
 * transverse land and sea"; and the nether strains "should treat lava the same as water". BLib's ordinary water pathing
 * is built for a land mob crossing water. This config turns the water into a home:
 * </p>
 * <ul>
 * <li>{@link Mode#AQUATIC} - full 3D swimming (diagonals up and down as well as across), a preferred depth below the
 * surface and an optional preferred level, and a LAND LEASH: a route may run at most {@link #maxLandDistance} blocks
 * out of the fluid. Land should also cost it far more than water in the evaluator's terrain costs.</li>
 * <li>{@link Mode#AMPHIBIOUS} - full 3D swimming, land and water alike, no leash.</li>
 * <li>{@link Mode#NONE} - BLib's ordinary swimmer, as before.</li>
 * </ul>
 * <p>
 * {@link #swimsInLava} is separate from the mode: with it, lava is a swim fluid exactly like water for this mob - the
 * planner swims through it and the movement swims in it instead of sinking. Such a mob's navigator must also use
 * {@code TerrainClassifiers.GROUND_AND_SWIM_FLUIDS} so its start and goal in lava classify as swimming.
 * </p>
 *
 * @param mode            how much this mob belongs in the water
 * @param swimsInLava     whether lava is a swim fluid for this mob
 * @param preferredDepth  how many blocks of fluid it prefers over its head (AQUATIC); 0 for no preference
 * @param maxLandDistance how many blocks of land a route may cross out of the fluid (AQUATIC)
 */
public record PathAquaticConfig(
    Mode mode,
    boolean swimsInLava,
    int preferredDepth,
    int maxLandDistance
) {

    /** How much a mob belongs in the water. */
    public enum Mode {
        /** BLib's ordinary swimmer: crosses water, lives on land. */
        NONE,
        /** Lives in the water; leashed to it on land. */
        AQUATIC,
        /** At home on land and in the water alike. */
        AMPHIBIOUS
    }

    /** Ordinary pathing; water only. */
    public static final PathAquaticConfig DEFAULT = new PathAquaticConfig(Mode.NONE, false, 0, Integer.MAX_VALUE);

    public PathAquaticConfig {
        mode = mode == null ? Mode.NONE : mode;
        preferredDepth = Math.max(0, preferredDepth);
        maxLandDistance = Math.max(0, maxLandDistance);
    }

    /**
     * A fully aquatic mob.
     *
     * @param preferredDepth  blocks of fluid it prefers over its head
     * @param maxLandDistance blocks of land a route may cross out of the fluid
     * @param swimsInLava     whether lava counts as a swim fluid too
     * @return the config
     */
    public static PathAquaticConfig aquatic(int preferredDepth, int maxLandDistance, boolean swimsInLava) {
        return new PathAquaticConfig(Mode.AQUATIC, swimsInLava, preferredDepth, maxLandDistance);
    }

    /**
     * An amphibious mob.
     *
     * @param swimsInLava whether lava counts as a swim fluid too
     * @return the config
     */
    public static PathAquaticConfig amphibious(boolean swimsInLava) {
        return new PathAquaticConfig(Mode.AMPHIBIOUS, swimsInLava, 0, Integer.MAX_VALUE);
    }

    /**
     * An ordinary swimmer for which lava is a swim fluid too - the nether strains.
     *
     * @return the config
     */
    public static PathAquaticConfig lavaSwimmer() {
        return new PathAquaticConfig(Mode.NONE, true, 0, Integer.MAX_VALUE);
    }

    /** {@return whether this mob swims in full 3D, diagonals up and down included} */
    public boolean fullSwim() {
        return mode != Mode.NONE;
    }

    /** {@return whether routes are leashed to the fluid} */
    public boolean leashed() {
        return mode == Mode.AQUATIC;
    }
}
