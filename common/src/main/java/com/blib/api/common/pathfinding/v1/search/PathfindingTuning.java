package com.blib.api.common.pathfinding.v1.search;

/**
 * Runtime tuning values for pathfinding behavior that are not part of the terrain evaluator or A* search config.
 *
 * @param corridorDistanceThreshold minimum Manhattan distance before section-corridor planning is used
 * @param sectionSearchNodeBudget   maximum section-level nodes evaluated while finding a corridor
 * @param corridorBufferRadius      number of sections to buffer around each section in the corridor path
 * @param asyncChunkMargin          chunk margin preloaded around async path searches
 * @param minImprovement            minimum A* cost improvement required before replacing a node's parent
 * @param maxPreloadChunks          hard ceiling on chunks preloaded for one search; beyond it the search fails
 */
public record PathfindingTuning(
    int corridorDistanceThreshold,
    int sectionSearchNodeBudget,
    int corridorBufferRadius,
    int asyncChunkMargin,
    float minImprovement,

    /**
     * Hard ceiling on the chunk box {@code findPathAsync} preloads, which grows with the square of the distance between
     * start and target.
     * <p>
     * A search over the ceiling returns no path rather than a partial one: a partial path toward a target thousands of
     * blocks away just walks the actor in one direction forever, and every caller already handles no path.
     * </p>
     */
    int maxPreloadChunks,

    /**
     * Fractional discount on edges along the path already being followed, so a chase does not flip between two routes
     * of similar cost each time the target moves. 0 disables it.
     */
    float replanCorridorBias
) {

    public static final int DEFAULT_CORRIDOR_DISTANCE_THRESHOLD = 32;

    public static final int DEFAULT_SECTION_SEARCH_NODE_BUDGET = 128;

    public static final int DEFAULT_CORRIDOR_BUFFER_RADIUS = 1;

    public static final int DEFAULT_ASYNC_CHUNK_MARGIN = 2;

    public static final float DEFAULT_MIN_IMPROVEMENT = 0.01f;

    /** 1024 chunks, a 32x32 box: well past any normal local search, far short of what an unbounded box reaches. */
    public static final int DEFAULT_MAX_PRELOAD_CHUNKS = 1024;

    /** Default for {@link #replanCorridorBias}. Tuned to steady a chase without distorting genuinely better routes. */
    public static final float DEFAULT_REPLAN_CORRIDOR_BIAS = 0.25f;

    /** Above this the discount could drive an edge close to free, which distorts routes rather than steadying them. */
    public static final float MAX_REPLAN_CORRIDOR_BIAS = 0.9f;

    public static final PathfindingTuning DEFAULT = new PathfindingTuning(
        DEFAULT_CORRIDOR_DISTANCE_THRESHOLD,
        DEFAULT_SECTION_SEARCH_NODE_BUDGET,
        DEFAULT_CORRIDOR_BUFFER_RADIUS,
        DEFAULT_ASYNC_CHUNK_MARGIN,
        DEFAULT_MIN_IMPROVEMENT,
        DEFAULT_MAX_PRELOAD_CHUNKS,
        DEFAULT_REPLAN_CORRIDOR_BIAS
    );

    public PathfindingTuning {
        corridorDistanceThreshold = Math.max(0, corridorDistanceThreshold);
        sectionSearchNodeBudget = Math.max(1, sectionSearchNodeBudget);
        corridorBufferRadius = Math.max(0, corridorBufferRadius);
        asyncChunkMargin = Math.max(0, asyncChunkMargin);
        minImprovement = finiteAtLeast(minImprovement, 0.0f, DEFAULT_MIN_IMPROVEMENT);
        maxPreloadChunks = Math.max(1, maxPreloadChunks);
        replanCorridorBias = clamp(replanCorridorBias, 0.0f, MAX_REPLAN_CORRIDOR_BIAS, DEFAULT_REPLAN_CORRIDOR_BIAS);
    }

    /**
     * Six-argument constructor kept for callers written before {@code replanCorridorBias} existed; they get the default
     * bias.
     */
    public PathfindingTuning(
        int corridorDistanceThreshold,
        int sectionSearchNodeBudget,
        int corridorBufferRadius,
        int asyncChunkMargin,
        float minImprovement,
        int maxPreloadChunks
    ) {
        this(
            corridorDistanceThreshold,
            sectionSearchNodeBudget,
            corridorBufferRadius,
            asyncChunkMargin,
            minImprovement,
            maxPreloadChunks,
            DEFAULT_REPLAN_CORRIDOR_BIAS
        );
    }

    private static float clamp(float value, float minimum, float maximum, float fallback) {
        if (!Float.isFinite(value)) {
            return fallback;
        }

        return Math.min(maximum, Math.max(minimum, value));
    }

    private static float finiteAtLeast(float value, float minimum, float fallback) {
        if (!Float.isFinite(value)) {
            return fallback;
        }

        return Math.max(minimum, value);
    }
}
