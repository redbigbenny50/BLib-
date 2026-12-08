package com.blib.api.common.pathfinding.v1.evaluator;

/**
 * How a mob lives in water: {@link Mode#AQUATIC} swims in 3D with a land leash, {@link Mode#AMPHIBIOUS} swims in 3D
 * freely, {@link Mode#NONE} is an ordinary swimmer. With {@link #swimsInLava} the navigator must use
 * {@code TerrainClassifiers.GROUND_AND_SWIM_FLUIDS}.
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
