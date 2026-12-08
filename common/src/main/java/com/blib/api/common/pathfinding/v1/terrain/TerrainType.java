package com.blib.api.common.pathfinding.v1.terrain;

/**
 * Classifies a block position for pathfinding purposes.
 */
public enum TerrainType {

    /**
     * A passable feet position where the entity can stand. The block below is solid and the feet block is open.
     */
    GROUND,

    /**
     * A water volume the entity can swim through. Water nodes do not require ground support.
     */
    WATER,

    /**
     * A position where the entity clings to a wall or hangs from a ceiling instead of standing. Only planned for a mob
     * whose evaluator has a {@link com.blib.api.common.pathfinding.v1.evaluator.PathSurfaceConfig}, and only on the
     * climbing pass of a search. The body stays an upright box; which face it holds is decided by the movement code
     * from the surrounding blocks, not stored here.
     */
    SURFACE
}
