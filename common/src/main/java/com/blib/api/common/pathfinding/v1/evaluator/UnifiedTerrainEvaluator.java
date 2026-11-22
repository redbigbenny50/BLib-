package com.blib.api.common.pathfinding.v1.evaluator;

import it.unimi.dsi.fastutil.longs.Long2ByteOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2IntOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.phys.AABB;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BooleanSupplier;

import com.blib.api.common.pathfinding.v1.cache.BlockChangeLog;
import com.blib.api.common.pathfinding.v1.cache.TerrainClassificationCache;
import com.blib.api.common.pathfinding.v1.debug.PathEdgeDebugType;
import com.blib.api.common.pathfinding.v1.debug.PathRejectionReason;
import com.blib.api.common.pathfinding.v1.debug.PathSearchDebugRecorder;
import com.blib.api.common.pathfinding.v1.feature.PathfindingFeature;
import com.blib.api.common.pathfinding.v1.feature.PathfindingFeatures;
import com.blib.api.common.pathfinding.v1.feature.PathfindingProfile;
import com.blib.api.common.pathfinding.v1.node.PathBlockBreakPlan;
import com.blib.api.common.pathfinding.v1.node.PathNode;
import com.blib.api.common.pathfinding.v1.node.PathNodePool;
import com.blib.api.common.pathfinding.v1.node.PathPosture;
import com.blib.api.common.pathfinding.v1.terrain.TerrainType;
import com.blib.api.common.tag.v1.BLibBlockTags;

/**
 * Ground and water terrain evaluator. Ground nodes require open feet space and support below. Water nodes require a
 * water volume and collision clearance, but do not require ground support.
 */
public final class UnifiedTerrainEvaluator implements TerrainEvaluator {

    private static final double STEPPED_TRANSITION_SAMPLE_INTERVAL = 0.25;

    private static final double DROP_ENTRY_APPROACH_SAMPLE_INTERVAL = 0.25;

    private static final double COLLISION_EPSILON = 1.0E-7;

    private static final byte CACHE_FALSE = 1;

    private static final byte CACHE_TRUE = 2;

    private static final int[][] CARDINAL_OFFSETS = {
        { -1, 0 },
        { 1, 0 },
        { 0, -1 },
        { 0, 1 }
    };

    private static final int[][] DIAGONAL_OFFSETS = {
        { -1, -1 },
        { -1, 1 },
        { 1, -1 },
        { 1, 1 }
    };

    private static final int REVERSE_NEIGHBOR_SCRATCH_SIZE = 256;

    private static final int STEP_DOWN_SCAN_NO_LANDING = 0;

    private static final int STEP_DOWN_SCAN_LANDING = 1;

    private static final int STEP_DOWN_SCAN_BLOCKED = 2;

    private final TerrainEvaluatorConfig config;

    private final PathNodePool nodePool;

    private final Map<TerrainType, Float> snapshotCosts;

    private final BlockAccessor blockAccessor;

    private final Long2ByteOpenHashMap feetOpenCache;

    private final Long2ByteOpenHashMap waterBlockCache;

    private final Long2ByteOpenHashMap groundSupportCache;

    private final Long2ByteOpenHashMap supportTopCache;

    private final Long2ByteOpenHashMap fullCollisionBlockCache;

    private final Long2ByteOpenHashMap footprintNodeSupportCache;

    private final Long2ByteOpenHashMap waterFootprintCache;

    private final Long2ByteOpenHashMap dropSupportCache;

    private final Long2ByteOpenHashMap wallProximityCache;

    private final Long2IntOpenHashMap supportTopSearchCache;

    private final Long2LongOpenHashMap stepDownLandingScanCache;

    private final Long2LongOpenHashMap dropOpeningLandingScanCache;

    private final Map<EntityBoxClearanceKey, Boolean> entityBoxClearanceCache;

    private final Map<FootprintScanKey, Boolean> steppedFootprintSupportCache;

    private final Map<FootprintScanKey, Boolean> anySteppedFootprintSupportCache;

    /** Nov 9 - surface climbing: per cell, whether the body fits there and what it can grip (SURFACE_* bits). */
    private final Long2ByteOpenHashMap surfaceCellCache;

    private final PathNode[] reverseNeighborScratch;

    private @Nullable PathSearchDebugRecorder debugRecorder;

    private PathfindingFeatures features = PathfindingProfile.LEGACY_PERMISSIVE.features();

    private @Nullable LevelReader currentLevel;

    /*
     * ⭐ Oct 6 - CACHES THAT SURVIVE BETWEEN SEARCHES. /blib perf: neighbour generation was 87.5% of all search time at
     * 15-24 us per node, and the reason is that every lookup cache below was cleared at the start of EVERY search - a
     * mob chasing something re-classified the same corridor from scratch each time it re-searched. They are now kept
     * while all of this holds, and cleared otherwise: - same live level as the last search (background searches read a
     * chunk snapshot, so they always start clean and leave nothing to reuse); - the same feature set and terrain costs
     * (checked once per search, after the finder has applied both); - no block changed inside the area the caches cover
     * since the last search ({@link BlockChangeLog}); - the caches are less than {@value #MAX_REUSE_AGE_TICKS} ticks
     * old and under {@value #MAX_RETAINED_ENTRIES} entries, and the area they cover is no wider than {@value
     * #MAX_RETAINED_SPAN} blocks; - /gamerule blibPathCacheReuse is on. Anything uncertain clears them - exactly the
     * old behaviour - so the worst case is the old cost, never a wrong path.
     */
    /*
     * ⚠⚠ FOR THE PLANNED WALL AND CEILING CRAWL (blib_surface_crawl_design) - three rules this reuse depends on: 1.
     * Every new lookup cache must be cleared in clearSearchCaches() AND counted in cachedEntryCount(). A cache missing
     * from the first survives a block change and routes through a wall that is no longer there. 2. A cache whose answer
     * depends on posture or surface (floor / wall / ceiling) must carry it in its KEY, as entityBoxClearanceCache
     * carries the body height. Position alone is not enough once one cell can be stood on, clung to from the side, or
     * hung from. 3. Anything a crawl node reads further than the margin in canKeepCaches (8 + footprint + drop
     * sideways, 16 + step up, 16 + fall down from the cells the search worked at) must widen that margin.
     * breakCandidateMemo is keyed by position only because only STANDING ground nodes break blocks today; a crawling
     * break would need the posture in that key too.
     */
    private static final long MAX_REUSE_AGE_TICKS = 600L;

    /*
     * Memory: a single search already left its caches full until the next one began (clear() ran at the START of a
     * search), so keeping them is not new memory - letting them pile up across searches would be. These caps keep the
     * retained size in the range one search used to leave behind; past them the next search starts clean.
     */
    private static final int MAX_RETAINED_ENTRIES = 60_000;

    private static final int MAX_RETAINED_OBJECT_ENTRIES = 6_000;

    private static final int MAX_RETAINED_SPAN = 384;

    private @Nullable net.minecraft.world.level.Level retainedLevel;

    private long retainedSequence;

    private long cachesBornAt;

    private long retainedFeatureMask = Long.MIN_VALUE;

    private @Nullable Map<TerrainType, Float> retainedCosts;

    private boolean cacheValidityChecked = true;

    private boolean cachesClearedThisSearch;

    private boolean boundsEmpty = true;

    private int boundsMinX;

    private int boundsMinY;

    private int boundsMinZ;

    private int boundsMaxX;

    private int boundsMaxY;

    private int boundsMaxZ;

    /*
     * Oct 6 - the block-break decision for one cell, kept for the rest of THIS search only (cleared at every prepare).
     * A wall cell is reached from up to four sides; each used to re-run the whole break check, policy included.
     */
    private final it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<Object> breakCandidateMemo =
        new it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap<>();

    private static final Object NO_BREAK_CANDIDATE = new Object();

    public UnifiedTerrainEvaluator(TerrainEvaluatorConfig config) {
        this(config, null);
    }

    public UnifiedTerrainEvaluator(TerrainEvaluatorConfig config, @Nullable TerrainClassificationCache classificationCache) {
        this.config = config;
        this.nodePool = new PathNodePool();
        this.snapshotCosts = new EnumMap<>(TerrainType.class);
        this.blockAccessor = new BlockAccessor();
        this.blockAccessor.setLavaSwimmable(config.getAquaticConfig().swimsInLava());
        this.feetOpenCache = new Long2ByteOpenHashMap();
        this.waterBlockCache = new Long2ByteOpenHashMap();
        this.groundSupportCache = new Long2ByteOpenHashMap();
        this.supportTopCache = new Long2ByteOpenHashMap();
        this.fullCollisionBlockCache = new Long2ByteOpenHashMap();
        this.footprintNodeSupportCache = new Long2ByteOpenHashMap();
        this.waterFootprintCache = new Long2ByteOpenHashMap();
        this.dropSupportCache = new Long2ByteOpenHashMap();
        this.wallProximityCache = new Long2ByteOpenHashMap();
        this.supportTopSearchCache = new Long2IntOpenHashMap();
        this.stepDownLandingScanCache = new Long2LongOpenHashMap();
        this.dropOpeningLandingScanCache = new Long2LongOpenHashMap();
        this.entityBoxClearanceCache = new HashMap<>();
        this.steppedFootprintSupportCache = new HashMap<>();
        this.anySteppedFootprintSupportCache = new HashMap<>();
        this.surfaceCellCache = new Long2ByteOpenHashMap();
        this.reverseNeighborScratch = new PathNode[REVERSE_NEIGHBOR_SCRATCH_SIZE];
    }

    @Override
    public void prepare(LevelReader level) {
        currentLevel = level;
        blockAccessor.prepare(level);

        var live = level instanceof net.minecraft.world.level.Level world && !world.isClientSide() ? world : null;
        var decision = live != null ? cacheDecision(live) : CacheDecision.FIRST;
        var keep = decision == CacheDecision.REUSED || decision == CacheDecision.PATCHED;
        lastDecision = decision;
        reusedThisSearch = keep;
        prepareCommon(keep);

        if (live != null) {
            if (!keep) {
                cachesBornAt = live.getGameTime();
            }

            retainedLevel = live;
            retainedSequence = BlockChangeLog.sequence(live);
        } else {
            retainedLevel = null;
        }

        cacheValidityChecked = false;
        com.blib.internal.common.perf.BLibPerfProfiler.recordPathCacheDecision(decision.ordinal());
    }

    /**
     * Prepares the evaluator for async (off-thread) pathfinding. The chunk map must be pre-populated via
     * {@link #preloadChunk(int, int, ChunkAccess)} before the search starts. Block reads that miss the map return AIR.
     */
    public void prepareAsync() {
        currentLevel = null;
        blockAccessor.prepareAsync();
        prepareCommon(false);
        retainedLevel = null;
        reusedThisSearch = false;
        cacheValidityChecked = true;
    }

    /**
     * Oct 7 - why a search did or did not keep the last search's lookups. Reported by /blib perf in this order (the
     * profiler reads {@code ordinal()}), so a low reuse rate always comes with its reason instead of a guess.
     */
    public enum CacheDecision {
        /** Kept: nothing invalidated them. */
        REUSED,
        /** Nothing to keep: this pathfinder's first search, a different level, or the last search covered nothing. */
        FIRST,
        /** The blibPathCacheReuse rule is off. */
        RULE_OFF,
        /** Older than {@link #MAX_REUSE_AGE_TICKS}. */
        TOO_OLD,
        /** The covered area or the cache sizes outgrew their limits. */
        TOO_BIG,
        /** A block changed inside the covered area since the last search. */
        BLOCK_CHANGED,
        /** Kept at first, then thrown out because this search's features or terrain costs differ. */
        SETTINGS_CHANGED,
        /** Kept, after throwing away only the answers near the blocks that changed (#14). */
        PATCHED
    }

    /** Oct 7 (#14) - more changed sections than this since the last search and the whole cache is rebuilt instead. */
    private static final int MAX_PATCH_SECTIONS = 32;

    /**
     * Oct 7 (#14) - patching checks every cached answer against every changed area; above this many checks a rebuild is
     * cheaper, so the cache is rebuilt instead.
     */
    private static final long MAX_PATCH_WORK = 400_000L;

    /** This search's cache decision, so a later settings mismatch is moved off the right counter. */
    private CacheDecision lastDecision = CacheDecision.FIRST;

    /** True while this search is running on caches kept from the previous one (settings not yet checked). */
    private boolean reusedThisSearch;

    /** Oct 6 - may the lookup caches from the last search be used again? See the field notes above. */
    private CacheDecision cacheDecision(net.minecraft.world.level.Level live) {
        if (live != retainedLevel || boundsEmpty) {
            return CacheDecision.FIRST;
        }

        if (!live.getGameRules().getBoolean(com.blib.mod.common.registry.init.BLibGameRules.PATH_CACHE_REUSE)) {
            return CacheDecision.RULE_OFF;
        }

        var age = live.getGameTime() - cachesBornAt;

        if (age < 0L || age > MAX_REUSE_AGE_TICKS) {
            return CacheDecision.TOO_OLD;
        }

        if (
            boundsMaxX - boundsMinX > MAX_RETAINED_SPAN
                || boundsMaxZ - boundsMinZ > MAX_RETAINED_SPAN
                || boundsMaxY - boundsMinY > MAX_RETAINED_SPAN
        ) {
            return CacheDecision.TOO_BIG;
        }

        if (
            cachedEntryCount() > MAX_RETAINED_ENTRIES
                || entityBoxClearanceCache.size() > MAX_RETAINED_OBJECT_ENTRIES
                || steppedFootprintSupportCache.size() > MAX_RETAINED_OBJECT_ENTRIES
                || anySteppedFootprintSupportCache.size() > MAX_RETAINED_OBJECT_ENTRIES
        ) {
            return CacheDecision.TOO_BIG;
        }

        // The caches hold answers about cells AROUND the nodes, not just at them: footprint, body height, step and
        // drop scans, target projection. The margin covers all of it with room to spare.
        var horizontal = 8 + footprintCellWidth() + dropOpeningHorizontalDistance();
        var up = 16 + config.getMaxStepHeight();
        var down = 16 + config.getMaxFallDistance();

        var changed = BlockChangeLog.changedSectionsSince(
            live,
            retainedSequence,
            boundsMinX - horizontal,
            boundsMinY - down,
            boundsMinZ - horizontal,
            boundsMaxX + horizontal,
            boundsMaxY + up,
            boundsMaxZ + horizontal
        );

        if (changed == null) {
            return CacheDecision.BLOCK_CHANGED;
        }

        if (changed.length == 0) {
            return CacheDecision.REUSED;
        }

        // Oct 7 (#14): in a living hive something nearby changes between almost every search (acid eating blocks,
        // drones building), and 59% of searches threw the whole cache away for it. Throw away only the answers that
        // could depend on a changed block - the same margins as the check above, applied around each changed section -
        // and keep the rest. Too many changes, or too much checking, and it rebuilds as before.
        if (changed.length > MAX_PATCH_SECTIONS || cachedEntryCount() * changed.length > MAX_PATCH_WORK) {
            return CacheDecision.BLOCK_CHANGED;
        }

        evictNear(changed, horizontal, up, down);

        return CacheDecision.PATCHED;
    }

    /**
     * Oct 7 (#14) - removes every cached answer that might read a block inside one of the changed sections.
     * <p>
     * An answer at cell P reads blocks up to {@code horizontal} away sideways, {@code up} above and {@code down} below.
     * So a change at C can affect P when P.x is within {@code horizontal} of C.x, and P.y lies between C.y - up and C.y
     * + down. Applied to the whole changed section, that gives one block box per section; any answer inside any box
     * goes.
     */
    private void evictNear(long[] changedSections, int horizontal, int up, int down) {
        var boxes = new int[changedSections.length * 6];

        for (var i = 0; i < changedSections.length; i++) {
            var section = changedSections[i];
            var minX = net.minecraft.core.SectionPos.x(section) << 4;
            var minY = net.minecraft.core.SectionPos.y(section) << 4;
            var minZ = net.minecraft.core.SectionPos.z(section) << 4;
            var o = i * 6;
            boxes[o] = minX - horizontal;
            boxes[o + 1] = minY - up;
            boxes[o + 2] = minZ - horizontal;
            boxes[o + 3] = minX + 15 + horizontal;
            boxes[o + 4] = minY + 15 + down;
            boxes[o + 5] = minZ + 15 + horizontal;
        }

        evictKeys(feetOpenCache.keySet(), boxes);
        evictKeys(waterBlockCache.keySet(), boxes);
        evictKeys(groundSupportCache.keySet(), boxes);
        evictKeys(supportTopCache.keySet(), boxes);
        evictKeys(fullCollisionBlockCache.keySet(), boxes);
        evictKeys(footprintNodeSupportCache.keySet(), boxes);
        evictKeys(waterFootprintCache.keySet(), boxes);
        evictKeys(dropSupportCache.keySet(), boxes);
        evictKeys(wallProximityCache.keySet(), boxes);
        evictKeys(supportTopSearchCache.keySet(), boxes);
        evictKeys(stepDownLandingScanCache.keySet(), boxes);
        evictKeys(dropOpeningLandingScanCache.keySet(), boxes);
        evictKeys(surfaceCellCache.keySet(), boxes);
        entityBoxClearanceCache.keySet()
            .removeIf(
                key -> insideAny(
                    boxes,
                    net.minecraft.util.Mth.floor(Double.longBitsToDouble(key.centerX())),
                    net.minecraft.util.Mth.floor(Double.longBitsToDouble(key.feetY())),
                    net.minecraft.util.Mth.floor(Double.longBitsToDouble(key.centerZ()))
                )
            );
        steppedFootprintSupportCache.keySet().removeIf(key -> footprintKeyInside(boxes, key));
        anySteppedFootprintSupportCache.keySet().removeIf(key -> footprintKeyInside(boxes, key));
    }

    private static boolean footprintKeyInside(int[] boxes, FootprintScanKey key) {
        return insideAny(
            boxes,
            net.minecraft.util.Mth.floor(Double.longBitsToDouble(key.centerX())),
            net.minecraft.util.Mth.floor(Double.longBitsToDouble(key.feetY())),
            net.minecraft.util.Mth.floor(Double.longBitsToDouble(key.centerZ()))
        );
    }

    /** Keys are BlockPos.asLong cells (packBlockKey); removes those inside any box. */
    private static void evictKeys(it.unimi.dsi.fastutil.longs.LongSet keys, int[] boxes) {
        var iterator = keys.iterator();

        while (iterator.hasNext()) {
            var key = iterator.nextLong();

            if (insideAny(boxes, BlockPos.getX(key), BlockPos.getY(key), BlockPos.getZ(key))) {
                iterator.remove();
            }
        }
    }

    private static boolean insideAny(int[] boxes, int x, int y, int z) {
        for (var o = 0; o < boxes.length; o += 6) {
            if (
                x >= boxes[o]
                    && y >= boxes[o + 1]
                    && z >= boxes[o + 2]
                    && x <= boxes[o + 3]
                    && y <= boxes[o + 4]
                    && z <= boxes[o + 5]
            ) {
                return true;
            }
        }

        return false;
    }

    private long cachedEntryCount() {
        return (long) feetOpenCache.size()
            + waterBlockCache.size()
            + groundSupportCache.size()
            + supportTopCache.size()
            + fullCollisionBlockCache.size()
            + footprintNodeSupportCache.size()
            + waterFootprintCache.size()
            + dropSupportCache.size()
            + wallProximityCache.size()
            + supportTopSearchCache.size()
            + stepDownLandingScanCache.size()
            + dropOpeningLandingScanCache.size()
            + surfaceCellCache.size()
            + entityBoxClearanceCache.size()
            + steppedFootprintSupportCache.size()
            + anySteppedFootprintSupportCache.size();
    }

    /**
     * Oct 6 - once per search, after the finder has applied this search's features and excluded terrains: caches built
     * under a different feature set or different terrain costs are thrown away here.
     */
    private void ensureCachesMatchThisSearch() {
        if (cacheValidityChecked) {
            return;
        }

        cacheValidityChecked = true;
        var mask = features.toMask();

        if (mask != retainedFeatureMask || retainedCosts == null || !retainedCosts.equals(snapshotCosts)) {
            if (!cachesClearedThisSearch) {
                clearSearchCaches();
                resetBounds();
            }

            if (reusedThisSearch) {
                com.blib.internal.common.perf.BLibPerfProfiler.recordPathCacheSettingsMismatch(lastDecision.ordinal());
                reusedThisSearch = false;
            }

            // Fresh caches from here: their age counts from now, not from when the thrown-out set was born.
            if (retainedLevel != null) {
                cachesBornAt = retainedLevel.getGameTime();
            }

            retainedFeatureMask = mask;
            retainedCosts = new EnumMap<>(TerrainType.class);
            retainedCosts.putAll(snapshotCosts);
        }
    }

    private void resetBounds() {
        boundsEmpty = true;
    }

    /** Grows the area the caches cover to include one cell the search is working at. */
    private void noteBounds(int x, int y, int z) {
        if (boundsEmpty) {
            boundsMinX = boundsMaxX = x;
            boundsMinY = boundsMaxY = y;
            boundsMinZ = boundsMaxZ = z;
            boundsEmpty = false;
            return;
        }

        if (x < boundsMinX) {
            boundsMinX = x;
        } else if (x > boundsMaxX) {
            boundsMaxX = x;
        }

        if (y < boundsMinY) {
            boundsMinY = y;
        } else if (y > boundsMaxY) {
            boundsMaxY = y;
        }

        if (z < boundsMinZ) {
            boundsMinZ = z;
        } else if (z > boundsMaxZ) {
            boundsMaxZ = z;
        }
    }

    /**
     * Excludes terrain types from the current search. Excluded terrains are removed from the cost snapshot, making them
     * impassable. Call after {@link #prepare(LevelReader)} or {@link #prepareAsync()}.
     */
    /** Nov 10 - cells to leave out of the next search (sorted BlockPos.asLong keys), or null; see setAvoidedCells. */
    private volatile long @Nullable [] avoidedCells;

    /**
     * Nov 10 - cells this mob tried to move into and could not, left out of its searches for a while. Lesson from the
     * yautja's climb, which shimmies round a block that stops it instead of pushing into it: the plan here can be right
     * about the world and still wrong about one spot (an odd block shape, a mob in the way, a box a hair too wide), and
     * a re-plan from the same spot finds the same route into the same block. Leaving that one cell out makes the next
     * route go round it. Set from the server thread before a search, read by that search; never changed while one runs.
     *
     * @param cells the cells to avoid, as {@code BlockPos.asLong} keys sorted ascending, or null for none
     */
    public void setAvoidedCells(long @Nullable [] cells) {
        this.avoidedCells = cells;
    }

    public void excludeTerrains(Set<TerrainType> terrains) {
        for (var terrain : terrains) {
            snapshotCosts.remove(terrain);
        }
    }

    /**
     * Pre-loads a chunk into the evaluator's chunk map for async search. Call from the main thread before dispatching.
     */
    public void preloadChunk(int chunkX, int chunkZ, ChunkAccess chunk) {
        blockAccessor.preloadChunk(chunkX, chunkZ, chunk);
    }

    public void setDebugRecorder(@Nullable PathSearchDebugRecorder debugRecorder) {
        this.debugRecorder = debugRecorder;
    }

    public void setFeatures(PathfindingFeatures features) {
        this.features = features;
    }

    private void prepareCommon(boolean keepCaches) {
        nodePool.reset();
        snapshotCosts.clear();
        breakCandidateMemo.clear();
        cachesClearedThisSearch = !keepCaches;

        if (!keepCaches) {
            clearSearchCaches();
            resetBounds();
        }

        for (var terrainType : config.getSupportedTerrains()) {
            snapshotCosts.put(terrainType, config.getCost(terrainType));
        }
    }

    private void clearSearchCaches() {
        feetOpenCache.clear();
        waterBlockCache.clear();
        groundSupportCache.clear();
        supportTopCache.clear();
        fullCollisionBlockCache.clear();
        footprintNodeSupportCache.clear();
        waterFootprintCache.clear();
        dropSupportCache.clear();
        wallProximityCache.clear();
        supportTopSearchCache.clear();
        stepDownLandingScanCache.clear();
        dropOpeningLandingScanCache.clear();
        surfaceCellCache.clear();
        entityBoxClearanceCache.clear();
        steppedFootprintSupportCache.clear();
        anySteppedFootprintSupportCache.clear();
    }

    @Override
    public PathNode getStartNode(BlockPos entityPos) {
        ensureCachesMatchThisSearch();
        noteBounds(entityPos.getX(), entityPos.getY(), entityPos.getZ());
        return getOrCreateStartNode(entityPos);
    }

    @Override
    public PathNode getGoalNode(BlockPos targetPos) {
        ensureCachesMatchThisSearch();
        noteBounds(targetPos.getX(), targetPos.getY(), targetPos.getZ());
        var surfaceGoal = resolveSurfaceGoal(targetPos);
        return surfaceGoal != null ? surfaceGoal : getOrCreateResolvedNode(targetPos, 0);
    }

    @Override
    public PathNode getGoalNode(BlockPos startPos, BlockPos targetPos) {
        ensureCachesMatchThisSearch();
        noteBounds(targetPos.getX(), targetPos.getY(), targetPos.getZ());
        var maxStepDown = targetPos.getY() < startPos.getY() ? config.getMaxFallDistance() : 0;
        var surfaceGoal = resolveSurfaceGoal(targetPos);

        return surfaceGoal != null ? surfaceGoal : getOrCreateResolvedNode(targetPos, maxStepDown);
    }

    @Override
    public int getNeighbors(PathNode node, PathNode[] neighbors) {
        return getNeighbors(node, null, neighbors);
    }

    @Override
    public int getNeighbors(PathNode node, @Nullable PathNode previous, PathNode[] neighbors) {
        ensureCachesMatchThisSearch();
        noteBounds(node.getX(), node.getY(), node.getZ());

        var count = 0;

        if (node.getTerrainType() == TerrainType.GROUND && snapshotCosts.containsKey(TerrainType.GROUND)) {
            count = getGroundNeighbors(node, previous, neighbors);
        } else if (node.getTerrainType() == TerrainType.WATER && usesWaterPathfinding()) {
            count = getWaterNeighbors(node, previous, neighbors);
        } else if (node.getTerrainType() == TerrainType.SURFACE && surfacePass) {
            count = getSurfaceNeighbors(node, previous, neighbors);
        }

        if (twoWayMovesOnly) {
            count = keepTwoWayMoves(node, neighbors, count);
        }

        return config.getAquaticConfig().leashed() ? applyLandLeash(node, neighbors, count) : count;
    }

    /**
     * Nov 12 - set while a search runs BACK from a target toward the mob (BLibPathFinder.searchBackFromTarget): only
     * moves that can also be made the other way round are offered - a step, a climb, over an edge onto the face below
     * it - and never a drop, a leap, a hop over a wall, a mantle or a dug block. Whatever such a search finds, the mob
     * can follow in the opposite direction; the route it is then given is planned forwards along it, as always.
     */
    private boolean twoWayMovesOnly;

    /** Nov 12 - set while a climbing pass must not dig (the look for a way OVER before a route that breaks blocks). */
    private boolean diggingSuppressed;

    /**
     * Restricts the moves offered to those that work in both directions, or lifts that again. Set and cleared by the
     * pathfinder around one search, on the thread running it.
     *
     * @param twoWayOnly true to offer two-way moves only
     */
    public void setTwoWayMovesOnly(boolean twoWayOnly) {
        this.twoWayMovesOnly = twoWayOnly;
    }

    /**
     * Stops the next searches planning to break blocks, or allows it again. Set and cleared by the pathfinder around
     * one search, on the thread running it.
     *
     * @param suppressed true to plan without digging
     */
    public void setDiggingSuppressed(boolean suppressed) {
        this.diggingSuppressed = suppressed;
    }

    /** Keeps the neighbours one step away (a block across, a block up or down) that break nothing. */
    private int keepTwoWayMoves(PathNode node, PathNode[] neighbors, int count) {
        var kept = 0;

        for (var i = 0; i < count; i++) {
            var neighbor = neighbors[i];

            // Through a railing (surfaceThroughRailing / groundThroughRailing): two blocks straight across, level,
            // between a hold and a floor. The only move of that shape offered while this is set - the hop over a
            // wall and the mantle, which have it too, are switched off - and it works both ways.
            var throughRailing = neighbor.getY() == node.getY()
                && (node.getTerrainType() == TerrainType.SURFACE) != (neighbor.getTerrainType() == TerrainType.SURFACE)
                && Math.abs(neighbor.getX() - node.getX()) + Math.abs(neighbor.getZ() - node.getZ()) == 2
                && (neighbor.getX() == node.getX() || neighbor.getZ() == node.getZ())
                && neighbor.getPendingBlockBreakPlan().isEmpty();

            if (
                !throughRailing
                    && (Math.abs(neighbor.getX() - node.getX()) > 1
                        || Math.abs(neighbor.getY() - node.getY()) > 1
                        || Math.abs(neighbor.getZ() - node.getZ()) > 1
                        || !neighbor.getPendingBlockBreakPlan().isEmpty())
            ) {
                continue;
            }

            neighbors[kept++] = neighbor;
        }

        return kept;
    }

    // ---------------------------------------------------------------- aquatic (Nov 10)

    /**
     * Extra cost per block a swimming node sits shallower than the preferred depth. [stated] aquamorphs "prefer to be 2
     * blocks under the surface": a route along the surface still exists, it is just dearer than one below it.
     */
    private static final float AQUATIC_DEPTH_COST = 0.6f;

    /** Extra cost per block a swimming node sits above or below the preferred level (the hive's), capped. */
    private static final float AQUATIC_LEVEL_COST = 0.08f;

    private static final int AQUATIC_LEVEL_COST_CAP = 12;

    /** The furthest straight swim the direct-swim shortcut tries, in blocks. */
    private static final double DIRECT_SWIM_MAX_DISTANCE = 64.0;

    /** Sample spacing along a direct swim, in blocks. */
    private static final double DIRECT_SWIM_STEP = 0.5;

    /** The level an aquatic mob prefers to swim at (its hive's), or {@link Integer#MIN_VALUE} for none. */
    private int preferredSwimLevel = Integer.MIN_VALUE;

    /**
     * Nov 10 - sets the level an aquatic mob prefers to swim at - [stated] "at the level of their hive when [they] have
     * one". A soft preference: routes away from it cost a little more per block, never forbidden.
     *
     * @param y the preferred feet Y, or {@link Integer#MIN_VALUE} for none
     */
    public void setPreferredSwimLevel(int y) {
        this.preferredSwimLevel = y;
    }

    /**
     * [stated] the aquamorph "can follow prey onto land ... but it will only go so far before turning back around".
     * Every step on land (ground, a wall) carries the count of land blocks since the route left the fluid; one past
     * {@link PathAquaticConfig#maxLandDistance} is never offered. A target further inland is simply not reached: the
     * search returns its closest approach, the shore.
     */
    private int applyLandLeash(PathNode node, PathNode[] neighbors, int count) {
        var max = config.getAquaticConfig().maxLandDistance();
        var from = node.getTerrainType() == TerrainType.WATER ? 0 : node.getLandRun();
        var kept = 0;

        for (var i = 0; i < count; i++) {
            var neighbor = neighbors[i];

            if (neighbor.getTerrainType() == TerrainType.WATER) {
                neighbor.setPendingLandRun(0);
                neighbors[kept++] = neighbor;
                continue;
            }

            var run = from + 1;

            if (run > max) {
                continue;
            }

            neighbor.setPendingLandRun(run);
            neighbors[kept++] = neighbor;
        }

        return kept;
    }

    /** The depth and level preferences, as a cost on a swimming node. 0 unless the mob is aquatic. */
    private float aquaticSwimMalus(int x, int y, int z) {
        var aquatic = config.getAquaticConfig();

        if (aquatic.mode() != PathAquaticConfig.Mode.AQUATIC) {
            return 0.0f;
        }

        var malus = 0.0f;
        var preferred = aquatic.preferredDepth();

        if (preferred > 0) {
            var head = y + (int) Math.ceil(entityHeight(waterPosture()));
            var depth = 0;

            while (depth < preferred && isWaterAt(x, head + depth, z)) {
                depth++;
            }

            malus += AQUATIC_DEPTH_COST * (preferred - depth);
        }

        if (preferredSwimLevel != Integer.MIN_VALUE) {
            malus += AQUATIC_LEVEL_COST * Math.min(Math.abs(y - preferredSwimLevel), AQUATIC_LEVEL_COST_CAP);
        }

        return malus;
    }

    /**
     * Nov 10 - THE DIRECT-SWIM SHORTCUT. Open water is a huge 3D volume to search node by node. When start and target
     * are both in the swim fluid and the straight line between them stays in it with room for the body all the way, the
     * route is just that line: two waypoints, no search. Only for full swimmers (aquatic and amphibious). {@return the
     * two-node route, or null when the straight line does not work}
     *
     * @param start  the start cell
     * @param target the target cell
     */
    public @Nullable java.util.List<PathNode> tryDirectSwim(BlockPos start, BlockPos target) {
        if (!config.getAquaticConfig().fullSwim() || !usesWaterPathfinding()) {
            return null;
        }

        ensureCachesMatchThisSearch();

        var dx = (double) (target.getX() - start.getX());
        var dy = (double) (target.getY() - start.getY());
        var dz = (double) (target.getZ() - start.getZ());
        var length = Math.sqrt(dx * dx + dy * dy + dz * dz);

        if (length > DIRECT_SWIM_MAX_DISTANCE) {
            return null;
        }

        var startNode = tryCreateWaterNode(start.getX(), start.getY(), start.getZ());
        var goalNode = tryCreateWaterNode(target.getX(), target.getY(), target.getZ());

        if (startNode == null || goalNode == null) {
            return null;
        }

        var steps = (int) Math.ceil(length / DIRECT_SWIM_STEP);

        for (var i = 1; i < steps; i++) {
            var t = (double) i / steps;
            var x = (int) Math.floor(start.getX() + 0.5 + dx * t);
            var y = (int) Math.floor(start.getY() + dy * t);
            var z = (int) Math.floor(start.getZ() + 0.5 + dz * t);

            if (!hasWaterFootprint(x, y, z) || !hasWaterNodeClearance(x, y, z)) {
                return null;
            }
        }

        startNode.commitPendingTraversal();
        goalNode.commitPendingTraversal();
        goalNode.setParent(startNode);

        return java.util.List.of(startNode, goalNode);
    }

    @Override
    public boolean supportsBidirectionalSearch() {
        // ⚠ Leaps are forward-only moves (they need the step BEFORE the take-off to tell a run-up from a standstill),
        // so a leaper searches one way, exactly as a block breaker already does.
        // Nov 9 - and so does a climbing pass: surface moves are forward-only too (no predecessor rules for them).
        // Nov 10 - and so does an aquatic mob: the land leash counts land steps forward from the water.
        return !usesGroundBlockBreaking()
            && !config.getLeapConfig().enabled()
            && !surfacePass
            && !config.getAquaticConfig().leashed();
    }

    @Override
    public int getPredecessors(PathNode node, PathNode[] predecessors) {
        return getPredecessors(node, null, predecessors);
    }

    @Override
    public int getPredecessors(PathNode node, @Nullable PathNode previous, PathNode[] predecessors) {
        ensureCachesMatchThisSearch();
        noteBounds(node.getX(), node.getY(), node.getZ());

        var count = appendHorizontalPredecessorCandidates(node, previous, predecessors, 0, CARDINAL_OFFSETS);

        if (features.diagonalMovement()) {
            count = appendHorizontalPredecessorCandidates(node, previous, predecessors, count, DIAGONAL_OFFSETS);
        }

        if (usesWaterVerticalSwim()) {
            count = appendWaterVerticalPredecessorCandidates(node, previous, predecessors, count);
        }

        count = appendClimbVerticalPredecessorCandidates(node, previous, predecessors, count);

        if (features.dropDownOpenings()) {
            count = appendDropOpeningPredecessorCandidates(node, previous, predecessors, count);
        }

        return count;
    }

    private int getGroundNeighbors(PathNode node, @Nullable PathNode previous, PathNode[] neighbors) {
        var count = appendGroundNeighbors(node, previous, neighbors, 0, CARDINAL_OFFSETS);

        if (features.diagonalMovement()) {
            count = appendGroundNeighbors(node, previous, neighbors, count, DIAGONAL_OFFSETS);
        }

        count = appendClimbVerticalNeighbors(node, previous, neighbors, count);

        if (features.dropDownOpenings()) {
            count = appendDropOpeningNeighbors(node, previous, neighbors, count);
        }

        if (config.getLeapConfig().enabled() && node.getPosture() == PathPosture.STANDING) {
            count = appendLeapNeighbors(node, previous, neighbors, count);
        }

        if (surfacePass && node.getPosture() == PathPosture.STANDING) {
            count = appendGroundToSurfaceNeighbors(node, previous, neighbors, count);
        }

        return count;
    }

    // ---------------------------------------------------------------- leaps (Oct 18)

    /**
     * Extra cost of a leap on top of its distance, so a walking route is always preferred when one exists and a leap is
     * taken only to cross a gap that cannot be walked round cheaply.
     */
    private static final float LEAP_COST_MALUS = 3.0f;

    /** Per block of distance, on top of the base distance cost: a long leap is a bigger commitment than a short one. */
    private static final float LEAP_COST_PER_BLOCK = 0.5f;

    private int appendLeapNeighbors(PathNode node, @Nullable PathNode previous, PathNode[] neighbors, int count) {
        for (var offset : CARDINAL_OFFSETS) {
            count = appendNeighbor(neighbors, count, previous, findLeapNeighbor(node, previous, offset[0], offset[1]));
        }

        return count;
    }

    /** How far BELOW the take-off a leap may land, at most. Deeper than this it is a drop into a pit, not a leap. */
    private static final int LEAP_MAX_DROP = 3;

    /**
     * The landing of a leap straight across a gap from {@code from}, or null.
     * <p>
     * A gap is a run of columns with nowhere to stand within a step of the take-off height - so the first column ahead
     * being walkable (level, a step up or a step down) means this is not a gap at all, and ordinary moves handle it.
     * <p>
     * ⚠⚠ TWO PASSES, LEDGE FIRST. Searching each column top-down as far as the mob may fall finds the PIT FLOOR under a
     * gap, so the "leap" landed at the bottom of the pit and never looked at the ledge across it. Pass one lands only
     * within a step of the take-off height (the ledge across); only when nothing in range qualifies does pass two allow
     * a landing up to {@link #LEAP_MAX_DROP} lower. In each pass, a column whose ground lies below the band is gap.
     * <p>
     * Every column from take-off to landing must leave the body clear one block above the higher of the two - the arc
     * of the jump - so a leap never goes through a wall or under a low ceiling. A straight run-up (the step before the
     * take-off lies directly behind it) allows the running distance; otherwise the standing distance.
     */
    private @Nullable PathNode findLeapNeighbor(PathNode from, @Nullable PathNode previous, int dx, int dz) {
        var fromY = from.getY();
        var firstX = from.getX() + dx;
        var firstZ = from.getZ() + dz;

        // Not a gap: something walkable right ahead.
        for (var y = fromY - 1; y <= fromY + 1; y++) {
            if (hasNodeSupport(firstX, y, firstZ) && hasNodeClearance(firstX, y, firstZ, PathPosture.STANDING)) {
                return null;
            }
        }

        var leap = config.getLeapConfig();
        var runUp = previous != null
            && previous.getX() == from.getX() - dx
            && previous.getZ() == from.getZ() - dz
            && Math.abs(previous.getY() - fromY) <= 1;
        var maxDistance = (runUp ? leap.runningGap() : leap.standingGap()) + 1;
        var deepest = Math.max(fromY - LEAP_MAX_DROP, fromY - Math.max(1, config.getMaxFallDistance()));

        var ledge = findLeapLanding(from, previous, dx, dz, maxDistance, fromY - 1, fromY + leap.maxRise());

        if (ledge != null || deepest > fromY - 2) {
            return ledge;
        }

        return findLeapLanding(from, previous, dx, dz, maxDistance, deepest, fromY - 2);
    }

    /** One pass of {@link #findLeapNeighbor}: the first column within {@code [lowY, highY]} that can be stood on. */
    private @Nullable PathNode findLeapLanding(
        PathNode from,
        @Nullable PathNode previous,
        int dx,
        int dz,
        int maxDistance,
        int lowY,
        int highY
    ) {
        var fromY = from.getY();

        for (var distance = 2; distance <= maxDistance; distance++) {
            var x = from.getX() + dx * distance;
            var z = from.getZ() + dz * distance;
            PathNode landing = null;
            var landingY = Integer.MIN_VALUE;

            for (var y = highY; y >= lowY; y--) {
                if (hasNodeSupport(x, y, z)) {
                    landing = tryCreateGroundNode(x, y, z, PathPosture.STANDING);
                    landingY = y;
                    break;
                }
            }

            if (landingY == Integer.MIN_VALUE) {
                continue; // nothing to stand on in the band: still gap
            }

            if (landing == null) {
                return null; // ground in the band but no room to stand there: blocked, do not leap past it
            }

            // The arc: every column from take-off to landing clear one block above the higher end.
            var arcFeetY = Math.max(fromY, landingY) + 1;

            for (var step = 0; step <= distance; step++) {
                if (!hasNodeClearance(from.getX() + dx * step, arcFeetY, from.getZ() + dz * step, PathPosture.STANDING)) {
                    return null;
                }
            }

            if (isParentNode(previous, x, landingY, z, TerrainType.GROUND, PathPosture.STANDING)) {
                markFeatureUsed(PathfindingFeature.PARENT_EDGE_PRUNING);
                return null;
            }

            landing.setPendingTraversal(landing.getPendingCostMalus() + LEAP_COST_MALUS + LEAP_COST_PER_BLOCK * distance);
            landing.setPendingLeap(nodeCenterX(from.getX()), fromY, nodeCenterZ(from.getZ()));

            return landing;
        }

        return null;
    }

    // ---------------------------------------------------------------- surface climbing (Nov 9)

    /*
     * Nov 9 - WALLS AND CEILINGS. [stated] "we also want to control it so they aren't climbing on everything for no
     * reason". Surface moves exist only during the CLIMBING PASS of a search (beginSurfacePass), which BLibPathFinder
     * runs only when the mob's navigator allows climbing for this request AND the ordinary search could not reach the
     * target, or reached a target above only by a long detour. The ordinary pass never reads anything below, so a mob
     * without a surface config, and every search that can simply walk, costs exactly what it did before. A SURFACE node
     * is a cell where the upright body box is clear, has nothing to stand on (that would be GROUND), and has a grip
     * within reach beside it (a wall) or, for a ceiling climber, above it (a ceiling). One node per cell, not one per
     * face: which face the body holds is worked out by the movement side from the real blocks every tick, so a node
     * type per face would only multiply the search. A walls-only climber simply never accepts a cell that only a
     * ceiling holds. A grip is ANY block with a collision shape - fences, bars, panes, glass, ice, every facade shape -
     * except liquids, passable doors and blocks in blib:pathfinding/unclimbable. [stated] "they are expert climbers ...
     * a fence or bars shouldnt stop them". The probe works on collision boxes, not whole cells, so a vertical slab or a
     * sideways facade slope (stepped 2-pixel columns) grips by its real surface.
     */

    /**
     * How far beyond the body a grip may be. Just over half a block, so a surface set half a block back - the far half
     * of a vertical slab, a top slab overhead - still counts; the movement side closes that gap by pressing the body to
     * it.
     * <p>
     * 🚨 Nov 11 - 0.55 -> 0.65. [tester] "difficulty even beginning and making the climbing transition onto gates with
     * trapdoors". The climbing body is 0.6 wide in the middle of its block, so its side is 0.2 from the block's edge -
     * and a fence gate, a fence post or an iron bar stands in the MIDDLE of the next block, 0.375 to 0.44 in: 0.575 to
     * 0.64 away. At 0.55 every one of them was a hair out of reach, so a gate or a fence was not a thing that could be
     * climbed at all, and a route up a gatehouse had nowhere to begin. The body's own reach (SurfaceClimbController) is
     * kept above this one, as it must be.
     * </p>
     */
    private static final double SURFACE_GRIP_REACH = 0.65;

    /**
     * How far above its back a body lying flat may hang from: anything in the block over it.
     * <p>
     * Nov 12 - [stated] "make sure they will be able to crawl over obstacles on the ceiling - fences walls blocks light
     * fixtures models", "nothing should impede ceiling movement especially if its only 1-2 blocks tall or less". At the
     * side reach (0.65) one kind of ceiling fitting was a dead end: something THIN fixed up against the ceiling - a
     * closed trapdoor, a flat lamp, a plate a few pixels thick. It hangs too low for a flat body to pass in its own
     * block (a flat body is 0.99 tall, the room left under a 3-pixel plate is 0.81), and its underside was too high to
     * count as a hold from the block below (0.82 up, over a 0.65 reach). A ceiling covered in them had no route across
     * it at all. A full block of reach makes the underside of anything in the block above a hold - and still stops
     * short of an open ceiling two blocks up (1.01), so there is no second row of "holds" in mid-air under every roof.
     * The body's own reach for a ceiling (SurfaceClimbController, 1.2) is already longer.
     * </p>
     */
    private static final double SURFACE_CEILING_REACH = 1.0;

    /** Extra cost for leaving the floor for a wall: a route that climbs must beat a walk by a clear margin. */
    private static final float SURFACE_ATTACH_MALUS = 1.0f;

    /** Extra cost for letting go and dropping from a wall or ceiling to the floor. */
    private static final float SURFACE_LET_GO_MALUS = 0.5f;

    /** Extra cost for a mantle over an overhanging lip (grab, hang, pull, vault): a big, slow move. */
    private static final float SURFACE_MANTLE_MALUS = 3.0f;

    /** The thickest overhanging lip a mantle pulls up over, in blocks. */
    private static final int SURFACE_MANTLE_MAX_LIP_THICKNESS = 3;

    private static final byte SURFACE_COMPUTED = 1;

    private static final byte SURFACE_CLEAR = 2;

    private static final byte SURFACE_WALL = 4;

    private static final byte SURFACE_CEILING = 8;

    /** Nov 9 - the FLAT body (crawl height) fits at this cell. */
    private static final byte SURFACE_FLAT_CLEAR = 16;

    /** Nov 9 - the flat body has a ceiling within reach above it. */
    private static final byte SURFACE_FLAT_CEILING = 32;

    /**
     * 🚨 Nov 13 - the flat body, where the upright one does not fit, has a WALL beside it: the last stretch of a wall
     * under a ceiling, for a body much taller upright than flat.
     * <p>
     * A climber goes from a wall to a ceiling one block at a time, each block a hold. A body two tall and one flat has
     * its last upright hold two under the ceiling and its ceiling hold one under it: next to each other. A predalien -
     * four tall, two flat - has its last upright hold FOUR under the ceiling and its ceiling hold TWO under: between
     * them a block where the upright body does not fit and the flat one, one block short of the ceiling, had nothing
     * that counted as a hold. No route ever joined its walls to its ceilings. In that gap the flat body is still
     * pressed to the wall it came up, and that is a hold. The body already lies flat there by itself
     * (SurfaceClimbController: it lies flat when the hold above has no room for it upright).
     * </p>
     * <p>
     * ⚠ Only for a body at least two blocks taller upright than flat (see computeSurfaceCellBits): for every other
     * climber the gap does not exist and nothing about its holds changes.
     * </p>
     */
    private static final byte SURFACE_FLAT_WALL = 64;

    /** True only while BLibPathFinder runs the climbing pass of a search. */
    private boolean surfacePass;

    /** {@return whether this mob's config lets it climb walls at all} */
    public boolean canClimbSurfaces() {
        return config.getSurfaceConfig().enabled();
    }

    /** {@return this mob's climbing rules} */
    public PathSurfaceConfig getSurfaceConfig() {
        return config.getSurfaceConfig();
    }

    /**
     * Starts the climbing pass of a search: nodes from the ordinary pass are dropped (their costs belong to a different
     * search), every block lookup cache is kept - the blocks have not changed between the two passes.
     */
    public void beginSurfacePass() {
        beginSurfacePass(false);
    }

    /**
     * Starts the climbing pass, optionally with the target itself a hold on a wall or ceiling.
     *
     * @param surfaceGoal true when the mob is going TO a hold (a xeno taking the ceiling above its prey), so the goal
     *                    resolves to the nearest surface cell at the target instead of the floor under it
     */
    public void beginSurfacePass(boolean surfaceGoal) {
        nodePool.reset();
        surfacePass = true;
        surfaceGoalPass = surfaceGoal;
    }

    /** True while the climbing pass is aiming at a hold rather than at the floor. */
    private boolean surfaceGoalPass;

    /** How far up or down from the requested cell a surface goal may be found. */
    private static final int SURFACE_GOAL_SEARCH = 3;

    /** {@return a surface node at or near this cell for a surface goal, or null} */
    private @Nullable PathNode resolveSurfaceGoal(BlockPos targetPos) {
        if (!surfacePass || !surfaceGoalPass) {
            return null;
        }

        for (var i = 0; i <= SURFACE_GOAL_SEARCH * 2; i++) {
            // 0, +1, -1, +2, -2 ... - the nearest hold to the requested cell wins.
            var dy = (i + 1) / 2 * (i % 2 == 1 ? 1 : -1);
            var x = targetPos.getX();
            var y = targetPos.getY() + dy;
            var z = targetPos.getZ();

            if (isSurfaceCell(x, y, z) && !hasNodeSupport(x, y, z)) {
                return getOrCreateSurfaceNode(x, y, z, 0.0f);
            }
        }

        return null;
    }

    /**
     * {@return whether a body anchored at this position is clinging rather than standing}: it fits there, has nothing
     * under it, and has a grip this mob may use. A search starting here must climb - an ordinary search would just have
     * it let go. Call after {@link #prepare} (or {@link #prepareAsync}) for the search it belongs to.
     *
     * @param pos the body's anchor cell
     */
    public boolean startsOnSurface(BlockPos pos) {
        ensureCachesMatchThisSearch();

        return isSurfaceCell(pos.getX(), pos.getY(), pos.getZ()) && !hasNodeSupport(pos.getX(), pos.getY(), pos.getZ());
    }

    /** Ends the climbing pass. Always called, in a finally, by the pathfinder. */
    public void endSurfacePass() {
        // The climbing pass's nodes carry its costs and closed flags; a second search on this preparation (the ordinary
        // fallback for a mob that started on a wall) must not inherit them. A finished path keeps its own node objects.
        nodePool.reset();
        surfacePass = false;
        surfaceGoalPass = false;
    }

    private int getSurfaceNeighbors(PathNode node, @Nullable PathNode previous, PathNode[] neighbors) {
        var count = 0;

        for (var offset : CARDINAL_OFFSETS) {
            count = appendNeighbor(neighbors, count, previous, surfaceStep(node, offset[0], 0, offset[1]));
            count = appendNeighbor(neighbors, count, previous, surfaceCrest(node, offset[0], offset[1]));
        }

        count = appendNeighbor(neighbors, count, previous, surfaceStep(node, 0, 1, 0));
        count = appendNeighbor(neighbors, count, previous, surfaceStep(node, 0, -1, 0));
        var straightDrop = surfaceLetGo(node);
        count = appendNeighbor(neighbors, count, previous, straightDrop);

        // Nov 12 - through a railing it holds at the top of its climb (see the method).
        for (var offset : CARDINAL_OFFSETS) {
            count = appendNeighbor(neighbors, count, previous, surfaceThroughRailing(node, offset[0], offset[1]));
        }

        // Nov 12 - no straight drop from here (a fence under it, a ledge): the air to either side (see the method).
        if (straightDrop == null) {
            count = appendNeighbor(neighbors, count, previous, surfaceLetGoSideways(node, 1, 0));
            count = appendNeighbor(neighbors, count, previous, surfaceLetGoSideways(node, -1, 0));
            count = appendNeighbor(neighbors, count, previous, surfaceLetGoSideways(node, 0, 1));
            count = appendNeighbor(neighbors, count, previous, surfaceLetGoSideways(node, 0, -1));
        }

        var surface = config.getSurfaceConfig();

        // Nov 10 - every climber with a mantle depth, ceiling climbers included: the mantle and the crawl under a lip
        // are both in the graph, and the search takes the shorter. Only from a hold on a WALL, which is where a mantle
        // starts - a body already hanging from a ceiling crawls on along it, and leaving the mantle out there keeps
        // ceiling-heavy searches (corridors, hive tunnels, the ceiling ambush) exactly as cheap as they were.
        if (surface.mantleDepth() > 0 && (surfaceCellBits(node.getX(), node.getY(), node.getZ()) & SURFACE_WALL) != 0) {
            for (var offset : CARDINAL_OFFSETS) {
                count = appendNeighbor(neighbors, count, previous, surfaceMantle(node, previous, offset[0], offset[1]));
            }
        }

        return count;
    }

    /**
     * The floor-to-wall moves, added to a standing ground node's or a water node's neighbours during the climbing pass
     * only: straight up the wall beside it, or sideways off a ledge onto a wall or ceiling (crossing a gap with no
     * floor). From water only the move up counts in practice - the cells beside a swimmer are water, and a body in
     * water is never a surface cell, so nothing climbs underwater.
     */
    private int appendGroundToSurfaceNeighbors(
        PathNode node,
        @Nullable PathNode previous,
        PathNode[] neighbors,
        int count
    ) {
        var x = node.getX();
        var y = node.getY();
        var z = node.getZ();

        // ⚠ hasNodeSupport, NOT tryCreateGroundNode, for "is this walkable anyway": tryCreateGroundNode resets the
        // pending traversal of a node this same expansion may already have handed out with its own cost.
        if (isSurfaceCell(x, y + 1, z) && !hasNodeSupport(x, y + 1, z)) {
            count = appendNeighbor(neighbors, count, previous, getOrCreateSurfaceNode(x, y + 1, z, SURFACE_ATTACH_MALUS));
        }

        for (var offset : CARDINAL_OFFSETS) {
            var nx = x + offset[0];
            var nz = z + offset[1];

            if (
                !isSurfaceCell(nx, y, nz)
                    || hasNodeSupport(nx, y, nz)
                    || !isSurfacePassageClear(x, y, z, offset[0], offset[1], nx, nz)
            ) {
                continue;
            }

            count = appendNeighbor(neighbors, count, previous, getOrCreateSurfaceNode(nx, y, nz, SURFACE_ATTACH_MALUS));
        }

        // Nov 9 - [stated] "xenos can climb down as well as they can climb up". Over the edge and DOWN onto the face
        // below it: the top of a cliff, the lip of a pit or shaft. Without this a climber could only ever start a
        // climb by going up, and a drop deeper than its safe fall had no way down at all. The body steps out over the
        // edge first, so that cell must have room for it.
        for (var offset : CARDINAL_OFFSETS) {
            var nx = x + offset[0];
            var nz = z + offset[1];

            if (
                !isSurfaceCell(nx, y - 1, nz)
                    || hasNodeSupport(nx, y - 1, nz)
                    || !isSurfaceBodyClear(nx, y, nz)
                    || !isSurfacePassageClear(x, y, z, offset[0], offset[1], nx, nz)
            ) {
                continue;
            }

            count = appendNeighbor(neighbors, count, previous, getOrCreateSurfaceNode(nx, y - 1, nz, SURFACE_ATTACH_MALUS));
        }

        // Nov 12 - out through a railing on the edge of this floor, to the hold on its far side (see
        // surfaceThroughRailing).
        for (var offset : CARDINAL_OFFSETS) {
            count = appendNeighbor(neighbors, count, previous, groundThroughRailing(node, offset[0], offset[1]));
        }

        return count;
    }

    /**
     * 🚨 Nov 12 - THROUGH THE RAILING AT THE TOP OF A CLIMB. [stated] "if a fence is at the top of a climb or edge the
     * xenomorph can just pass through its hitbox as if the fence isnt even there. Its implied it crawls over it. It
     * still shouldn't do this in all situations though because it still needs to be able to scale fences for example
     * fence walls etc. Its just if theres a fences at the very top of what its scaling." And, asked about a fence on
     * flat ground with floor on both sides: "No, only railings on an edge".
     * <p>
     * Every other way past a railing depends on something outside the climber's control: the vault needs two blocks of
     * open air over the fence, the crawl under an eave needs a roof of the right shape, the dig needs a block that may
     * be broken (not in a protected chunk, not of a material xenomorphs cannot break). [log, 0.3.12w and x] a
     * watchtower whose railing had the next floor half a block above its top, and one under a roof with its hatch
     * plugged: both sealed boxes, session after session.
     * </p>
     * <p>
     * The move: from a hold on a WALL with no floor under it, when the block it holds at its own level is a railing - a
     * fence, wall, closed gate, pane or bars with nothing else in its column for the body's height - straight through
     * that block to the far side: the floor there at the railing's level, or the first floor below it (the top row of a
     * fence wall; the rows under it are still climbed, they have fence above them). A fence standing on ground the
     * climber could walk up to is never this: there is floor under the block in front of it.
     * </p>
     * <p>
     * Where the far floor is level with the railing the move works both ways ({@link #groundThroughRailing}), so the
     * search back from a target (twoWayMovesOnly) can leave a railed platform by it.
     * </p>
     */
    private @Nullable PathNode surfaceThroughRailing(PathNode from, int dx, int dz) {
        var x = from.getX();
        var y = from.getY();
        var z = from.getZ();

        // (review pass) not for a mob fences do not stop at all: its ordinary steps already go straight across.
        if (
            config.canWalkOverFences()
                || entityWidth() > 1.0
                || hasNodeSupport(x, y, z)
                || !isUprightWallHold(x, y, z)
                || !isRailing(x + dx, y, z + dz)
        ) {
            return null;
        }

        var farX = x + 2 * dx;
        var farZ = z + 2 * dz;
        var maxDrop = twoWayMovesOnly ? 0 : config.getSurfaceConfig().maxLetGoDrop();

        for (var drop = 0; drop <= maxDrop; drop++) {
            var landingY = y - drop;

            if (!isSurfaceBodyClear(farX, landingY, farZ)) {
                return null;
            }

            if (hasNodeSupport(farX, landingY, farZ)) {
                var landing = tryCreateGroundNode(farX, landingY, farZ, PathPosture.STANDING);

                if (landing != null) {
                    landing.setPendingTraversal(landing.getPendingCostMalus() + SURFACE_RAILING_MALUS);
                }

                return landing;
            }
        }

        return null;
    }

    /** The same railing the other way: from the floor it edges, through it, to the hold on its outer face. */
    private @Nullable PathNode groundThroughRailing(PathNode from, int dx, int dz) {
        if (!surfacePass || config.canWalkOverFences() || entityWidth() > 1.0 || from.getPosture() != PathPosture.STANDING) {
            return null;
        }

        var x = from.getX();
        var y = from.getY();
        var z = from.getZ();
        var farX = x + 2 * dx;
        var farZ = z + 2 * dz;

        if (!isRailing(x + dx, y, z + dz) || hasNodeSupport(farX, y, farZ) || !isUprightWallHold(farX, y, farZ)) {
            return null;
        }

        return getOrCreateSurfaceNode(farX, y, farZ, SURFACE_RAILING_MALUS);
    }

    /** {@return whether the body can hold a wall here standing upright} (not a hold that only takes a flat body). */
    private boolean isUprightWallHold(int x, int y, int z) {
        var bits = surfaceCellBits(x, y, z);

        return (bits & SURFACE_CLEAR) != 0 && (bits & SURFACE_WALL) != 0;
    }

    /**
     * {@return whether the block here is a railing a climber may pass through}: a thin barrier with a collision shape
     * (an open gate has none and is simply walked through), and nothing but itself in this column for the height of the
     * body - so never a lower row of a fence wall, which has fence above it.
     */
    private boolean isRailing(int x, int y, int z) {
        var state = blockAccessor.getBlockState(x, y, z);

        if (!isThinBarrier(state) || blockAccessor.getCollisionShape(state, x, y, z).isEmpty()) {
            return false;
        }

        var body = entityBox(nodeCenterX(x), y, nodeCenterZ(z), climbWidth(), entityHeight());
        var top = (int) Math.floor(y + entityHeight() - COLLISION_EPSILON);

        for (var cellY = y + 1; cellY <= top; cellY++) {
            var above = blockAccessor.getBlockState(x, cellY, z);

            if (above.isAir()) {
                continue;
            }

            for (var box : blockAccessor.getCollisionShape(above, x, cellY, z).toAabbs()) {
                if (body.intersects(box.move(x, cellY, z))) {
                    return false;
                }
            }
        }

        return true;
    }

    /**
     * {@return whether this block is one of the thin barriers that make a railing}: a fence, a wall, a fence gate, a
     * glass pane or iron bars (panes and bars are the same block class). Shared with SurfaceClimbController, which
     * checks the block again before it carries a body through.
     */
    public static boolean isThinBarrier(BlockState state) {
        if (state.isAir()) {
            return false;
        }

        var block = state.getBlock();

        return block instanceof net.minecraft.world.level.block.FenceBlock
            || block instanceof net.minecraft.world.level.block.WallBlock
            || block instanceof net.minecraft.world.level.block.FenceGateBlock
            || block instanceof net.minecraft.world.level.block.IronBarsBlock;
    }

    /** What passing through a railing costs: little - it is the way a climber is meant to take. */
    private static final float SURFACE_RAILING_MALUS = 0.5f;

    /**
     * One step along a wall or ceiling - sideways, up or down - from a surface node. A step that ends where the body
     * can stand (beside it or one below) becomes that ground node: the climb is over.
     */
    private @Nullable PathNode surfaceStep(PathNode from, int dx, int dy, int dz) {
        var x = from.getX() + dx;
        var y = from.getY() + dy;
        var z = from.getZ() + dz;

        // Nov 11 - a sideways step must be able to get THROUGH (see isSurfacePassageClear).
        if ((dx != 0 || dz != 0) && !isSurfacePassageClear(from.getX(), y, from.getZ(), dx, dz, x, z)) {
            return surfaceStepByDigging(x, y, z, dy);
        }

        if (dy <= 0) {
            var ground = tryCreateGroundNode(x, y, z, PathPosture.STANDING);

            if (ground != null) {
                return ground;
            }

            // Nov 9 - straight off the wall into a crawl-height opening: a vent or a hole high up a wall. The body lies
            // flat for the move in and is crawling once inside.
            if (dy == 0 && usesCrawling() && !twoWayMovesOnly) {
                var crawl = tryCreateGroundNode(x, y, z, PathPosture.CRAWLING);

                if (crawl != null) {
                    return crawl;
                }
            }
        }

        return isSurfaceCell(x, y, z) ? getOrCreateSurfaceNode(x, y, z, 0.0f) : surfaceStepByDigging(x, y, z, dy);
    }

    /**
     * 🚨 Nov 12 - A CLIMBER THAT MAY DIG, DIGS WHERE IT CLIMBS. [tester] the marine on a tower's top platform, its
     * ladder hatch plugged with a dirt block: xenomorphs "bunch up and crowd underneath where the dirt block was placed
     * ... even that they don't even try to break". [log] 54 searches from right under it, every one ending on the
     * ladder's top rung, one block below the plug.
     * <p>
     * The planner broke blocks on a level walk and on a step up a slope - both moves of a body on a FLOOR. A body on a
     * wall or a ladder had no move that breaks anything: the block over its head, or the fence beside the hold it hung
     * from, was simply the end of the route. A climbing step into a block that is in the way (up, down or sideways) can
     * now be a step that breaks it, by the same rules a level dig obeys (what may be broken, how many blocks, the
     * hive's own walls, protected ground): onto a floor if there is one there, or into a hold if - once it is open -
     * there is something beside it to hold, which for a hatch is the floor all round it.
     * </p>
     * <p>
     * Only in a search that may dig (the server-thread chase that has already found no way without). A search that may
     * not - every background search, and the look for a way over before a dig - never sees these steps.
     * </p>
     */
    private @Nullable PathNode surfaceStepByDigging(int x, int y, int z, int dy) {
        if (!surfacePass || twoWayMovesOnly || !usesGroundBlockBreaking()) {
            return null;
        }

        var candidate = memoizedGroundBlockBreakCandidate(x, y, z, PathPosture.STANDING);

        if (candidate == null || candidate.plan().isEmpty()) {
            return null;
        }

        if (dy <= 0 && hasNodeSupport(x, y, z)) {
            var ground = getOrCreateGroundNode(x, y, z, PathPosture.STANDING);
            ground.setPendingTraversal(candidate.costMalus(), candidate.plan());
            markFeatureUsed(PathfindingFeature.BLOCK_BREAKING);

            return ground;
        }

        var body = entityBox(nodeCenterX(x), y, nodeCenterZ(z), climbWidth(), entityHeight());

        if ((probeSurfaceGrips(body, true, false) & SURFACE_WALL) == 0) {
            return null;
        }

        var hold = getOrCreateSurfaceNode(x, y, z, 0.0f);
        hold.setPendingTraversal(candidate.costMalus(), candidate.plan());
        markFeatureUsed(PathfindingFeature.BLOCK_BREAKING);

        return hold;
    }

    /**
     * 🚨 Nov 12 - STEPPING OFF A HOLD INTO THE AIR BESIDE IT, AND DROPPING. [stated] "its not as easy as breaking the
     * fences either because what if it happens in a protected chunk or a material xenos cant break. They need to be
     * able to get past these damned fences."
     * <p>
     * A railing under a roof. With a block and a half between the fence's top and the roof, only a body lying flat fits
     * through - and that the routes already had: up the outside, on to the underside of the eave, in over the fence.
     * What they did not have was the way DOWN from there. Letting go only ever dropped straight down, in the hold's own
     * block; over a railing that block has the fence in it, and under a roof that climbs away inward (any roof of
     * stairs) the next block in has nothing within reach to hold. So the route ended in the air above the fence, the
     * railing was a sealed box to the planner, and "searched back from the target - nothing leads from it to here" was
     * the honest answer.
     * </p>
     * <p>
     * From a hold, where there is no straight drop: the block beside it, if the whole body fits there and it is neither
     * a hold nor a floor (those are ordinary steps), is somewhere to step off into - and fall, to the first floor below
     * it, within the same limit as any other drop. One-way, like every drop.
     * </p>
     */
    private @Nullable PathNode surfaceLetGoSideways(PathNode from, int dx, int dz) {
        if (twoWayMovesOnly) {
            return null;
        }

        var x = from.getX() + dx;
        var z = from.getZ() + dz;
        var top = from.getY();

        if (!isSurfaceBodyClear(x, top, z) || isSurfaceCell(x, top, z) || hasNodeSupport(x, top, z)) {
            return null;
        }

        if (!isSurfacePassageClear(from.getX(), top, from.getZ(), dx, dz, x, z)) {
            return null;
        }

        var maxDrop = config.getSurfaceConfig().maxLetGoDrop();

        for (var drop = 1; drop <= maxDrop; drop++) {
            var y = top - drop;

            if (!isSurfaceBodyClear(x, y, z)) {
                return null;
            }

            if (hasNodeSupport(x, y, z)) {
                if (drop < 2) {
                    return null; // one block down and one across is a step, and the steps did not offer it
                }

                var landing = tryCreateGroundNode(x, y, z, PathPosture.STANDING);

                if (landing != null) {
                    landing.setPendingTraversal(landing.getPendingCostMalus() + SURFACE_LET_GO_MALUS + SURFACE_STEP_OFF_MALUS);
                }

                return landing;
            }
        }

        return null;
    }

    /**
     * What stepping off sideways costs on top of an ordinary drop: the straight drop, where there is one, is preferred.
     */
    private static final float SURFACE_STEP_OFF_MALUS = 0.5f;

    /**
     * Over the top: from the last hold below a wall's top edge, up one and onto the top of the wall. The body rises in
     * its own column first, so that column must be clear one block up.
     */
    private @Nullable PathNode surfaceCrest(PathNode from, int dx, int dz) {
        var x = from.getX();
        var y = from.getY() + 1;
        var z = from.getZ();

        if (!isSurfaceBodyClear(x, y, z)) {
            return null;
        }

        // Nov 11 - and across onto the top: nothing thin standing on the edge between them (isSurfacePassageClear).
        if (!isSurfacePassageClear(x, y, z, dx, dz, x + dx, z + dz)) {
            return null;
        }

        var top = tryCreateGroundNode(x + dx, y, z + dz, PathPosture.STANDING);

        return top != null || twoWayMovesOnly ? top : surfaceOverAndDown(from, dx, dz);
    }

    /**
     * 🚨 Nov 11 - OVER A WALL WITH NO TOP TO STAND ON, AND DOWN THE FAR SIDE. [stated] "build that move".
     * <p>
     * A wall of trapdoor boards, fences, panes or bars is too thin to stand on: cresting it found no top, so to the
     * planner there was no way over it at all - a parapet two boards high all the way round was a sealed box, and the
     * routes that did exist only went through the gaps where it happened to be lower. From the last hold under the
     * wall's top it now goes up, across over the top, and down the far side to the first place there is floor: a
     * standing node, or - where the wall's own board takes up the edge of that floor - a hold on its inner face, from
     * which it steps off onto the floor like any other.
     * </p>
     * <p>
     * Only OVER something: at the hold's own level the way across must be shut (that is the wall). Otherwise this would
     * be "jump off sideways" from every hold with open air beside it. And only as far down as it would let go and drop
     * anyway ({@code maxLetGoDrop}), with the whole fall clear.
     * </p>
     * <p>
     * Where the far side is depends on where in its block the wall stands. A board on a block's EDGE leaves the next
     * block itself free: that is the far side. A fence, a pane or a bar stands in the MIDDLE of the next block and
     * fills it, so the far side is the block beyond - two across, which a hop still carries.
     * </p>
     * The body side is SurfaceClimbController's vault over.
     */
    private @Nullable PathNode surfaceOverAndDown(PathNode from, int dx, int dz) {
        var holdY = from.getY();
        var topY = holdY + 1;
        var x = from.getX() + dx;
        var z = from.getZ() + dz;
        var wallFillsNextBlock = !isSurfaceBodyClear(x, holdY, z);

        if (!wallFillsNextBlock && isSurfacePassageClear(from.getX(), holdY, from.getZ(), dx, dz, x, z)) {
            return null; // nothing is in the way at the hold's own level: not a wall being climbed over
        }

        if (!isSurfaceBodyClear(x, topY, z)) {
            return null;
        }

        if (wallFillsNextBlock) {
            // On over the block the wall stands in, to the one beyond it.
            if (!isSurfacePassageClear(x, topY, z, dx, dz, x + dx, z + dz) || !isSurfaceBodyClear(x + dx, topY, z + dz)) {
                return null;
            }

            x += dx;
            z += dz;
        }

        var maxDrop = config.getSurfaceConfig().maxLetGoDrop();

        for (var drop = 1; drop <= maxDrop; drop++) {
            var y = topY - drop;

            if (!isSurfaceBodyClear(x, y, z)) {
                return null; // something in the fall
            }

            if (!hasNodeSupport(x, y, z)) {
                continue;
            }

            var landing = tryCreateGroundNode(x, y, z, PathPosture.STANDING);

            if (landing != null) {
                landing.setPendingTraversal(landing.getPendingCostMalus() + SURFACE_LET_GO_MALUS);
                return landing;
            }

            return isSurfaceCell(x, y, z) ? getOrCreateSurfaceNode(x, y, z, SURFACE_LET_GO_MALUS) : null;
        }

        return null;
    }

    /**
     * 🚨 Nov 11 - {@return whether the climbing body can pass sideways out of one cell into the next at this height}
     * <p>
     * [tester, video + climb reports, 0.3.12t] "climbing walls made of trapdoors ... they misread their jumping" at the
     * top. A watchtower walled with OPEN TRAPDOORS - upright boards three sixteenths of a block thick, standing on the
     * very edge of their block. Every drone hopped at the board from outside, hit it, fell, hopped again: "hop onto the
     * top ... failed 3 times". Lower down they were "blocked short" of a floor on the far side of a whole wall of them.
     * </p>
     * <p>
     * The climbing body is checked 0.6 wide in the middle of its cell, which leaves 0.2 of the cell free on every side
     * - and a board 0.1875 thick on a cell's edge sits entirely inside that margin. Both cells were "clear", each on
     * its own, with the board between them belonging to neither check: the planner stepped, crested and mantled
     * straight through trapdoor walls (and would through any thin plate on an edge). The body's own width is now also
     * checked HALFWAY between the two cells, where it overlaps both checks, so the three together cover the whole move.
     * Walking never had this: a walking body is checked as wide as its whole cell.
     * </p>
     *
     * @param x   the cell being left
     * @param y   the height the move across happens at
     * @param z   the cell being left
     * @param dx  the step across, -1, 0 or 1
     * @param dz  the step across, -1, 0 or 1
     * @param toX the cell being entered
     * @param toZ the cell being entered
     */
    private boolean isSurfacePassageClear(int x, int y, int z, int dx, int dz, int toX, int toZ) {
        // Lying flat if the upright body does not fit at either end (a crawl along a ceiling), upright otherwise.
        var height = isSurfaceBodyClear(x, y, z) && isSurfaceBodyClear(toX, y, toZ) ? entityHeight() : surfaceFlatHeight();

        // ⚠ From a little above the floor of the move: a carpet, a layer of snow or a low sill on the edge of a top is
        // stepped over (the hop onto a top clears as much), and must not read as a wall.
        return isEntityBoxClear(
            nodeCenterX(x) + dx * 0.5,
            y + SURFACE_PASSAGE_SILL,
            nodeCenterZ(z) + dz * 0.5,
            climbWidth(),
            height - SURFACE_PASSAGE_SILL
        );
    }

    /** The height (in blocks) of what a climbing move across steps over without it counting as in the way. */
    private static final double SURFACE_PASSAGE_SILL = 0.3;

    /**
     * Letting go: the floor straight below, two or more blocks down and no deeper than the config allows, with the
     * whole fall clear. (One block down is an ordinary step.)
     */
    private @Nullable PathNode surfaceLetGo(PathNode from) {
        if (twoWayMovesOnly) {
            return null;
        }

        var x = from.getX();
        var z = from.getZ();
        var maxDrop = config.getSurfaceConfig().maxLetGoDrop();

        // Nov 9 - letting go turns a flat body upright again, so it may only let go where the upright body fits.
        if (!isSurfaceBodyClear(x, from.getY(), z)) {
            return null;
        }

        for (var drop = 1; drop <= maxDrop; drop++) {
            var y = from.getY() - drop;

            if (hasNodeSupport(x, y, z) && isSurfaceBodyClear(x, y, z)) {
                if (drop < 2) {
                    return null;
                }

                var landing = tryCreateGroundNode(x, y, z, PathPosture.STANDING);

                if (landing != null) {
                    landing.setPendingTraversal(landing.getPendingCostMalus() + SURFACE_LET_GO_MALUS);
                }

                return landing;
            }

            if (!isSurfaceBodyClear(x, y, z)) {
                return null;
            }
        }

        return null;
    }

    /**
     * The mantle, for a walls-only climber stopped under an overhanging lip: swing out sideways under the lip (the
     * hang), rise beside its outer face once clear of it (the pull) and step back onto its top (the vault). [stated] a
     * lip "up to 2 blocks deep, no more" - {@link PathSurfaceConfig#mantleDepth}. A deeper overhang is a deliberate
     * hard counter.
     */
    private @Nullable PathNode surfaceMantle(PathNode from, @Nullable PathNode previous, int ox, int oz) {
        var x = from.getX();
        var y = from.getY();
        var z = from.getZ();

        if (twoWayMovesOnly || isSurfaceBodyClear(x, y + 1, z)) {
            return null; // nothing overhead: an ordinary climb, not a lip
        }

        var depth = config.getSurfaceConfig().mantleDepth();

        for (var k = 1; k <= depth; k++) {
            var hangX = x + ox * k;
            var hangZ = z + oz * k;

            if (
                !isSurfaceBodyClear(hangX, y, hangZ)
                    || !isSurfacePassageClear(hangX - ox, y, hangZ - oz, ox, oz, hangX, hangZ)
            ) {
                return null; // the swing out is blocked
            }

            if (!isSurfaceBodyClear(hangX, y + 1, hangZ)) {
                continue; // still under the lip
            }

            // Past the lip: pull up beside it, then step back onto its top.
            var maxRise = (int) Math.ceil(entityHeight()) + SURFACE_MANTLE_MAX_LIP_THICKNESS;

            for (var rise = 1; rise <= maxRise; rise++) {
                var riseY = y + rise;

                if (!isSurfaceBodyClear(hangX, riseY, hangZ)) {
                    return null;
                }

                var landingX = hangX - ox;
                var landingZ = hangZ - oz;

                if (!hasNodeSupport(landingX, riseY, landingZ)) {
                    continue;
                }

                // Nov 11 - the step back onto the top is a move across like any other: nothing thin on the edge.
                if (!isSurfacePassageClear(hangX, riseY, hangZ, -ox, -oz, landingX, landingZ)) {
                    return null;
                }

                if (isParentNode(previous, landingX, riseY, landingZ, TerrainType.GROUND, PathPosture.STANDING)) {
                    return null;
                }

                var landing = tryCreateGroundNode(landingX, riseY, landingZ, PathPosture.STANDING);

                if (landing == null) {
                    continue;
                }

                landing.setPendingTraversal(landing.getPendingCostMalus() + SURFACE_MANTLE_MALUS);
                landing.setPendingMantle(nodeCenterX(hangX), y, nodeCenterZ(hangZ));

                return landing;
            }

            return null;
        }

        return null; // deeper than the mantle reaches
    }

    private PathNode getOrCreateSurfaceNode(int x, int y, int z, float costMalus) {
        var node = nodePool.getOrCreate(x, y, z, TerrainType.SURFACE, PathPosture.STANDING);
        node.setPendingTraversal(costMalus);

        return node;
    }

    /** {@return whether the body can cling at this cell}: body clear and a usable grip (a ceiling only if allowed). */
    private boolean isSurfaceCell(int x, int y, int z) {
        var bits = surfaceCellBits(x, y, z);

        if ((bits & SURFACE_CLEAR) != 0 && (bits & SURFACE_WALL) != 0) {
            return true; // a wall, held upright
        }

        if (!config.getSurfaceConfig().ceilings()) {
            return false;
        }

        // A ceiling: held flat when the mob can lie flat, upright otherwise (computeSurfaceCellBits sets one or the
        // other).
        // Nov 13 - or, for a tall body, flat against the wall on its way up to one (SURFACE_FLAT_WALL).
        return ((bits & SURFACE_CLEAR) != 0 && (bits & SURFACE_CEILING) != 0)
            || ((bits & SURFACE_FLAT_CLEAR) != 0 && (bits & (SURFACE_FLAT_CEILING | SURFACE_FLAT_WALL)) != 0);
    }

    /**
     * {@return whether the upright body fits at this cell}
     * <p>
     * ⭐ PERF - the box clearance alone, from its own cache. Going through the surface bits would also run the grip
     * scan, and the let-go column scan, the crest and the mantle only ever ask about room - often for cells nothing
     * will ever hold on to.
     * </p>
     */
    private boolean isSurfaceBodyClear(int x, int y, int z) {
        return isEntityBoxClear(nodeCenterX(x), y, nodeCenterZ(z), climbWidth(), entityHeight());
    }

    /**
     * The body's width while it climbs, in blocks: at most {@value #CLIMB_BODY_WIDTH}.
     * <p>
     * 🚨 Nov 10 - lesson taken from AzureCortex (Ovomorphosis's pathfinder, MIT): its crawlers test every climbing
     * position with a slim body - half-width capped at 0.3 - and get over window sills, stair lips and doorframes that
     * stopped ours. Ours tested the footprint, which is never under a full block, so a body pressed to a wall touched
     * the wall itself and every half-slab, stair or frame that stood a pixel into its cell: past a lip like the jungle
     * temple's there was no climbing cell at all. A climbing body is pressed flat to the face and narrow; the live box
     * narrows to the same width while it holds on (the mob's own job, see SurfaceClimbState), so plan and body agree.
     * </p>
     */
    private double climbWidth() {
        // Only for a body that fits a single block. A large body (a praetorian, a queen) keeps its own width on a wall:
        // narrowing it would let it climb through gaps a third of its size.
        return config.getEntityWidth() <= SLIM_CLIMB_MAX_WIDTH ? CLIMB_BODY_WIDTH : entityWidth();
    }

    /** The width a climbing body that fits one block is narrowed to, in blocks. */
    public static final double CLIMB_BODY_WIDTH = 0.6;

    /** Bodies up to this wide (in blocks) climb narrowed; wider ones keep their width. */
    public static final double SLIM_CLIMB_MAX_WIDTH = 1.0;

    private byte surfaceCellBits(int x, int y, int z) {
        var key = packBlockKey(x, y, z);
        var cached = surfaceCellCache.get(key);

        if (cached != 0) {
            return cached;
        }

        var bits = computeSurfaceCellBits(x, y, z);
        surfaceCellCache.put(key, bits);

        return bits;
    }

    /**
     * The surface bits for one cell.
     * <p>
     * Nov 9 - [stated] slim climbing box. A wall is held with the ordinary upright body. A ceiling is held with the
     * FLAT body - the crawl height, which is the body's thickness lying down - when the mob can crawl at all, because
     * that is what the body becomes under a ceiling (its live box shrinks to it too), and hanging the full upright box
     * from a ceiling both blocked gaps the body visibly fits and left a 2-block box dangling under it to soak up shots.
     * A mob without a crawl hangs from ceilings with its upright box, as before.
     * </p>
     */
    private byte computeSurfaceCellBits(int x, int y, int z) {
        var centerX = nodeCenterX(x);
        var centerZ = nodeCenterZ(z);
        var width = climbWidth();
        var height = entityHeight();
        var wantCeiling = config.getSurfaceConfig().ceilings();
        var flatHeight = surfaceFlatHeight();
        var flatCeiling = wantCeiling && flatHeight < height;
        var bits = SURFACE_COMPUTED;

        // Nov 12 - and not through what holds or hurts a body without stopping it: a cobweb (a climber in one moves at
        // a
        // twentieth of its speed and is soon judged stuck), powder snow, a berry bush, fire ([video, the city] every
        // warrior climbing the building's corner over the burning ground floor was alight the whole way up).
        if (isSurfaceHazard(centerX, y, centerZ, width, flatHeight)) {
            return (byte) bits;
        }

        var uprightHazard = flatHeight < height && isSurfaceHazard(centerX, y, centerZ, width, height);

        // The body: liquids count as blocked here (allowLiquids false), so nothing climbs underwater.
        if (!uprightHazard && isEntityBoxClear(centerX, y, centerZ, width, height)) {
            bits |= SURFACE_CLEAR;
            // Upright: walls always; the ceiling too when there is no flat body to hang it with.
            bits |= probeSurfaceGrips(entityBox(centerX, y, centerZ, width, height), true, wantCeiling && !flatCeiling);
        }

        if (flatCeiling && isEntityBoxClear(centerX, y, centerZ, width, flatHeight)) {
            bits |= SURFACE_FLAT_CLEAR;

            if ((probeSurfaceGrips(entityBox(centerX, y, centerZ, width, flatHeight), false, true) & SURFACE_CEILING) != 0) {
                bits |= SURFACE_FLAT_CEILING;
            }

            // Nov 13 - see SURFACE_FLAT_WALL: flat against the wall, where the upright body is under something.
            if (
                (bits & SURFACE_CLEAR) == 0
                    && Math.ceil(height) - Math.ceil(flatHeight) >= 2.0
                    && (probeSurfaceGrips(entityBox(centerX, y, centerZ, width, flatHeight), true, false) & SURFACE_WALL) != 0
            ) {
                bits |= SURFACE_FLAT_WALL;
            }
        }

        return (byte) bits;
    }

    /**
     * {@return whether a climbing body this tall, in this block, would be in a cobweb, powder snow, a berry bush or
     * fire}
     */
    private boolean isSurfaceHazard(double centerX, int y, double centerZ, double bodyWidth, double bodyHeight) {
        // Every block the body is in: one column for the narrow climbing body, four for a crusher's.
        var half = bodyWidth / 2.0;
        var minX = (int) Math.floor(centerX - half + COLLISION_EPSILON);
        var maxX = (int) Math.floor(centerX + half - COLLISION_EPSILON);
        var minZ = (int) Math.floor(centerZ - half + COLLISION_EPSILON);
        var maxZ = (int) Math.floor(centerZ + half - COLLISION_EPSILON);
        var top = (int) Math.floor(y + bodyHeight - COLLISION_EPSILON);

        for (var cellX = minX; cellX <= maxX; cellX++) {
            for (var cellZ = minZ; cellZ <= maxZ; cellZ++) {
                for (var cellY = y; cellY <= top; cellY++) {
                    var state = blockAccessor.getBlockState(cellX, cellY, cellZ);

                    if (state.isAir()) {
                        continue;
                    }

                    if (
                        state.is(net.minecraft.world.level.block.Blocks.COBWEB)
                            || state.is(net.minecraft.world.level.block.Blocks.POWDER_SNOW)
                            || state.is(net.minecraft.world.level.block.Blocks.SWEET_BERRY_BUSH)
                            || state.is(net.minecraft.tags.BlockTags.FIRE)
                    ) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    /** {@return the body's height when lying flat (its crawl height), or its upright height when it cannot crawl} */
    private double surfaceFlatHeight() {
        if (!usesCrawling()) {
            return entityHeight();
        }

        // Nov 13 - a mob whose flat body is taller than its crawl height says so (PathSurfaceConfig.withFlatHeight).
        var stated = config.getSurfaceConfig().flatHeight();

        return Math.min(entityHeight(), stated > 0.0 ? stated : entityHeight(PathPosture.CRAWLING));
    }

    /**
     * One scan of the cells around a body box, testing every collision box against thin probes - one per side (reaching
     * round the corners) and one above, each {@link #SURFACE_GRIP_REACH} deep. The floor below is never a grip;
     * standing on it is GROUND. {@return SURFACE_WALL and/or SURFACE_CEILING}
     */
    private int probeSurfaceGrips(AABB body, boolean wantWall, boolean wantCeiling) {
        var reach = SURFACE_GRIP_REACH;

        // ⚠ The side probes reach round the body's corners too. Without that a cell diagonal to the end of a wall had
        // no
        // grip, so a climber could never get round an outside corner: two faces of one pillar were separate walls.
        var west = new AABB(body.minX - reach, body.minY, body.minZ - reach, body.minX, body.maxY, body.maxZ + reach);
        var east = new AABB(body.maxX, body.minY, body.minZ - reach, body.maxX + reach, body.maxY, body.maxZ + reach);
        var north = new AABB(body.minX - reach, body.minY, body.minZ - reach, body.maxX + reach, body.maxY, body.minZ);
        var south = new AABB(body.minX - reach, body.minY, body.maxZ, body.maxX + reach, body.maxY, body.maxZ + reach);
        var ceiling = new AABB(body.minX, body.maxY, body.minZ, body.maxX, body.maxY + SURFACE_CEILING_REACH, body.maxZ);

        var minX = (int) Math.floor(body.minX - (wantWall ? reach : 0.0d));
        var maxX = (int) Math.floor(body.maxX + (wantWall ? reach : 0.0d) - COLLISION_EPSILON);
        var minY = (int) Math.floor(wantWall ? body.minY : body.maxY);
        var maxY = (int) Math.floor(body.maxY + (wantCeiling ? SURFACE_CEILING_REACH : 0.0d) - COLLISION_EPSILON);
        var minZ = (int) Math.floor(body.minZ - (wantWall ? reach : 0.0d));
        var maxZ = (int) Math.floor(body.maxZ + (wantWall ? reach : 0.0d) - COLLISION_EPSILON);

        var wall = false;
        var ceilingGrip = false;

        for (var cx = minX; cx <= maxX; cx++) {
            for (var cy = minY; cy <= maxY; cy++) {
                for (var cz = minZ; cz <= maxZ; cz++) {
                    var state = blockAccessor.getBlockState(cx, cy, cz);

                    if (state.isAir() || blockAccessor.isLiquid(state) || isDoorPassable(state)) {
                        continue;
                    }

                    if (state.is(BLibBlockTags.UNCLIMBABLE)) {
                        continue;
                    }

                    // (review pass) "as if the fence isnt even there": for a mob fences do not stop, a fence is not
                    // something to hold either - or it could be routed up a fence it is standing inside.
                    if (config.canWalkOverFences() && isFenceOrGate(state)) {
                        continue;
                    }

                    var shape = blockAccessor.getCollisionShape(state, cx, cy, cz);

                    if (shape.isEmpty()) {
                        continue;
                    }

                    for (var box : shape.toAabbs()) {
                        var placed = box.move(cx, cy, cz);

                        if (
                            wantWall
                                && !wall
                                && (placed.intersects(west)
                                    || placed.intersects(east)
                                    || placed.intersects(north)
                                    || placed.intersects(south))
                        ) {
                            wall = true;
                        }

                        if (wantCeiling && !ceilingGrip && placed.intersects(ceiling)) {
                            ceilingGrip = true;
                        }
                    }

                    if ((wall || !wantWall) && (ceilingGrip || !wantCeiling)) {
                        return (wall ? SURFACE_WALL : 0) | (ceilingGrip ? SURFACE_CEILING : 0);
                    }
                }
            }
        }

        return (wall ? SURFACE_WALL : 0) | (ceilingGrip ? SURFACE_CEILING : 0);
    }

    private int getWaterNeighbors(PathNode node, @Nullable PathNode previous, PathNode[] neighbors) {
        var count = appendWaterNeighbors(node, previous, neighbors, 0, CARDINAL_OFFSETS);

        if (features.diagonalMovement()) {
            count = appendWaterNeighbors(node, previous, neighbors, count, DIAGONAL_OFFSETS);
        }

        if (usesWaterVerticalSwim()) {
            count = appendWaterVerticalNeighbors(node, previous, neighbors, count);
        }

        // Nov 10 - full 3D swimming for aquatic and amphibious mobs: rising or sinking while moving across, so routes
        // curve through open water instead of stair-stepping. The vertical-diagonal corner check in
        // hasMovementClearance keeps them from cutting through the edge of a block.
        if (config.getAquaticConfig().fullSwim()) {
            for (var offset : CARDINAL_OFFSETS) {
                for (var dy = -1; dy <= 1; dy += 2) {
                    count = appendNeighbor(
                        neighbors,
                        count,
                        previous,
                        tryWaterMovementNeighbor(
                            node,
                            node.getX() + offset[0],
                            node.getY() + dy,
                            node.getZ() + offset[1],
                            offset[0],
                            offset[1],
                            PathfindingFeature.WATER_SLOPE_SWIM
                        )
                    );
                }
            }
        }

        // Nov 9 - [stated] "if they fall in a hole or theres a sheer cliff and its the only way to their target then
        // they should be able to climb out" - water included: a pool walled in by a sheer bank. The climbing pass lets
        // a swimmer grab the wall at the surface, exactly as a walker grabs one from the floor.
        if (surfacePass) {
            count = appendGroundToSurfaceNeighbors(node, previous, neighbors, count);
        }

        return count;
    }

    @Override
    public float getTerrainCost(TerrainType terrainType) {
        if (terrainType == TerrainType.SURFACE) {
            return surfacePass ? config.getSurfaceConfig().cost() : Float.MAX_VALUE;
        }

        return snapshotCosts.getOrDefault(terrainType, Float.MAX_VALUE);
    }

    @Override
    public void cleanup() {
        currentLevel = null;
        blockAccessor.cleanup();
    }

    /**
     * Drops the chunk snapshot held by this evaluator's block accessor. See {@link BlockAccessor#releaseChunks()} —
     * only the pathfinder calls this, and only once it knows no search is still reading the snapshot.
     */
    public void releaseChunks() {
        blockAccessor.releaseChunks();
    }

    private boolean usesWaterPathfinding() {
        return features.waterPathfinding() && snapshotCosts.containsKey(TerrainType.WATER);
    }

    private boolean usesWaterSwimClearance() {
        return usesWaterPathfinding()
            && features.waterSwimClearance()
            && config.getWaterConfig().enabled();
    }

    private boolean usesWaterEntry() {
        return usesWaterPathfinding() && features.waterEntry();
    }

    private boolean usesWaterVerticalSwim() {
        return usesWaterPathfinding() && features.waterVerticalSwim();
    }

    private boolean usesWaterSlopeSwim() {
        return usesWaterPathfinding() && features.waterSlopeSwim();
    }

    private boolean usesWaterExit() {
        return usesWaterPathfinding() && features.waterExit();
    }

    private boolean usesSearchCaching() {
        return features.searchCaching();
    }

    private boolean usesTerrainPrecheck() {
        return features.terrainPrecheck();
    }

    private boolean usesGroundBlockBreaking() {
        return currentLevel != null
            && !diggingSuppressed
            && !twoWayMovesOnly
            && features.blockBreaking()
            && config.getBlockBreakingConfig().enabled()
            && config.getBlockBreakingConfig().maxBlocksPerEdge() > 0
            && snapshotCosts.containsKey(TerrainType.GROUND);
    }

    private boolean usesFootprintScanCaching() {
        return features.footprintScanCache();
    }

    private int appendHorizontalPredecessorCandidates(
        PathNode node,
        @Nullable PathNode previous,
        PathNode[] predecessors,
        int count,
        int[][] offsets
    ) {
        for (var offset : offsets) {
            var predecessorX = node.getX() - offset[0];
            var predecessorZ = node.getZ() - offset[1];

            count = appendPredecessorCandidate(
                node,
                previous,
                predecessors,
                count,
                predecessorX,
                node.getY(),
                predecessorZ
            );

            for (var stepUp = 1; stepUp <= config.getMaxStepHeight(); stepUp++) {
                count = appendPredecessorCandidate(
                    node,
                    previous,
                    predecessors,
                    count,
                    predecessorX,
                    node.getY() - stepUp,
                    predecessorZ
                );
            }

            for (var stepDown = 1; stepDown <= config.getMaxFallDistance(); stepDown++) {
                count = appendPredecessorCandidate(
                    node,
                    previous,
                    predecessors,
                    count,
                    predecessorX,
                    node.getY() + stepDown,
                    predecessorZ
                );
            }
        }

        return count;
    }

    private int appendWaterVerticalPredecessorCandidates(
        PathNode node,
        @Nullable PathNode previous,
        PathNode[] predecessors,
        int count
    ) {
        if (!usesWaterVerticalSwim()) {
            return count;
        }

        count = appendPredecessorCandidate(
            node,
            previous,
            predecessors,
            count,
            node.getX(),
            node.getY() - 1,
            node.getZ()
        );

        return appendPredecessorCandidate(
            node,
            previous,
            predecessors,
            count,
            node.getX(),
            node.getY() + 1,
            node.getZ()
        );
    }

    private int appendDropOpeningPredecessorCandidates(
        PathNode node,
        @Nullable PathNode previous,
        PathNode[] predecessors,
        int count
    ) {
        var horizontalDistance = dropOpeningHorizontalDistance();
        var firstDropDistance = Math.max(1, config.getMaxStepHeight() + 1);

        for (var offset : CARDINAL_OFFSETS) {
            var predecessorX = node.getX() - offset[0] * horizontalDistance;
            var predecessorZ = node.getZ() - offset[1] * horizontalDistance;

            for (var dropDistance = firstDropDistance; dropDistance <= config.getMaxFallDistance(); dropDistance++) {
                count = appendPredecessorCandidate(
                    node,
                    previous,
                    predecessors,
                    count,
                    predecessorX,
                    node.getY() + dropDistance,
                    predecessorZ
                );
            }
        }

        return count;
    }

    private int appendPredecessorCandidate(
        PathNode node,
        @Nullable PathNode previous,
        PathNode[] predecessors,
        int count,
        int candidateX,
        int candidateY,
        int candidateZ
    ) {
        if (count >= predecessors.length) {
            return count;
        }

        var candidate = getPreferredNode(candidateX, candidateY, candidateZ);

        if (
            candidate == null
                || candidate.equals(node)
                || isParentCandidate(previous, candidate)
                || containsNode(predecessors, count, candidate)
        ) {
            return count;
        }

        var neighborCount = getNeighbors(candidate, reverseNeighborScratch);

        for (var i = 0; i < neighborCount; i++) {
            if (reverseNeighborScratch[i].equals(node)) {
                predecessors[count++] = candidate;
                break;
            }
        }

        return count;
    }

    private boolean containsNode(PathNode[] nodes, int count, PathNode candidate) {
        for (var i = 0; i < count; i++) {
            if (nodes[i].equals(candidate)) {
                return true;
            }
        }

        return false;
    }

    private boolean isParentCandidate(@Nullable PathNode previous, @Nullable PathNode candidate) {
        return previous != null && previous.equals(candidate);
    }

    private boolean isParentNode(
        @Nullable PathNode previous,
        int x,
        int y,
        int z,
        TerrainType terrainType,
        PathPosture posture
    ) {
        return previous != null
            && previous.getX() == x
            && previous.getY() == y
            && previous.getZ() == z
            && previous.getTerrainType() == terrainType
            && previous.getPosture() == posture;
    }

    private int appendWaterNeighbors(
        PathNode node,
        @Nullable PathNode previous,
        PathNode[] neighbors,
        int count,
        int[][] offsets
    ) {
        for (var offset : offsets) {
            var groundExit = findWaterExitNeighbor(node, previous, offset[0], offset[1]);

            count = appendNeighbor(neighbors, count, previous, groundExit);

            var waterTravel = findWaterTravelNeighbor(node, previous, offset[0], offset[1]);

            count = appendNeighbor(neighbors, count, previous, waterTravel);
        }

        return count;
    }

    private int appendWaterVerticalNeighbors(
        PathNode node,
        @Nullable PathNode previous,
        PathNode[] neighbors,
        int count
    ) {
        if (isParentNode(previous, node.getX(), node.getY() + 1, node.getZ(), TerrainType.WATER, waterPosture())) {
            markFeatureUsed(PathfindingFeature.PARENT_EDGE_PRUNING);
        } else {
            var swimUp = tryWaterMovementNeighbor(
                node,
                node.getX(),
                node.getY() + 1,
                node.getZ(),
                0,
                0,
                PathfindingFeature.WATER_VERTICAL_SWIM
            );

            count = appendNeighbor(neighbors, count, previous, swimUp);
        }

        if (isParentNode(previous, node.getX(), node.getY() - 1, node.getZ(), TerrainType.WATER, waterPosture())) {
            markFeatureUsed(PathfindingFeature.PARENT_EDGE_PRUNING);
        } else {
            var swimDown = tryWaterMovementNeighbor(
                node,
                node.getX(),
                node.getY() - 1,
                node.getZ(),
                0,
                0,
                PathfindingFeature.WATER_VERTICAL_SWIM
            );

            count = appendNeighbor(neighbors, count, previous, swimDown);
        }

        return count;
    }

    private int appendGroundNeighbors(
        PathNode node,
        @Nullable PathNode previous,
        PathNode[] neighbors,
        int count,
        int[][] offsets
    ) {
        for (var offset : offsets) {
            count = appendGroundNeighborCandidates(node, previous, neighbors, count, offset[0], offset[1]);
        }

        return count;
    }

    private int appendDropOpeningNeighbors(
        PathNode node,
        @Nullable PathNode previous,
        PathNode[] neighbors,
        int count
    ) {
        for (var offset : CARDINAL_OFFSETS) {
            var neighbor = findDropOpeningNeighbor(node, previous, offset[0], offset[1]);

            count = appendNeighbor(neighbors, count, previous, neighbor);
        }

        return count;
    }

    private @Nullable PathNode findWaterTravelNeighbor(PathNode from, @Nullable PathNode previous, int dx, int dz) {
        var x = from.getX() + dx;
        var z = from.getZ() + dz;
        if (isParentNode(previous, x, from.getY(), z, TerrainType.WATER, waterPosture())) {
            markFeatureUsed(PathfindingFeature.PARENT_EDGE_PRUNING);
        } else {
            var sameLevel = tryWaterMovementNeighbor(
                from,
                x,
                from.getY(),
                z,
                dx,
                dz,
                PathfindingFeature.WATER_PATHFINDING
            );

            if (sameLevel != null) {
                return sameLevel;
            }
        }

        if (!usesWaterSlopeSwim()) {
            return null;
        }

        if (isParentNode(previous, x, from.getY() + 1, z, TerrainType.WATER, waterPosture())) {
            markFeatureUsed(PathfindingFeature.PARENT_EDGE_PRUNING);
        } else {
            var swimUp = tryWaterMovementNeighbor(
                from,
                x,
                from.getY() + 1,
                z,
                dx,
                dz,
                PathfindingFeature.WATER_SLOPE_SWIM
            );

            if (swimUp != null) {
                return swimUp;
            }
        }

        if (isParentNode(previous, x, from.getY() - 1, z, TerrainType.WATER, waterPosture())) {
            markFeatureUsed(PathfindingFeature.PARENT_EDGE_PRUNING);
            return null;
        }

        return tryWaterMovementNeighbor(from, x, from.getY() - 1, z, dx, dz, PathfindingFeature.WATER_SLOPE_SWIM);
    }

    private @Nullable PathNode findWaterExitNeighbor(PathNode from, @Nullable PathNode previous, int dx, int dz) {
        if (!usesWaterExit() || (dx == 0 && dz == 0)) {
            return null;
        }

        var x = from.getX() + dx;
        var z = from.getZ() + dz;
        var sameLevel = tryGroundExitNeighbor(from, previous, x, from.getY(), z, dx, dz);

        if (sameLevel != null) {
            return sameLevel;
        }

        for (var stepUp = 1; stepUp <= config.getMaxStepHeight(); stepUp++) {
            var steppedUp = tryGroundExitNeighbor(from, previous, x, from.getY() + stepUp, z, dx, dz);

            if (steppedUp != null) {
                return steppedUp;
            }
        }

        for (var stepDown = 1; stepDown <= config.getMaxFallDistance(); stepDown++) {
            var steppedDown = tryGroundExitNeighbor(from, previous, x, from.getY() - stepDown, z, dx, dz);

            if (steppedDown != null) {
                return steppedDown;
            }
        }

        return null;
    }

    private @Nullable PathNode tryGroundExitNeighbor(
        PathNode from,
        @Nullable PathNode previous,
        int x,
        int y,
        int z,
        int dx,
        int dz
    ) {
        if (isParentNode(previous, x, y, z, TerrainType.GROUND, PathPosture.STANDING)) {
            markFeatureUsed(PathfindingFeature.PARENT_EDGE_PRUNING);
            return null;
        }

        beginEdgeAttempt(from, x, y, z, PathEdgeDebugType.WATER_EXIT);
        var ground = tryCreateGroundNode(x, y, z);

        if (ground == null || !hasMovementClearance(from, ground, dx, dz)) {
            finishEdgeAttempt(false);
            return null;
        }

        finishEdgeAttempt(true);
        return markWaterMovementFeatureUsed(ground, dx, dz, PathfindingFeature.WATER_EXIT);
    }

    private @Nullable PathNode tryWaterMovementNeighbor(
        PathNode from,
        int x,
        int y,
        int z,
        int dx,
        int dz,
        PathfindingFeature feature
    ) {
        beginEdgeAttempt(from, x, y, z, waterEdgeType(from, y, feature));
        var water = tryCreateWaterNode(x, y, z);

        if (water == null || !hasMovementClearance(from, water, dx, dz)) {
            finishEdgeAttempt(false);
            return null;
        }

        finishEdgeAttempt(true);
        return markWaterMovementFeatureUsed(water, dx, dz, feature);
    }

    private int appendGroundNeighborCandidates(
        PathNode from,
        @Nullable PathNode previous,
        PathNode[] neighbors,
        int count,
        int dx,
        int dz
    ) {
        var x = from.getX() + dx;
        var z = from.getZ() + dz;
        var sameLevelAccepted = false;

        if (features.sameLevelMovement()) {
            if (isParentNode(previous, x, from.getY(), z, TerrainType.GROUND, PathPosture.STANDING)) {
                markFeatureUsed(PathfindingFeature.PARENT_EDGE_PRUNING);
            } else {
                beginEdgeAttempt(from, x, from.getY(), z, PathEdgeDebugType.SAME_LEVEL);
                var sameLevel = tryCreateGroundNode(x, from.getY(), z);

                if (sameLevel != null && hasMovementClearance(from, sameLevel, dx, dz)) {
                    finishEdgeAttempt(true);
                    count = appendNeighbor(
                        neighbors,
                        count,
                        previous,
                        markMovementFeatureUsed(sameLevel, dx, dz, PathfindingFeature.SAME_LEVEL_MOVEMENT)
                    );
                    sameLevelAccepted = true;
                } else {
                    finishEdgeAttempt(false);
                }

                if (!sameLevelAccepted && hasNodeSupport(x, from.getY(), z)) {
                    beginEdgeAttempt(from, x, from.getY(), z, PathEdgeDebugType.BLOCK_BREAKING);
                    var breakableSameLevel = tryCreateSameLevelBlockBreakingGroundNode(from, x, from.getY(), z, dx, dz);
                    if (breakableSameLevel != null && hasMovementClearance(from, breakableSameLevel, dx, dz)) {
                        finishEdgeAttempt(true);
                        count = appendNeighbor(
                            neighbors,
                            count,
                            previous,
                            markMovementFeatureUsed(
                                breakableSameLevel,
                                dx,
                                dz,
                                PathfindingFeature.SAME_LEVEL_MOVEMENT
                            )
                        );
                    } else {
                        finishEdgeAttempt(false);
                    }
                }
            }
        }

        if (features.stepUp()) {
            for (int stepUp = 1; stepUp <= config.getMaxStepHeight(); stepUp++) {
                var y = from.getY() + stepUp;

                if (isParentNode(previous, x, y, z, TerrainType.GROUND, PathPosture.STANDING)) {
                    markFeatureUsed(PathfindingFeature.PARENT_EDGE_PRUNING);
                    continue;
                }

                beginEdgeAttempt(from, x, y, z, PathEdgeDebugType.STEP_UP);
                var steppedUp = tryCreateGroundNode(x, y, z);

                if (steppedUp != null && hasMovementClearance(from, steppedUp, dx, dz)) {
                    finishEdgeAttempt(true);
                    count = appendNeighbor(
                        neighbors,
                        count,
                        previous,
                        markMovementFeatureUsed(steppedUp, dx, dz, PathfindingFeature.STEP_UP)
                    );
                } else {
                    finishEdgeAttempt(false);

                    // Oct 18: a blocked single step up can be DUG, so a mob that breaks blocks tunnels a staircase.
                    if (stepUp == 1) {
                        var dug = tryCreateStepUpBlockBreakingGroundNode(from, x, y, z, dx, dz);

                        if (dug != null) {
                            count = appendNeighbor(
                                neighbors,
                                count,
                                previous,
                                markMovementFeatureUsed(dug, dx, dz, PathfindingFeature.STEP_UP)
                            );
                        }
                    }
                }
            }
        }

        if (features.stepDown()) {
            var stepDownScan = findStepDownLanding(from, x, z);

            if (stepDownScan.hasCandidate()) {
                if (isParentNode(previous, x, stepDownScan.y(), z, TerrainType.GROUND, PathPosture.STANDING)) {
                    markFeatureUsed(PathfindingFeature.PARENT_EDGE_PRUNING);
                    return appendNeighbor(neighbors, count, previous, findWaterEntryNeighbor(from, previous, dx, dz));
                }

                beginEdgeAttempt(from, x, stepDownScan.y(), z, PathEdgeDebugType.STEP_DOWN);
                var candidate = tryCreateStepDownGroundNode(x, stepDownScan.y(), z);
                var steppedDown = candidate.node();

                if (steppedDown == null) {
                    finishEdgeAttempt(false);
                } else if (features.dropDownOpenings() && requiresDropOpening(from, steppedDown)) {
                    finishEdgeAttempt(false);
                } else if (hasMovementClearance(from, steppedDown, dx, dz)) {
                    finishEdgeAttempt(true);
                    count = appendNeighbor(
                        neighbors,
                        count,
                        previous,
                        markMovementFeatureUsed(steppedDown, dx, dz, PathfindingFeature.STEP_DOWN)
                    );
                } else {
                    finishEdgeAttempt(false);
                }
            }
        }

        return appendNeighbor(neighbors, count, previous, findWaterEntryNeighbor(from, previous, dx, dz));
    }

    private StepDownLandingScan findStepDownLanding(PathNode from, int x, int z) {
        if (usesSearchCaching()) {
            markFeatureUsed(PathfindingFeature.SEARCH_CACHING);

            var key = packBlockKey(x, from.getY(), z);

            if (stepDownLandingScanCache.containsKey(key)) {
                return decodeStepDownLandingScan(stepDownLandingScanCache.get(key));
            }

            var scan = findStepDownLandingUncached(from, x, z);
            stepDownLandingScanCache.put(key, encodeStepDownLandingScan(scan));

            return scan;
        }

        return findStepDownLandingUncached(from, x, z);
    }

    private StepDownLandingScan findStepDownLandingUncached(PathNode from, int x, int z) {
        for (int stepDown = 1; stepDown <= config.getMaxFallDistance(); stepDown++) {
            var y = from.getY() - stepDown;

            if (hasNodeSupport(x, y, z)) {
                return StepDownLandingScan.landing(y);
            }

            if (!isStepDownFallPassable(x, y, z)) {
                return StepDownLandingScan.blocked(y);
            }
        }

        return StepDownLandingScan.noLanding();
    }

    private int appendNeighbor(PathNode[] neighbors, int count, @Nullable PathNode neighbor) {
        if (neighbor == null || count >= neighbors.length) {
            return count;
        }

        // Nov 10 - a cell this mob tried to get into and could not (see setAvoidedCells): leave it out of the route.
        var avoided = avoidedCells;

        if (
            avoided != null && java.util.Arrays.binarySearch(
                avoided,
                BlockPos.asLong(neighbor.getX(), neighbor.getY(), neighbor.getZ())
            ) >= 0
        ) {
            return count;
        }

        neighbors[count++] = neighbor;
        return count;
    }

    private int appendNeighbor(
        PathNode[] neighbors,
        int count,
        @Nullable PathNode previous,
        @Nullable PathNode neighbor
    ) {
        if (isParentCandidate(previous, neighbor)) {
            markFeatureUsed(PathfindingFeature.PARENT_EDGE_PRUNING);
            return count;
        }

        return appendNeighbor(neighbors, count, neighbor);
    }

    private @Nullable PathNode findDropOpeningNeighbor(PathNode from, @Nullable PathNode previous, int dx, int dz) {
        var horizontalDistance = dropOpeningHorizontalDistance();
        var x = from.getX() + dx * horizontalDistance;
        var z = from.getZ() + dz * horizontalDistance;

        var dropOpeningScan = findDropOpeningLanding(from, x, z);

        if (!dropOpeningScan.hasCandidate()) {
            return null;
        }

        var y = dropOpeningScan.y();

        if (isParentNode(previous, x, y, z, TerrainType.GROUND, PathPosture.STANDING)) {
            markFeatureUsed(PathfindingFeature.PARENT_EDGE_PRUNING);
            return null;
        }

        beginEdgeAttempt(from, x, y, z, PathEdgeDebugType.DROP_OPENING);
        var candidate = tryCreateStepDownGroundNode(x, y, z);
        var landing = candidate.node();

        if (landing == null) {
            finishEdgeAttempt(false);
            return null;
        }

        if (!hasDropDownTransitionClearance(from, landing, dx, dz)) {
            finishEdgeAttempt(false);
            return null;
        }

        landing.setPendingDropEntryWaypoint(nodeCenterX(landing.getX()), from.getY(), nodeCenterZ(landing.getZ()));
        markFeatureUsed(PathfindingFeature.DROP_DOWN_OPENINGS);
        finishEdgeAttempt(true);

        return landing;
    }

    private StepDownLandingScan findDropOpeningLanding(PathNode from, int x, int z) {
        if (usesSearchCaching()) {
            markFeatureUsed(PathfindingFeature.SEARCH_CACHING);

            var key = packBlockKey(x, from.getY(), z);

            if (dropOpeningLandingScanCache.containsKey(key)) {
                return decodeStepDownLandingScan(dropOpeningLandingScanCache.get(key));
            }

            var scan = findDropOpeningLandingUncached(from, x, z);
            dropOpeningLandingScanCache.put(key, encodeStepDownLandingScan(scan));

            return scan;
        }

        return findDropOpeningLandingUncached(from, x, z);
    }

    private StepDownLandingScan findDropOpeningLandingUncached(PathNode from, int x, int z) {
        var firstDropDistance = Math.max(1, config.getMaxStepHeight() + 1);

        for (var dropDistance = firstDropDistance; dropDistance <= config.getMaxFallDistance(); dropDistance++) {
            var y = from.getY() - dropDistance;

            if (hasNodeSupport(x, y, z)) {
                return StepDownLandingScan.landing(y);
            }

            if (!isStepDownFallPassable(x, y, z)) {
                return StepDownLandingScan.blocked(y);
            }
        }

        return StepDownLandingScan.noLanding();
    }

    private PathNode markMovementFeatureUsed(PathNode node, int dx, int dz, PathfindingFeature feature) {
        markFeatureUsed(feature);

        if (dx != 0 && dz != 0) {
            markFeatureUsed(PathfindingFeature.DIAGONAL_MOVEMENT);
        }

        return node;
    }

    private @Nullable PathNode findWaterEntryNeighbor(PathNode from, @Nullable PathNode previous, int dx, int dz) {
        if (!usesWaterEntry()) {
            return null;
        }

        var x = from.getX() + dx;
        var z = from.getZ() + dz;
        var sameLevel = tryWaterEntryNeighbor(from, previous, x, from.getY(), z, dx, dz);

        if (sameLevel != null) {
            return sameLevel;
        }

        for (var stepDown = 1; stepDown <= config.getMaxFallDistance(); stepDown++) {
            var y = from.getY() - stepDown;
            var steppedDown = tryWaterEntryNeighbor(
                from,
                previous,
                x,
                y,
                z,
                dx,
                dz
            );

            if (steppedDown != null) {
                return steppedDown;
            }

            if (isWaterEntryFallBlocked(x, y, z)) {
                break;
            }
        }

        for (var stepUp = 1; stepUp <= config.getMaxStepHeight(); stepUp++) {
            var steppedUp = tryWaterEntryNeighbor(
                from,
                previous,
                x,
                from.getY() + stepUp,
                z,
                dx,
                dz
            );

            if (steppedUp != null) {
                return steppedUp;
            }
        }

        return null;
    }

    private @Nullable PathNode tryWaterEntryNeighbor(
        PathNode from,
        @Nullable PathNode previous,
        int x,
        int y,
        int z,
        int dx,
        int dz
    ) {
        if (isParentNode(previous, x, y, z, TerrainType.WATER, waterPosture())) {
            markFeatureUsed(PathfindingFeature.PARENT_EDGE_PRUNING);
            return null;
        }

        if (!hasWaterEntryCandidateFootprint(x, y, z)) {
            return null;
        }

        return tryWaterMovementNeighbor(from, x, y, z, dx, dz, PathfindingFeature.WATER_ENTRY);
    }

    private PathNode markWaterMovementFeatureUsed(PathNode node, int dx, int dz, PathfindingFeature feature) {
        markFeatureUsed(PathfindingFeature.WATER_PATHFINDING);
        markFeatureUsed(feature);

        if (dx != 0 && dz != 0) {
            markFeatureUsed(PathfindingFeature.DIAGONAL_MOVEMENT);
        }

        return node;
    }

    private boolean requiresDropOpening(PathNode from, PathNode to) {
        return from.getY() - to.getY() > config.getMaxStepHeight();
    }

    private boolean hasDropDownTransitionClearance(PathNode from, PathNode to, int dx, int dz) {
        if (!isDropEntryApproachClear(from, to)) {
            reject(PathRejectionReason.DROP_OPENING_BLOCKED, to.getX(), to.getY(), to.getZ());
            return false;
        }

        if (!isDropOpeningClear(to.getX(), from.getY(), to.getZ(), to.getY(), to.getPosture())) {
            reject(PathRejectionReason.DROP_OPENING_BLOCKED, to.getX(), to.getY(), to.getZ());
            return false;
        }

        return hasMovementClearance(from, to, dx, dz);
    }

    private boolean isDropEntryApproachClear(PathNode from, PathNode to) {
        var startX = nodeCenterX(from.getX());
        var startZ = nodeCenterZ(from.getZ());
        var endX = nodeCenterX(to.getX());
        var endZ = nodeCenterZ(to.getZ());
        var dx = endX - startX;
        var dz = endZ - startZ;
        var distance = Math.sqrt(dx * dx + dz * dz);
        var sampleCount = Math.max(1, (int) Math.ceil(distance / DROP_ENTRY_APPROACH_SAMPLE_INTERVAL));
        var entityWidth = entityWidth();
        var entityHeight = movementHeight(from, to);

        for (var i = 1; i <= sampleCount; i++) {
            var progress = i / (double) sampleCount;
            var centerX = startX + dx * progress;
            var centerZ = startZ + dz * progress;

            if (!isEntityBoxClear(centerX, from.getY(), centerZ, entityWidth, entityHeight)) {
                return false;
            }
        }

        return true;
    }

    private boolean isDropOpeningClear(int x, int topY, int z, int landingY, PathPosture posture) {
        for (var y = topY; y > landingY; y--) {
            if (!hasDropVolumeClearance(x, y, z, posture) || hasDropSupportAt(x, y, z)) {
                return false;
            }
        }

        return true;
    }

    private boolean hasDropVolumeClearance(int x, int y, int z, PathPosture posture) {
        if (!usesEntityHitboxClearance(posture)) {
            return isFeetOpen(x, y, z);
        }

        markEntityBoxClearanceUsed(posture);

        return isEntityBoxClear(nodeCenterX(x), y, nodeCenterZ(z), entityWidth(), entityHeight(posture));
    }

    private boolean hasDropSupportAt(int x, int supportTopY, int z) {
        var supportSize = usesFootprintClearance() ? footprintCellWidth() : 1;

        if (usesFootprintScanCaching()) {
            return cachedFootprintBoolean(
                dropSupportCache,
                x,
                supportTopY,
                z,
                () -> hasDropSupportAtUncached(x, supportTopY, z, supportSize)
            );
        }

        return hasDropSupportAtUncached(x, supportTopY, z, supportSize);
    }

    private boolean hasDropSupportAtUncached(int x, int supportTopY, int z, int supportSize) {
        for (var supportX = x; supportX < x + supportSize; supportX++) {
            for (var supportZ = z; supportZ < z + supportSize; supportZ++) {
                if (hasSupportAtTop(supportX, supportTopY, supportZ)) {
                    return true;
                }
            }
        }

        return false;
    }

    private boolean hasMovementClearance(PathNode from, PathNode to, int dx, int dz) {
        if (
            features.horizontalDiagonalClearance()
                && dx != 0
                && dz != 0
        ) {
            markFeatureUsed(PathfindingFeature.HORIZONTAL_DIAGONAL_CLEARANCE);

            if (hasHorizontalFullBlockDiagonalCorner(from, to, dx, dz)) {
                reject(PathRejectionReason.DIAGONAL_CORNER_BLOCKED, to.getX(), to.getY(), to.getZ());
                return false;
            }
        }

        if (
            features.verticalDiagonalClearance()
                && isVerticalDiagonalTransition(from, to, dx, dz)
        ) {
            markFeatureUsed(PathfindingFeature.VERTICAL_DIAGONAL_CLEARANCE);

            if (hasVerticalFullBlockDiagonalCorner(from, to, dx, dz)) {
                reject(PathRejectionReason.DIAGONAL_CORNER_BLOCKED, to.getX(), to.getY(), to.getZ());
                return false;
            }
        }

        if (
            features.diagonalSweptShapeClearance()
                && isSameLevelHorizontalDiagonalMovement(from, to, dx, dz)
        ) {
            markFeatureUsed(PathfindingFeature.DIAGONAL_SWEPT_SHAPE_CLEARANCE);

            if (hasSweptDiagonalCollision(from, to, movementAllowsLiquids(from, to))) {
                reject(PathRejectionReason.DIAGONAL_CORNER_BLOCKED, to.getX(), to.getY(), to.getZ());
                return false;
            }
        }

        if (!hasSteppedFootprintTransitionClearance(from, to)) {
            reject(PathRejectionReason.NO_CLEARANCE, to.getX(), to.getY(), to.getZ());
            return false;
        }

        return true;
    }

    private boolean movementAllowsLiquids(PathNode from, PathNode to) {
        return from.getTerrainType() == TerrainType.WATER || to.getTerrainType() == TerrainType.WATER;
    }

    private boolean isVerticalDiagonalTransition(PathNode from, PathNode to, int dx, int dz) {
        return from.getY() != to.getY()
            && (dx != 0 || dz != 0);
    }

    private boolean hasHorizontalFullBlockDiagonalCorner(PathNode from, PathNode to, int dx, int dz) {
        var entityHeight = movementHeight(from, to);
        var minFeetY = Math.min(from.getY(), to.getY());
        var maxHeadY = Math.max(from.getY(), to.getY()) + entityHeight;
        var bodyMinY = (int) Math.floor(minFeetY);
        var bodyMaxY = (int) Math.floor(maxHeadY - COLLISION_EPSILON);
        var cornerMaxY = (int) Math.floor(maxHeadY + COLLISION_EPSILON);
        var verticalCornerSpan = Math.max(1, (int) Math.ceil(entityHeight));
        var sideAX = from.getX() + dx;
        var sideAZ = from.getZ();
        var sideBX = from.getX();
        var sideBZ = from.getZ() + dz;

        for (var sideAY = bodyMinY; sideAY <= cornerMaxY; sideAY++) {
            if (!isFullCollisionBlock(sideAX, sideAY, sideAZ)) {
                continue;
            }

            var minSideBY = Math.max(bodyMinY, sideAY - verticalCornerSpan);
            var maxSideBY = Math.min(cornerMaxY, sideAY + verticalCornerSpan);

            for (var sideBY = minSideBY; sideBY <= maxSideBY; sideBY++) {
                if (
                    isVerticalCardinalCorner(bodyMinY, bodyMaxY, sideAY, sideBY)
                        && isFullCollisionBlock(sideBX, sideBY, sideBZ)
                ) {
                    return true;
                }
            }
        }

        return false;
    }

    private boolean hasVerticalFullBlockDiagonalCorner(PathNode from, PathNode to, int dx, int dz) {
        return hasAxisAlignedVerticalFullBlockCorner(from, to, dx, dz)
            || (dx != 0 && dz != 0 && hasTopHorizontalAxisFullBlockCorner(from, to, dx, dz));
    }

    private boolean hasAxisAlignedVerticalFullBlockCorner(PathNode from, PathNode to, int dx, int dz) {
        if ((dx == 0) == (dz == 0)) {
            return false;
        }

        // Reject X/Y or Z/Y corner cuts such as BX/AB, where the two full blocks pinch the diagonal descent/ascent.
        var low = from.getY() < to.getY() ? from : to;
        var high = from.getY() < to.getY() ? to : from;
        var footprintWidth = footprintCellWidth();

        if (dx != 0) {
            return hasAxisAlignedVerticalXFullBlockCorner(low, high, footprintWidth);
        }

        return hasAxisAlignedVerticalZFullBlockCorner(low, high, footprintWidth);
    }

    private boolean hasAxisAlignedVerticalXFullBlockCorner(PathNode low, PathNode high, int footprintWidth) {
        var lowCeilingX = low.getX() < high.getX() ? low.getX() : low.getX() + footprintWidth - 1;
        var highFloorX = high.getX() > low.getX() ? high.getX() + footprintWidth - 1 : high.getX();
        var minZ = Math.max(low.getZ(), high.getZ());
        var maxZ = Math.min(low.getZ() + footprintWidth - 1, high.getZ() + footprintWidth - 1);

        for (var y = low.getY(); y < high.getY(); y++) {
            for (var z = minZ; z <= maxZ; z++) {
                if (hasAxisAlignedVerticalCornerPair(lowCeilingX, y + 1, z, highFloorX, y, z)) {
                    return true;
                }
            }
        }

        return false;
    }

    private boolean hasAxisAlignedVerticalZFullBlockCorner(PathNode low, PathNode high, int footprintWidth) {
        var lowCeilingZ = low.getZ() < high.getZ() ? low.getZ() : low.getZ() + footprintWidth - 1;
        var highFloorZ = high.getZ() > low.getZ() ? high.getZ() + footprintWidth - 1 : high.getZ();
        var minX = Math.max(low.getX(), high.getX());
        var maxX = Math.min(low.getX() + footprintWidth - 1, high.getX() + footprintWidth - 1);

        for (var y = low.getY(); y < high.getY(); y++) {
            for (var x = minX; x <= maxX; x++) {
                if (hasAxisAlignedVerticalCornerPair(x, y + 1, lowCeilingZ, x, y, highFloorZ)) {
                    return true;
                }
            }
        }

        return false;
    }

    private boolean hasAxisAlignedVerticalCornerPair(
        int lowCeilingX,
        int lowCeilingY,
        int lowCeilingZ,
        int highFloorX,
        int highFloorY,
        int highFloorZ
    ) {
        if (
            !isFullCollisionBlock(lowCeilingX, lowCeilingY, lowCeilingZ)
                || !isFullCollisionBlock(highFloorX, highFloorY, highFloorZ)
        ) {
            return false;
        }

        recordBlockingBlock(lowCeilingX, lowCeilingY, lowCeilingZ, PathRejectionReason.DIAGONAL_CORNER_BLOCKED);
        recordBlockingBlock(highFloorX, highFloorY, highFloorZ, PathRejectionReason.DIAGONAL_CORNER_BLOCKED);
        return true;
    }

    private boolean hasTopHorizontalAxisFullBlockCorner(PathNode from, PathNode to, int dx, int dz) {
        if (dx == 0 && dz == 0) {
            return false;
        }

        var entityHeight = movementHeight(from, to);
        var minFeetY = Math.min(from.getY(), to.getY());
        var maxHeadY = Math.max(from.getY(), to.getY()) + entityHeight;
        var bodyMinY = (int) Math.floor(minFeetY);
        var bodyMaxY = (int) Math.floor(maxHeadY - COLLISION_EPSILON);
        var minTopY = (int) Math.floor(Math.min(from.getY(), to.getY()) + entityHeight + COLLISION_EPSILON);
        var maxTopY = (int) Math.floor(maxHeadY + COLLISION_EPSILON);

        if (!hasFullBlockAtTopFace(from, to, minTopY, maxTopY)) {
            return false;
        }

        for (var sideY = bodyMinY; sideY <= bodyMaxY; sideY++) {
            if (
                (dx != 0 && hasFullBlockAtHorizontalXFace(from, to, dx, sideY))
                    || (dz != 0 && hasFullBlockAtHorizontalZFace(from, to, dz, sideY))
            ) {
                return true;
            }
        }

        return false;
    }

    private boolean hasFullBlockAtTopFace(PathNode from, PathNode to, int minY, int maxY) {
        var footprintWidth = footprintCellWidth();
        var minX = Math.min(from.getX(), to.getX());
        var minZ = Math.min(from.getZ(), to.getZ());
        var maxX = Math.max(from.getX(), to.getX()) + footprintWidth - 1;
        var maxZ = Math.max(from.getZ(), to.getZ()) + footprintWidth - 1;

        for (var y = minY; y <= maxY; y++) {
            for (var x = minX; x <= maxX; x++) {
                for (var z = minZ; z <= maxZ; z++) {
                    if (isFullCollisionBlock(x, y, z)) {
                        return true;
                    }
                }
            }
        }

        return false;
    }

    private boolean hasFullBlockAtHorizontalXFace(PathNode from, PathNode to, int dx, int y) {
        var footprintWidth = footprintCellWidth();
        var sideX = dx > 0 ? from.getX() + footprintWidth : from.getX() - 1;
        var minZ = Math.min(from.getZ(), to.getZ());
        var maxZ = Math.max(from.getZ(), to.getZ()) + footprintWidth - 1;

        for (var z = minZ; z <= maxZ; z++) {
            if (isFullCollisionBlock(sideX, y, z)) {
                return true;
            }
        }

        return false;
    }

    private boolean hasFullBlockAtHorizontalZFace(PathNode from, PathNode to, int dz, int y) {
        var footprintWidth = footprintCellWidth();
        var sideZ = dz > 0 ? from.getZ() + footprintWidth : from.getZ() - 1;
        var minX = Math.min(from.getX(), to.getX());
        var maxX = Math.max(from.getX(), to.getX()) + footprintWidth - 1;

        for (var x = minX; x <= maxX; x++) {
            if (isFullCollisionBlock(x, y, sideZ)) {
                return true;
            }
        }

        return false;
    }

    private boolean isVerticalCardinalCorner(int bodyMinY, int bodyMaxY, int firstY, int secondY) {
        return isBodyOverlappingY(bodyMinY, bodyMaxY, firstY) || isBodyOverlappingY(bodyMinY, bodyMaxY, secondY);
    }

    private boolean isBodyOverlappingY(int bodyMinY, int bodyMaxY, int y) {
        return y >= bodyMinY && y <= bodyMaxY;
    }

    private boolean isFullCollisionBlock(int x, int y, int z) {
        if (usesSearchCaching()) {
            return cachedBlockBoolean(fullCollisionBlockCache, x, y, z, () -> isFullCollisionBlockUncached(x, y, z));
        }

        return isFullCollisionBlockUncached(x, y, z);
    }

    private boolean isFullCollisionBlockUncached(int x, int y, int z) {
        var state = blockAccessor.getBlockState(x, y, z);

        return blockAccessor.isCollisionShapeFullBlock(state, x, y, z);
    }

    private boolean hasSteppedFootprintTransitionClearance(PathNode from, PathNode to) {
        if (to.getTerrainType() == TerrainType.WATER) {
            return true;
        }

        if (!usesSteppedFootprintSupport()) {
            return true;
        }

        var verticalDistance = Math.abs(to.getY() - from.getY());
        if (verticalDistance == 0 || verticalDistance > config.getMaxStepHeight()) {
            return true;
        }

        markFeatureUsed(PathfindingFeature.STEPPED_FOOTPRINT_SUPPORT);

        return isSteppedFootprintTransitionClear(from, to);
    }

    private boolean isSteppedFootprintTransitionClear(PathNode from, PathNode to) {
        var startX = nodeCenterX(from.getX());
        var startZ = nodeCenterZ(from.getZ());
        var endX = nodeCenterX(to.getX());
        var endZ = nodeCenterZ(to.getZ());
        var feetY = Math.max(from.getY(), to.getY());
        var dx = endX - startX;
        var dz = endZ - startZ;
        var distance = Math.sqrt(dx * dx + dz * dz);
        var sampleCount = Math.max(1, (int) Math.ceil(distance / STEPPED_TRANSITION_SAMPLE_INTERVAL));
        var entityWidth = entityWidth();
        var entityHeight = movementHeight(from, to);
        var allowLiquids = movementAllowsLiquids(from, to);

        for (var i = 1; i <= sampleCount; i++) {
            var progress = i / (double) sampleCount;
            var centerX = startX + dx * progress;
            var centerZ = startZ + dz * progress;

            if (
                !isEntityBoxClear(centerX, feetY, centerZ, entityWidth, entityHeight, allowLiquids)
                    || !hasAnySteppedFootprintSupport(centerX, feetY, centerZ)
            ) {
                return false;
            }
        }

        return true;
    }

    private boolean isSameLevelHorizontalDiagonalMovement(PathNode from, PathNode to, int dx, int dz) {
        return dx != 0
            && dz != 0
            && from.getY() == to.getY();
    }

    private boolean hasSweptDiagonalCollision(PathNode from, PathNode to, boolean allowLiquids) {
        var startX = nodeCenterX(from.getX());
        var startY = from.getY();
        var startZ = nodeCenterZ(from.getZ());
        var endX = nodeCenterX(to.getX());
        var endY = to.getY();
        var endZ = nodeCenterZ(to.getZ());
        var dx = endX - startX;
        var dy = endY - startY;
        var dz = endZ - startZ;
        var entityWidth = entityWidth();
        var entityHeight = movementHeight(from, to);
        var startBox = entityBox(startX, startY, startZ, entityWidth, entityHeight);
        var endBox = entityBox(endX, endY, endZ, entityWidth, entityHeight);
        var sweepBounds = startBox.minmax(endBox);

        var minX = (int) Math.floor(sweepBounds.minX);
        var minY = (int) Math.floor(sweepBounds.minY);
        var minZ = (int) Math.floor(sweepBounds.minZ);
        var maxX = (int) Math.floor(sweepBounds.maxX - COLLISION_EPSILON);
        var maxY = (int) Math.floor(sweepBounds.maxY - COLLISION_EPSILON);
        var maxZ = (int) Math.floor(sweepBounds.maxZ - COLLISION_EPSILON);

        for (var x = minX; x <= maxX; x++) {
            for (var y = minY; y <= maxY; y++) {
                for (var z = minZ; z <= maxZ; z++) {
                    var state = blockAccessor.getBlockState(x, y, z);

                    if (isDoorPassable(state) || blockAccessor.isClimbable(state)) {
                        continue;
                    }

                    if (blockAccessor.isLiquid(state) && (!allowLiquids || !blockAccessor.isWater(state))) {
                        return true;
                    }

                    var shape = blockAccessor.getCollisionShape(state, x, y, z);

                    if (shape.isEmpty()) {
                        continue;
                    }

                    var blockPos = new BlockPos(x, y, z);

                    for (var blockBox : shape.toAabbs()) {
                        if (sweptAabbIntersects(startBox, dx, dy, dz, blockBox.move(blockPos))) {
                            return true;
                        }
                    }
                }
            }
        }

        return false;
    }

    private boolean sweptAabbIntersects(AABB movingBox, double dx, double dy, double dz, AABB staticBox) {
        if (movingBox.intersects(staticBox)) {
            return true;
        }

        var xSweep = sweepAxis(movingBox.minX, movingBox.maxX, staticBox.minX, staticBox.maxX, dx);
        if (xSweep == null) {
            return false;
        }

        var ySweep = sweepAxis(movingBox.minY, movingBox.maxY, staticBox.minY, staticBox.maxY, dy);
        if (ySweep == null) {
            return false;
        }

        var zSweep = sweepAxis(movingBox.minZ, movingBox.maxZ, staticBox.minZ, staticBox.maxZ, dz);
        if (zSweep == null) {
            return false;
        }

        var entryTime = Math.max(xSweep.entryTime(), Math.max(ySweep.entryTime(), zSweep.entryTime()));
        var exitTime = Math.min(xSweep.exitTime(), Math.min(ySweep.exitTime(), zSweep.exitTime()));

        return entryTime <= exitTime
            && exitTime >= -COLLISION_EPSILON
            && entryTime <= 1.0d + COLLISION_EPSILON;
    }

    private @Nullable AxisSweep sweepAxis(
        double movingMin,
        double movingMax,
        double staticMin,
        double staticMax,
        double delta
    ) {
        if (Math.abs(delta) <= COLLISION_EPSILON) {
            if (movingMax <= staticMin + COLLISION_EPSILON || movingMin >= staticMax - COLLISION_EPSILON) {
                return null;
            }

            return AxisSweep.ALWAYS_OVERLAPPING;
        }

        if (delta > 0.0d) {
            return new AxisSweep(
                (staticMin - movingMax) / delta,
                (staticMax - movingMin) / delta
            );
        }

        return new AxisSweep(
            (staticMax - movingMin) / delta,
            (staticMin - movingMax) / delta
        );
    }

    private record AxisSweep(
        double entryTime,
        double exitTime
    ) {

        private static final AxisSweep ALWAYS_OVERLAPPING = new AxisSweep(
            Double.NEGATIVE_INFINITY,
            Double.POSITIVE_INFINITY
        );
    }

    private record EntityBoxClearanceKey(
        long centerX,
        long feetY,
        long centerZ,
        long entityWidth,
        long entityHeight,
        boolean allowLiquids
    ) {}

    private record FootprintScanKey(
        long centerX,
        long feetY,
        long centerZ,
        boolean requireNominalSupport
    ) {}

    private record StepDownLandingScan(
        int y,
        int type
    ) {

        private static StepDownLandingScan noLanding() {
            return new StepDownLandingScan(Integer.MIN_VALUE, STEP_DOWN_SCAN_NO_LANDING);
        }

        private static StepDownLandingScan landing(int y) {
            return new StepDownLandingScan(y, STEP_DOWN_SCAN_LANDING);
        }

        private static StepDownLandingScan blocked(int y) {
            return new StepDownLandingScan(y, STEP_DOWN_SCAN_BLOCKED);
        }

        private boolean hasCandidate() {
            return type != STEP_DOWN_SCAN_NO_LANDING;
        }
    }

    private record GroundCandidate(
        @Nullable PathNode node,
        boolean blocksFurtherStepDown
    ) {

        private static GroundCandidate accepted(PathNode node) {
            return new GroundCandidate(node, false);
        }

        private static GroundCandidate openUnsupported() {
            return new GroundCandidate(null, false);
        }

        private static GroundCandidate blocked() {
            return new GroundCandidate(null, true);
        }
    }

    private record BlockBreakCandidate(
        PathBlockBreakPlan plan,
        float costMalus
    ) {}

    private boolean isEntityBoxClear(double centerX, double feetY, double centerZ, double entityWidth, double entityHeight) {
        return isEntityBoxClear(centerX, feetY, centerZ, entityWidth, entityHeight, false);
    }

    private boolean isEntityBoxClear(
        double centerX,
        double feetY,
        double centerZ,
        double entityWidth,
        double entityHeight,
        boolean allowLiquids
    ) {
        if (usesSearchCaching()) {
            markFeatureUsed(PathfindingFeature.SEARCH_CACHING);

            var key = new EntityBoxClearanceKey(
                Double.doubleToLongBits(centerX),
                Double.doubleToLongBits(feetY),
                Double.doubleToLongBits(centerZ),
                Double.doubleToLongBits(entityWidth),
                Double.doubleToLongBits(entityHeight),
                allowLiquids
            );
            var cached = entityBoxClearanceCache.get(key);

            if (cached != null) {
                return cached;
            }

            var clear = isEntityBoxClearUncached(centerX, feetY, centerZ, entityWidth, entityHeight, allowLiquids);
            entityBoxClearanceCache.put(key, clear);

            return clear;
        }

        return isEntityBoxClearUncached(centerX, feetY, centerZ, entityWidth, entityHeight, allowLiquids);
    }

    private boolean isEntityBoxClearUncached(
        double centerX,
        double feetY,
        double centerZ,
        double entityWidth,
        double entityHeight,
        boolean allowLiquids
    ) {
        var entityBox = entityBox(centerX, feetY, centerZ, entityWidth, entityHeight);

        var minX = (int) Math.floor(entityBox.minX);
        var minY = (int) Math.floor(entityBox.minY);
        var minZ = (int) Math.floor(entityBox.minZ);
        var maxX = (int) Math.floor(entityBox.maxX - COLLISION_EPSILON);
        var maxY = (int) Math.floor(entityBox.maxY - COLLISION_EPSILON);
        var maxZ = (int) Math.floor(entityBox.maxZ - COLLISION_EPSILON);

        // 🚨 Nov 12 - A FENCE IS A BLOCK AND A HALF TALL. Its collision reaches half a block up into the block ABOVE
        // it, and so does a wall's and a closed gate's. Only the blocks the body itself is in were read here, so the
        // space over a fence looked empty: somewhere to stand, to climb through, to hop onto - with half a block of
        // fence in it. The row under the body is read too, for those blocks alone.
        // Nov 12 - a mob that fences and fence gates do not stop (ThinBarrierPasser; the large xenomorph castes) is
        // planned for as if they were not there: config.canWalkOverFences(), which until now nothing read.
        var passesFences = config.canWalkOverFences();

        for (var x = minX; x <= maxX; x++) {
            for (var z = minZ; z <= maxZ; z++) {
                var below = blockAccessor.getBlockState(x, minY - 1, z);

                if (!isTallerThanItsBlock(below) || (passesFences && isFenceOrGate(below))) {
                    continue;
                }

                for (var box : blockAccessor.getCollisionShape(below, x, minY - 1, z).toAabbs()) {
                    if (box.maxY > 1.0 && entityBox.intersects(box.move(x, minY - 1, z))) {
                        recordClearanceBox(entityBox, PathRejectionReason.NO_CLEARANCE);
                        recordBlockingBlock(x, minY - 1, z, PathRejectionReason.NO_CLEARANCE);
                        return false;
                    }
                }
            }
        }

        for (var x = minX; x <= maxX; x++) {
            for (var y = minY; y <= maxY; y++) {
                for (var z = minZ; z <= maxZ; z++) {
                    var state = blockAccessor.getBlockState(x, y, z);

                    if (isDoorPassable(state) || blockAccessor.isClimbable(state)) {
                        continue;
                    }

                    if (passesFences && isFenceOrGate(state)) {
                        continue;
                    }

                    if (blockAccessor.isLiquid(state) && (!allowLiquids || !blockAccessor.isWater(state))) {
                        recordClearanceBox(entityBox, PathRejectionReason.NO_CLEARANCE);
                        recordBlockingBlock(x, y, z, PathRejectionReason.NO_CLEARANCE);
                        return false;
                    }

                    var shape = blockAccessor.getCollisionShape(state, x, y, z);

                    if (shape.isEmpty()) {
                        continue;
                    }

                    var blockPos = new BlockPos(x, y, z);

                    for (var blockBox : shape.toAabbs()) {
                        if (blockBox.move(blockPos).intersects(entityBox)) {
                            recordClearanceBox(entityBox, PathRejectionReason.NO_CLEARANCE);
                            recordBlockingBlock(x, y, z, PathRejectionReason.NO_CLEARANCE);
                            return false;
                        }
                    }
                }
            }
        }

        return true;
    }

    private AABB entityBox(double centerX, double feetY, double centerZ, double entityWidth, double entityHeight) {
        var halfWidth = entityWidth / 2.0d;

        return new AABB(
            centerX - halfWidth,
            feetY,
            centerZ - halfWidth,
            centerX + halfWidth,
            feetY + entityHeight,
            centerZ + halfWidth
        ).deflate(COLLISION_EPSILON, 0.0, COLLISION_EPSILON);
    }

    private double nodeCenterX(int x) {
        return x + nodeCenterOffset();
    }

    private double nodeCenterZ(int z) {
        return z + nodeCenterOffset();
    }

    private double nodeCenterOffset() {
        return entityWidth() / 2.0d;
    }

    private double entityWidth() {
        return Math.max(1.0d, config.getEntityWidth());
    }

    private double entityHeight() {
        return Math.max(1.0d, config.getEntityHeight());
    }

    private double entityHeight(PathPosture posture) {
        if (posture.isCrawling()) {
            return Math.max(1.0d, config.getCrawlConfig().crawlHeight());
        }

        if (posture.isSwimming()) {
            return Math.max(1.0d, config.getWaterConfig().swimHeight());
        }

        return entityHeight();
    }

    private double movementHeight(PathNode from, PathNode to) {
        if (from.requiresCrawling() || to.requiresCrawling()) {
            markFeatureUsed(PathfindingFeature.CRAWL_THROUGH_GAPS);
            return entityHeight(PathPosture.CRAWLING);
        }

        if (from.requiresSwimming() || to.requiresSwimming()) {
            markFeatureUsed(PathfindingFeature.WATER_SWIM_CLEARANCE);
            return entityHeight(PathPosture.SWIMMING);
        }

        return entityHeight();
    }

    private int footprintCellWidth() {
        return Math.max(1, config.getEntityWidth());
    }

    private int dropOpeningHorizontalDistance() {
        return footprintCellWidth();
    }

    private boolean usesFootprintClearance() {
        return features.footprintClearance() && footprintCellWidth() > 1;
    }

    private boolean usesEntityHitboxClearance(PathPosture posture) {
        return posture.isCrawling()
            || posture.isSwimming()
            || usesCrawling()
            || features.entityHitboxClearance()
            || usesFootprintClearance();
    }

    private boolean usesCrawling() {
        return features.crawlThroughGaps() && config.getCrawlConfig().enabled();
    }

    private void markEntityBoxClearanceUsed(PathPosture posture) {
        if (features.entityHitboxClearance()) {
            markFeatureUsed(PathfindingFeature.ENTITY_HITBOX_CLEARANCE);
        }

        if (usesFootprintClearance()) {
            markFeatureUsed(PathfindingFeature.FOOTPRINT_CLEARANCE);
        }

        if (posture.isCrawling()) {
            markFeatureUsed(PathfindingFeature.CRAWL_THROUGH_GAPS);
        }

        if (posture.isSwimming()) {
            markFeatureUsed(PathfindingFeature.WATER_SWIM_CLEARANCE);
        }
    }

    private boolean usesSteppedFootprintSupport() {
        return usesFootprintClearance()
            && features.steppedFootprintSupport()
            && config.getMaxStepHeight() > 0;
    }

    private @Nullable PathNode tryCreateGroundNode(int x, int y, int z) {
        var standing = tryCreateGroundNode(x, y, z, PathPosture.STANDING);

        if (standing != null) {
            return standing;
        }

        if (!usesCrawling()) {
            return null;
        }

        return tryCreateGroundNode(x, y, z, PathPosture.CRAWLING);
    }

    private boolean isStepDownFallPassable(int x, int y, int z) {
        if (hasNodeClearance(x, y, z, PathPosture.STANDING)) {
            return true;
        }

        return usesCrawling() && hasNodeClearance(x, y, z, PathPosture.CRAWLING);
    }

    private @Nullable PathNode tryCreateGroundNode(int x, int y, int z, PathPosture posture) {
        return evaluateGroundCandidate(x, y, z, posture).node();
    }

    private GroundCandidate tryCreateStepDownGroundNode(int x, int y, int z) {
        var standing = evaluateGroundCandidate(x, y, z, PathPosture.STANDING);

        if (standing.node() != null || !usesCrawling()) {
            return standing;
        }

        var crawling = evaluateGroundCandidate(x, y, z, PathPosture.CRAWLING);

        if (crawling.node() != null) {
            return crawling;
        }

        if (!standing.blocksFurtherStepDown() || !crawling.blocksFurtherStepDown()) {
            return GroundCandidate.openUnsupported();
        }

        return GroundCandidate.blocked();
    }

    private GroundCandidate evaluateGroundCandidate(int x, int y, int z, PathPosture posture) {
        if (!snapshotCosts.containsKey(TerrainType.GROUND)) {
            reject(PathRejectionReason.UNSUPPORTED_TERRAIN, x, y, z);
            return GroundCandidate.blocked();
        }

        var supportPrechecked = false;
        if (usesTerrainPrecheck()) {
            var rejectionReason = precheckGroundNodeTerrain(x, y, z);

            if (rejectionReason != null) {
                reject(rejectionReason, x, y, z);
                return groundCandidateForRejection(rejectionReason);
            }

            supportPrechecked = true;
        }

        if (!hasNodeClearance(x, y, z, posture)) {
            reject(PathRejectionReason.NO_CLEARANCE, x, y, z);
            return GroundCandidate.blocked();
        }

        if (!supportPrechecked && !hasNodeSupport(x, y, z)) {
            reject(PathRejectionReason.UNSTABLE_SUPPORT, x, y, z);
            return GroundCandidate.openUnsupported();
        }

        return GroundCandidate.accepted(getOrCreateGroundNode(x, y, z, posture));
    }

    private GroundCandidate groundCandidateForRejection(PathRejectionReason rejectionReason) {
        if (rejectionReason == PathRejectionReason.UNSTABLE_SUPPORT) {
            return GroundCandidate.openUnsupported();
        }

        return GroundCandidate.blocked();
    }

    private @Nullable PathNode tryCreateSameLevelBlockBreakingGroundNode(
        PathNode from,
        int x,
        int y,
        int z,
        int dx,
        int dz
    ) {
        if (currentLevel == null || from.getTerrainType() != TerrainType.GROUND || from.getY() != y) {
            return null;
        }

        if (!isCardinalHorizontalMove(dx, dz)) {
            return null;
        }

        if (!usesGroundBlockBreaking()) {
            reject(PathRejectionReason.BLOCK_BREAK_DISABLED, x, y, z);
            return null;
        }

        if (!hasNodeSupport(x, y, z)) {
            reject(PathRejectionReason.UNSTABLE_SUPPORT, x, y, z);
            return null;
        }

        var posture = PathPosture.STANDING;
        var candidate = memoizedGroundBlockBreakCandidate(x, y, z, posture);

        if (candidate == null || candidate.plan().isEmpty()) {
            return null;
        }

        var node = getOrCreateGroundNode(x, y, z, posture);
        node.setPendingTraversal(candidate.costMalus(), candidate.plan());
        markFeatureUsed(PathfindingFeature.BLOCK_BREAKING);

        return node;
    }

    /**
     * Oct 18 - A STEP UP THAT HAS TO BE DUG. Until now the planner only ever broke blocks on a LEVEL move
     * ({@code tryCreateSameLevelBlockBreakingGroundNode} refuses any change of height), so a mob that breaks blocks
     * could tunnel sideways but never upward: a staircase into a slope was impossible to plan, and a target on a ledge
     * was out of reach. Here the step's own block stays as the floor; what is cleared is the body's space at the higher
     * cell AND the headroom above the current cell, which the body rises through. Every block passes the same break
     * rules as a level dig, and the two together must fit {@code maxBlocksPerEdge}.
     * <p>
     * ⚠ The break-candidate planner answers null both for "nothing in the way" and for "refused" (unbreakable, liquid,
     * over the limit), so each half checks real clearance before reading null as "nothing to break".
     */
    private @Nullable PathNode tryCreateStepUpBlockBreakingGroundNode(PathNode from, int x, int y, int z, int dx, int dz) {
        if (
            currentLevel == null || from.getTerrainType() != TerrainType.GROUND || y != from.getY() + 1
                || !isCardinalHorizontalMove(dx, dz) || !usesGroundBlockBreaking() || !config.isStepUpBlockBreaking()
                || !hasNodeSupport(x, y, z)
        ) {
            return null;
        }

        var posture = PathPosture.STANDING;
        var body = memoizedGroundBlockBreakCandidate(x, y, z, posture);

        if (body == null && !hasNodeClearance(x, y, z, posture)) {
            return null; // something there that may not be broken
        }

        var headroom = memoizedGroundBlockBreakCandidate(from.getX(), y, from.getZ(), posture);

        if (headroom == null && !hasNodeClearance(from.getX(), y, from.getZ(), posture)) {
            return null;
        }

        var blocks = new java.util.LinkedHashSet<BlockPos>();
        var costMalus = 0.0f;

        if (body != null) {
            blocks.addAll(body.plan().blocks());
            costMalus += body.costMalus();
        }

        if (headroom != null) {
            blocks.addAll(headroom.plan().blocks());
            costMalus += headroom.costMalus();
        }

        if (blocks.isEmpty() || blocks.size() > config.getBlockBreakingConfig().maxBlocksPerEdge()) {
            return null;
        }

        var node = getOrCreateGroundNode(x, y, z, posture);
        node.setPendingTraversal(node.getPendingCostMalus() + costMalus, new PathBlockBreakPlan(new ArrayList<>(blocks)));
        markFeatureUsed(PathfindingFeature.BLOCK_BREAKING);

        return node;
    }

    /**
     * Oct 6 - the break decision for a cell, worked out once per search. Without a debug recorder only: with one, every
     * rejection must be recorded where it happens, so the decision is made fresh each time as before.
     */
    private @Nullable BlockBreakCandidate memoizedGroundBlockBreakCandidate(int x, int y, int z, PathPosture posture) {
        if (debugRecorder != null) {
            return collectGroundBlockBreakCandidate(x, y, z, posture);
        }

        var key = BlockPos.asLong(x, y, z);
        var memo = breakCandidateMemo.get(key);

        if (memo != null) {
            return memo == NO_BREAK_CANDIDATE ? null : (BlockBreakCandidate) memo;
        }

        var candidate = collectGroundBlockBreakCandidate(x, y, z, posture);
        breakCandidateMemo.put(key, candidate != null ? candidate : NO_BREAK_CANDIDATE);

        return candidate;
    }

    private boolean isCardinalHorizontalMove(int dx, int dz) {
        return (dx == 0) != (dz == 0);
    }

    private @Nullable BlockBreakCandidate collectGroundBlockBreakCandidate(
        int x,
        int y,
        int z,
        PathPosture posture
    ) {
        var level = currentLevel;

        if (level == null) {
            return null;
        }

        var breakConfig = config.getBlockBreakingConfig();

        if (!usesEntityHitboxClearance(posture)) {
            return collectFeetBlockBreakCandidate(level, breakConfig, x, y, z);
        }

        markEntityBoxClearanceUsed(posture);

        return collectEntityBoxBlockBreakCandidate(
            level,
            breakConfig,
            nodeCenterX(x),
            y,
            nodeCenterZ(z),
            entityWidth(),
            entityHeight(posture),
            x,
            y,
            z
        );
    }

    private @Nullable BlockBreakCandidate collectFeetBlockBreakCandidate(
        LevelReader level,
        PathBlockBreakingConfig breakConfig,
        int x,
        int y,
        int z
    ) {
        var state = blockAccessor.getBlockState(x, y, z);

        if (isDoorPassable(state) || blockAccessor.isClimbable(state)) {
            return null;
        }

        // (review pass) as in collectEntityBoxBlockBreakCandidate.
        if (config.canWalkOverFences() && isFenceOrGate(state)) {
            return null;
        }

        if (blockAccessor.isLiquid(state)) {
            reject(PathRejectionReason.BLOCK_BREAK_LIQUID_BLOCKED, x, y, z);
            return null;
        }

        if (!blockAccessor.isSolid(state)) {
            reject(PathRejectionReason.CANDIDATE_REJECTED, x, y, z);
            return null;
        }

        var pos = new BlockPos(x, y, z);

        if (!breakConfig.canBreak(level, pos, state)) {
            // Oct 6 - working out WHY re-runs the break policy; only a debug recorder wants the answer.
            if (debugRecorder != null) {
                reject(blockBreakRejectionReason(level, pos, state, breakConfig), x, y, z);
            }

            return null;
        }

        return new BlockBreakCandidate(PathBlockBreakPlan.of(pos), breakConfig.costFor(state));
    }

    private @Nullable BlockBreakCandidate collectEntityBoxBlockBreakCandidate(
        LevelReader level,
        PathBlockBreakingConfig breakConfig,
        double centerX,
        double feetY,
        double centerZ,
        double entityWidth,
        double entityHeight,
        int nodeX,
        int nodeY,
        int nodeZ
    ) {
        var entityBox = entityBox(centerX, feetY, centerZ, entityWidth, entityHeight);
        var minX = (int) Math.floor(entityBox.minX);
        var minY = (int) Math.floor(entityBox.minY);
        var minZ = (int) Math.floor(entityBox.minZ);
        var maxX = (int) Math.floor(entityBox.maxX - COLLISION_EPSILON);
        var maxY = (int) Math.floor(entityBox.maxY - COLLISION_EPSILON);
        var maxZ = (int) Math.floor(entityBox.maxZ - COLLISION_EPSILON);
        var blocks = new ArrayList<BlockPos>();
        var costMalus = 0.0f;

        for (var x = minX; x <= maxX; x++) {
            for (var y = minY; y <= maxY; y++) {
                for (var z = minZ; z <= maxZ; z++) {
                    var state = blockAccessor.getBlockState(x, y, z);

                    if (isDoorPassable(state) || blockAccessor.isClimbable(state)) {
                        continue;
                    }

                    // (review pass) not in the way of a mob that fences do not stop: nothing to plan to break, and it
                    // must not use up the count of blocks one step may break.
                    if (config.canWalkOverFences() && isFenceOrGate(state)) {
                        continue;
                    }

                    if (blockAccessor.isLiquid(state)) {
                        reject(PathRejectionReason.BLOCK_BREAK_LIQUID_BLOCKED, nodeX, nodeY, nodeZ);
                        return null;
                    }

                    var shape = blockAccessor.getCollisionShape(state, x, y, z);

                    if (shape.isEmpty()) {
                        continue;
                    }

                    var blockPos = new BlockPos(x, y, z);
                    // Oct 6 - a full cube inside the scanned range always overlaps the body (see isEntityBoxClear).
                    if (
                        shape != net.minecraft.world.phys.shapes.Shapes.block()
                            && !intersectsEntityBox(shape.toAabbs(), blockPos, entityBox)
                    ) {
                        continue;
                    }

                    if (blocks.size() >= breakConfig.maxBlocksPerEdge()) {
                        reject(PathRejectionReason.BLOCK_BREAK_LIMIT_EXCEEDED, nodeX, nodeY, nodeZ);
                        return null;
                    }

                    if (!breakConfig.canBreak(level, blockPos, state)) {
                        if (debugRecorder != null) {
                            reject(blockBreakRejectionReason(level, blockPos, state, breakConfig), nodeX, nodeY, nodeZ);
                        }

                        return null;
                    }

                    blocks.add(blockPos.immutable());
                    costMalus += breakConfig.costFor(state);
                }
            }
        }

        if (blocks.isEmpty()) {
            return null;
        }

        return new BlockBreakCandidate(new PathBlockBreakPlan(blocks), costMalus);
    }

    private PathRejectionReason blockBreakRejectionReason(
        LevelReader level,
        BlockPos pos,
        BlockState state,
        PathBlockBreakingConfig breakConfig
    ) {
        if (!breakConfig.enabled() || breakConfig.maxBlocksPerEdge() <= 0) {
            return PathRejectionReason.BLOCK_BREAK_DISABLED;
        }

        var hardness = state.getBlock().defaultDestroyTime();
        if (hardness < 0.0f || hardness > breakConfig.maxHardness()) {
            return PathRejectionReason.BLOCK_BREAK_UNBREAKABLE;
        }

        if (!breakConfig.breakPolicy().canBreak(level, pos, state)) {
            return PathRejectionReason.BLOCK_BREAK_POLICY_REJECTED;
        }

        return PathRejectionReason.BLOCK_BREAK_POLICY_REJECTED;
    }

    private boolean intersectsEntityBox(List<AABB> blockBoxes, BlockPos blockPos, AABB entityBox) {
        for (var blockBox : blockBoxes) {
            if (blockBox.move(blockPos).intersects(entityBox)) {
                return true;
            }
        }

        return false;
    }

    private @Nullable PathNode tryCreateWaterNode(int x, int y, int z) {
        if (!usesWaterPathfinding()) {
            reject(PathRejectionReason.UNSUPPORTED_TERRAIN, x, y, z);
            return null;
        }

        if (usesTerrainPrecheck()) {
            markFeatureUsed(PathfindingFeature.TERRAIN_PRECHECK);
        }

        if (!hasWaterFootprint(x, y, z)) {
            reject(PathRejectionReason.UNSUPPORTED_TERRAIN, x, y, z);
            return null;
        }

        if (!hasWaterNodeClearance(x, y, z)) {
            reject(PathRejectionReason.NO_CLEARANCE, x, y, z);
            return null;
        }

        markFeatureUsed(PathfindingFeature.WATER_PATHFINDING);

        return getOrCreateWaterNode(x, y, z);
    }

    private PathNode getOrCreateGroundNode(int x, int y, int z) {
        return getOrCreateGroundNode(x, y, z, PathPosture.STANDING);
    }

    private PathNode getOrCreateGroundNode(int x, int y, int z, PathPosture posture) {
        var node = nodePool.getOrCreate(x, y, z, TerrainType.GROUND, posture);
        var supportSize = usesFootprintClearance() ? footprintCellWidth() : 1;

        var baseMalus = posture.isCrawling() ? config.getCrawlConfig().crawlCostMalus() : wallProximityMalus(x, y, z);

        node.setPendingTraversal(baseMalus);
        node.setStableGround(x, y - 1, z, supportSize, supportSize);

        if (posture.isCrawling()) {
            markFeatureUsed(PathfindingFeature.CRAWL_THROUGH_GAPS);
        }

        return node;
    }

    /**
     * Soft cost for standing ground nodes that sit directly beside a wall, so the planner prefers the center of a
     * walkway (or at least a one-block gap from walls) whenever an only-slightly-longer lane exists. This is what stops
     * paths hugging the inner face of tunnel corners, where the entity's bounding box rubs the corner block, collision
     * keeps deflecting it off its waypoints, and near-equal inner-lane route ties flip on every repath — the
     * left/right/turn shuffle at bends. A "wall" is a cardinal neighbor solid at both feet and head height: two-high
     * obstruction. Floor steps, slabs, and other single-height terrain beside the node deliberately don't count, so
     * staircases and uneven ground aren't repelled. Doors the entity can pass (open, or closed while it can open doors)
     * don't count either — only a genuinely impassable closed door reads as wall, where repelling is correct.
     * Crawl-posture nodes are exempt at the call site (gap-crawl spaces are wall-tight by nature). Soft cost only —
     * narrow one-wide corridors remain fully traversable, and in uniform two-wide tunnels both lanes carry the same
     * malus so route choice is unaffected. The per-side cost comes from
     * {@link TerrainEvaluatorConfig#getWallAdjacencyMalus()}; zero disables the probe entirely. Wall-side counts are
     * cached per search position, matching the evaluator's other spatial caches.
     */
    private float wallProximityMalus(int x, int y, int z) {
        var perSideMalus = config.getWallAdjacencyMalus();

        if (perSideMalus <= 0.0f) {
            return 0.0f;
        }

        return wallProximitySideCount(x, y, z) * perSideMalus;
    }

    private int wallProximitySideCount(int x, int y, int z) {
        markFeatureUsed(PathfindingFeature.SEARCH_CACHING);

        var key = packBlockKey(x, y, z);
        var cached = wallProximityCache.get(key);

        if (cached != 0) {
            return cached - 1;
        }

        var count = 0;

        for (var direction : CARDINAL_OFFSETS) {
            var nx = x + direction[0];
            var nz = z + direction[1];

            var feetState = blockAccessor.getBlockState(nx, y, nz);

            if (!blockAccessor.isSolid(feetState) || isDoorPassable(feetState)) {
                continue;
            }

            var headState = blockAccessor.getBlockState(nx, y + 1, nz);

            if (blockAccessor.isSolid(headState) && !isDoorPassable(headState)) {
                count++;
            }
        }

        wallProximityCache.put(key, (byte) (count + 1));

        return count;
    }

    private PathNode getOrCreateWaterNode(int x, int y, int z) {
        var posture = waterPosture();

        if (posture.isSwimming()) {
            markFeatureUsed(PathfindingFeature.WATER_SWIM_CLEARANCE);
        }

        var node = nodePool.getOrCreate(x, y, z, TerrainType.WATER, posture);

        // Nov 10 - an aquatic mob's depth and level preferences, as a cost on the swimming node.
        if (config.getAquaticConfig().mode() == PathAquaticConfig.Mode.AQUATIC) {
            node.setPendingTraversal(aquaticSwimMalus(x, y, z));
        }

        return node;
    }

    private PathPosture waterPosture() {
        return usesWaterSwimClearance() ? PathPosture.SWIMMING : PathPosture.STANDING;
    }

    private PathNode getOrCreateStartNode(BlockPos pos) {
        var node = getPreferredNode(pos.getX(), pos.getY(), pos.getZ());

        if (node != null) {
            return node;
        }

        if (!isFeetOpen(pos.getX(), pos.getY(), pos.getZ())) {
            // Entity Y can sit infinitesimally below the block top; recover the actual feet-space start before falling
            // back to the raw anchor.
            for (var stepUp = 1; stepUp <= config.getMaxStepHeight(); stepUp++) {
                node = getPreferredNode(pos.getX(), pos.getY() + stepUp, pos.getZ());

                if (node != null) {
                    return node;
                }
            }
        }

        // Nov 9 - a mob already clinging to a wall or ceiling starts the climbing pass from where it hangs.
        if (surfacePass && isSurfaceCell(pos.getX(), pos.getY(), pos.getZ())) {
            return getOrCreateSurfaceNode(pos.getX(), pos.getY(), pos.getZ(), 0.0f);
        }

        // Current-position starts must stay on the entity's actual anchor. Wide entities can be partially unsupported
        // while standing at a ledge, and snapping this node downward removes the top-edge drop transition from A*.
        return getOrCreateGroundNode(pos.getX(), pos.getY(), pos.getZ());
    }

    private PathNode getOrCreateResolvedNode(BlockPos pos, int maxStepDown) {
        var node = getPreferredNode(pos.getX(), pos.getY(), pos.getZ());

        if (node != null) {
            return node;
        }

        if (!features.verticalTargetResolution()) {
            return getOrCreateGroundNode(pos.getX(), pos.getY(), pos.getZ());
        }

        for (int stepUp = 1; stepUp <= config.getMaxStepHeight(); stepUp++) {
            var y = pos.getY() + stepUp;

            node = getPreferredNode(pos.getX(), y, pos.getZ());

            if (node != null) {
                markFeatureUsed(PathfindingFeature.VERTICAL_TARGET_RESOLUTION);
                return node;
            }
        }

        for (int stepDown = 1; stepDown <= maxStepDown; stepDown++) {
            var y = pos.getY() - stepDown;

            node = getPreferredNode(pos.getX(), y, pos.getZ());

            if (node != null) {
                markFeatureUsed(PathfindingFeature.VERTICAL_TARGET_RESOLUTION);
                return node;
            }
        }

        // Nov 11 - a goal with nowhere to stand but something to HOLD, in the climbing pass: prey on a ladder or a vine
        // against a wall (which this pass climbs as the wall), or pressed to a wall where no floor is. The goal is the
        // hold in the prey's own cell - the mirror of getOrCreateStartNode, which already starts a climber from the
        // hold it hangs in. Without it the goal was a standing node that cannot exist, so no search could ever arrive.
        if (surfacePass && isSurfaceCell(pos.getX(), pos.getY(), pos.getZ())) {
            return getOrCreateSurfaceNode(pos.getX(), pos.getY(), pos.getZ(), 0.0f);
        }

        return getOrCreateGroundNode(pos.getX(), pos.getY(), pos.getZ());
    }

    private @Nullable PathNode getPreferredNode(int x, int y, int z) {
        var ground = tryCreateGroundNode(x, y, z);

        if (ground != null) {
            return ground;
        }

        if (!usesWaterPathfinding()) {
            return null;
        }

        return tryCreateWaterNode(x, y, z);
    }

    private @Nullable PathRejectionReason precheckGroundNodeTerrain(int x, int y, int z) {
        markFeatureUsed(PathfindingFeature.TERRAIN_PRECHECK);

        if (!isFeetOpen(x, y, z)) {
            return PathRejectionReason.NO_CLEARANCE;
        }

        if (!hasNodeSupport(x, y, z)) {
            return PathRejectionReason.UNSTABLE_SUPPORT;
        }

        return null;
    }

    private boolean hasNodeClearance(int x, int y, int z, PathPosture posture) {
        if (!usesEntityHitboxClearance(posture)) {
            return isFeetOpen(x, y, z);
        }

        markEntityBoxClearanceUsed(posture);

        return isEntityBoxClear(nodeCenterX(x), y, nodeCenterZ(z), entityWidth(), entityHeight(posture));
    }

    private boolean hasWaterNodeClearance(int x, int y, int z) {
        var posture = waterPosture();

        if (usesEntityHitboxClearance(posture)) {
            markEntityBoxClearanceUsed(posture);
        }

        return isEntityBoxClear(nodeCenterX(x), y, nodeCenterZ(z), entityWidth(), entityHeight(posture), true);
    }

    private boolean hasWaterFootprint(int x, int y, int z) {
        var footprintWidth = usesFootprintClearance() ? footprintCellWidth() : 1;

        if (usesFootprintClearance()) {
            markFeatureUsed(PathfindingFeature.FOOTPRINT_CLEARANCE);
        }

        if (usesFootprintScanCaching()) {
            return cachedFootprintBoolean(
                waterFootprintCache,
                x,
                y,
                z,
                () -> hasWaterFootprintUncached(x, y, z, footprintWidth)
            );
        }

        return hasWaterFootprintUncached(x, y, z, footprintWidth);
    }

    private boolean hasWaterEntryCandidateFootprint(int x, int y, int z) {
        var footprintWidth = usesFootprintClearance() ? footprintCellWidth() : 1;

        if (usesFootprintScanCaching()) {
            return cachedFootprintBoolean(
                waterFootprintCache,
                x,
                y,
                z,
                () -> hasWaterFootprintUncached(x, y, z, footprintWidth)
            );
        }

        return hasWaterFootprintUncached(x, y, z, footprintWidth);
    }

    private boolean hasWaterFootprintUncached(int x, int y, int z, int footprintWidth) {
        for (var waterX = x; waterX < x + footprintWidth; waterX++) {
            for (var waterZ = z; waterZ < z + footprintWidth; waterZ++) {
                if (!isWaterAt(waterX, y, waterZ)) {
                    return false;
                }
            }
        }

        return true;
    }

    private boolean isWaterEntryFallBlocked(int x, int y, int z) {
        var posture = waterPosture();

        if (usesEntityHitboxClearance(posture)) {
            markEntityBoxClearanceUsed(posture);
            return !isEntityBoxClear(nodeCenterX(x), y, nodeCenterZ(z), entityWidth(), entityHeight(posture), true);
        }

        var footprintWidth = usesFootprintClearance() ? footprintCellWidth() : 1;

        for (var waterX = x; waterX < x + footprintWidth; waterX++) {
            for (var waterZ = z; waterZ < z + footprintWidth; waterZ++) {
                if (!isWaterEntryFallCellPassable(waterX, y, waterZ)) {
                    return true;
                }
            }
        }

        return false;
    }

    private boolean isWaterEntryFallCellPassable(int x, int y, int z) {
        var state = blockAccessor.getBlockState(x, y, z);

        if (isDoorPassable(state) || blockAccessor.isClimbable(state)) {
            return true;
        }

        var passable = !blockAccessor.isSolid(state)
            && (!blockAccessor.isLiquid(state) || blockAccessor.isWater(state));

        if (!passable) {
            recordBlockingBlock(x, y, z, PathRejectionReason.NO_CLEARANCE);
        }

        return passable;
    }

    private boolean isFeetOpen(int x, int y, int z) {
        if (usesSearchCaching()) {
            return cachedBlockBoolean(feetOpenCache, x, y, z, () -> isFeetOpenUncached(x, y, z));
        }

        return isFeetOpenUncached(x, y, z);
    }

    private boolean isFeetOpenUncached(int x, int y, int z) {
        var state = blockAccessor.getBlockState(x, y, z);

        if (isDoorPassable(state) || blockAccessor.isClimbable(state)) {
            return true;
        }

        // Nov 12 - see isEntityBoxClearUncached: fences and fence gates are not there for a mob that passes them.
        if (config.canWalkOverFences() && isFenceOrGate(state)) {
            return true;
        }

        var open = !blockAccessor.isSolid(state) && !blockAccessor.isLiquid(state);
        if (!open) {
            recordBlockingBlock(x, y, z, PathRejectionReason.NO_CLEARANCE);
        }

        return open;
    }

    private boolean isWaterAt(int x, int y, int z) {
        if (usesSearchCaching()) {
            return cachedBlockBoolean(waterBlockCache, x, y, z, () -> isWaterAtUncached(x, y, z));
        }

        return isWaterAtUncached(x, y, z);
    }

    private boolean isWaterAtUncached(int x, int y, int z) {
        var state = blockAccessor.getBlockState(x, y, z);

        return blockAccessor.isWater(state);
    }

    private boolean isDoorPassable(BlockState state) {
        if (!(state.getBlock() instanceof DoorBlock)) {
            return false;
        }

        if (state.getValue(DoorBlock.OPEN)) {
            return true;
        }

        if (canOpenDoors()) {
            markFeatureUsed(PathfindingFeature.DOOR_OPENING);
            return true;
        }

        return false;
    }

    private boolean canOpenDoors() {
        return features.doorOpening() && config.canOpenDoors();
    }

    private boolean hasGroundSupport(int x, int y, int z) {
        if (usesSearchCaching()) {
            return cachedBlockBoolean(groundSupportCache, x, y, z, () -> hasGroundSupportUncached(x, y, z));
        }

        return hasGroundSupportUncached(x, y, z);
    }

    private boolean hasGroundSupportUncached(int x, int y, int z) {
        var state = blockAccessor.getBlockState(x, y - 1, z);

        if (!blockAccessor.isSolid(state) || blockAccessor.isLiquid(state)) {
            return false;
        }

        // (review pass) What a mob falls straight through cannot hold it up: no fence or gate is a floor for a mob that
        // passes them.
        if (config.canWalkOverFences() && isFenceOrGate(state)) {
            return false;
        }

        // 🚨 Nov 11 - "SOLID" IS NOT "SOMETHING TO STAND ON". [tester, 0.3.12u] "trying to jump onto the gates only to
        // fall through them", "make a jump onto an open gate, they fall through and repeat", and at the trapdoors they
        // "crawl to the apex, make their jump, and continue to miss rather consistently". [climb reports] five of
        // that session's seven failures were a hop "onto the top" of a cell with NOTHING listed under it.
        // This asked vanilla's isSolid() and nothing else. Two things answer yes to that without holding a body up:
        // - a FENCE GATE is flagged solid by the game itself whatever its state (verified: every fence gate is built
        // with forceSolidOn) - and an OPEN one has no collision at all. A ring of open gates round a tower was a
        // ring of ledges to hop onto, each one air;
        // - an OPEN TRAPDOOR is solid by its size (the same rule that makes a slab solid), but it is an upright
        // board three sixteenths thick on the EDGE of its block. A body landing in the middle of that block lands
        // beside the board, not on it.
        // Support is now what the game's own physics would hold a body up with: a real collision box under the middle
        // of the block, where the body stands. A slab, a stair, a campfire, a fence post, a closed gate, a full block
        // - all still hold; an open gate and a board on an edge do not. (hasSupportAtTop, for wider bodies, already
        // refused a block with no collision.)
        // ⚠ Not a ladder: the cell above a ladder's top rung is where a body stands to step off it, and a ladder is a
        // board on an edge exactly like the trapdoor. Climbables keep the old answer.
        if (blockAccessor.isClimbable(state)) {
            return true;
        }

        var shape = blockAccessor.getCollisionShape(state, x, y - 1, z);

        if (shape.isEmpty()) {
            return false;
        }

        if (shape == net.minecraft.world.phys.shapes.Shapes.block()) {
            return true; // the usual case, a full block: nothing to measure
        }

        // 🚨 Nov 12 - AND WIDE ENOUGH TO STAND ON. [climb reports, 0.3.12v] nine times at one window a warrior's hop
        // "onto the top" failed: the top was a GLASS PANE's - an eighth of a block wide. A fence rail, an iron bar, a
        // chain, a lantern, the tip of a stalagmite: all have a box under the middle of their block, and none is a
        // floor. A route that ended on one sent the body hopping at a ledge it slid straight off. What holds a body
        // up, for a route, is at least half a block wide both ways - a slab, a stair's step, a wall's post, a chest.
        // (A wall with nothing wide enough on top is crossed by the move built for it: over, and down the far side.)
        for (var box : shape.toAabbs()) {
            if (
                box.maxX > SUPPORT_MIDDLE_MIN
                    && box.minX < SUPPORT_MIDDLE_MAX
                    && box.maxZ > SUPPORT_MIDDLE_MIN
                    && box.minZ < SUPPORT_MIDDLE_MAX
                    && box.maxX - box.minX >= SUPPORT_MIN_WIDTH
                    && box.maxZ - box.minZ >= SUPPORT_MIN_WIDTH
            ) {
                return true;
            }
        }

        return coversHalfBlockSquare(shape.toAabbs());
    }

    /**
     * 🚨 Nov 13 - WIDE ENOUGH TO STAND ON, FOR A SHAPE MADE OF MANY BOXES. [stated] "remember we now have unique shapes
     * like slops please account for those blocks too".
     * <p>
     * The rule above asks for ONE collision box half a block wide both ways. A slope or a corner facade passes it (read
     * from the game's own code, BitSetDiscreteVoxelShape.forAllBoxes: it gathers a shape into boxes layer by layer from
     * the bottom, so a slope's lowest layer is one box over the whole block). A TRIANGLE facade - the upright
     * triangular piece, and a slope turned sideways, which is the same shape - does not: every column of it is as tall
     * as the last but a different length, so the game cuts it into strips an eighth of a block wide, and no single
     * strip is a floor though together they are half the block. Since Nov 12 a route could not stand on one.
     * </p>
     * <p>
     * So where no single box will do, the boxes are taken TOGETHER: seen from above, is there a square half a block
     * wide that they cover completely? A triangle's corner half is; a pane, a fence with all four arms, a chain, a
     * lantern is not, however many boxes it is made of.
     * </p>
     */
    private static boolean coversHalfBlockSquare(List<net.minecraft.world.phys.AABB> boxes) {
        if (boxes.size() < 2) {
            return false; // one box was already measured by itself
        }

        // Seen from above, in sixteenths of a block: which are covered (by their middle).
        var covered = new boolean[SUPPORT_GRID][SUPPORT_GRID];

        for (var box : boxes) {
            for (var gx = 0; gx < SUPPORT_GRID; gx++) {
                var cx = (gx + 0.5) / SUPPORT_GRID;

                if (cx < box.minX || cx > box.maxX) {
                    continue;
                }

                for (var gz = 0; gz < SUPPORT_GRID; gz++) {
                    var cz = (gz + 0.5) / SUPPORT_GRID;

                    if (cz >= box.minZ && cz <= box.maxZ) {
                        covered[gx][gz] = true;
                    }
                }
            }
        }

        var half = SUPPORT_GRID / 2;

        for (var x0 = 0; x0 + half <= SUPPORT_GRID; x0++) {
            for (var z0 = 0; z0 + half <= SUPPORT_GRID; z0++) {
                var whole = true;

                for (var gx = x0; gx < x0 + half && whole; gx++) {
                    for (var gz = z0; gz < z0 + half; gz++) {
                        if (!covered[gx][gz]) {
                            whole = false;
                            break;
                        }
                    }
                }

                if (whole) {
                    return true;
                }
            }
        }

        return false;
    }

    /** The grid (per block, each way) a many-box shape is measured on for {@link #coversHalfBlockSquare}. */
    private static final int SUPPORT_GRID = 16;

    /** The least width (in blocks, each way) of a collision box that counts as somewhere to stand. */
    private static final double SUPPORT_MIN_WIDTH = 0.5 - 1.0E-4;

    /**
     * {@return whether this block is a fence or a fence gate}: what a mob that "can walk over fences"
     * (ThinBarrierPasser; the large xenomorph castes) passes straight through.
     * <p>
     * ⚠ (review pass) NOT a wall. The wall block - a cobblestone wall - is also what the human mod builds its plastic,
     * concrete, glass, USCM and W-Y "wall" blocks from (HumanIndustrialConcreteBlocks and the rest are plain
     * {@code WallBlock}s): had walls been passed like fences, a praetorian would have walked through the concrete wall
     * of a marine base. [stated] every time: "fence".
     * </p>
     */
    private static boolean isFenceOrGate(BlockState state) {
        if (state.isAir()) {
            return false;
        }

        var block = state.getBlock();

        return block instanceof net.minecraft.world.level.block.FenceBlock
            || block instanceof net.minecraft.world.level.block.FenceGateBlock;
    }

    /** {@return whether this block's collision can stand taller than the block: a fence, a wall, a fence gate} */
    private static boolean isTallerThanItsBlock(BlockState state) {
        if (state.isAir()) {
            return false;
        }

        var block = state.getBlock();

        return block instanceof net.minecraft.world.level.block.FenceBlock
            || block instanceof net.minecraft.world.level.block.WallBlock
            || block instanceof net.minecraft.world.level.block.FenceGateBlock;
    }

    /** The middle of a block (0.2 to 0.8 across each way) that a collision box must reach under to hold a body up. */
    private static final double SUPPORT_MIDDLE_MIN = 0.2;

    /** See {@link #SUPPORT_MIDDLE_MIN}. */
    private static final double SUPPORT_MIDDLE_MAX = 0.8;

    // ---------------------------------------------------------------------------------------------------------------
    // Climbables: ladders, vines, scaffolding. Vanilla's WalkNodeEvaluator treats them as walkable; the BLib planner
    // had no idea they existed, so a ladder column was a wall and a vine shaft was a hole, and every mob on this
    // navigator — yautja and xenomorph alike — fought them instead of using them.
    //
    // A "climb column" node is one whose feet block is climbable, OR whose block below is (standing on the top rung,
    // about to step onto the ledge). Such nodes gain vertical neighbours one block up and down, validated exactly
    // like any ground node (clearance + support, both climbable-aware above). The movement side is vanilla's own
    // climbable physics: PathMovementController jumps the mob while its next waypoint is above it on a climbable,
    // which is the trigger LivingEntity.travel uses to lift a body up a ladder at 0.2 per tick.
    // ---------------------------------------------------------------------------------------------------------------

    /**
     * {@return whether the ladder or vine in this cell is climbed the vanilla way in this search} - in the climbing
     * pass, only where there is no wall beside it to hold.
     * <p>
     * 🚨 Nov 10 - [tester] praetorians "struggle with the transition between their actual climbing vs the vines they
     * get to grab onto", and at the leaves "many jumped up and phased through". [log] their routes up a tree were "37
     * steps, 1 on walls": every vine cell was a vanilla ladder rung (feet in a climbable count as standing), so they
     * went up the vines with vanilla's ladder lift - upright, slow, only while pressed into something - and the climb
     * proper only started at the top, from mid-air, into the leaves. A wall climber does not need the vine: the trunk
     * or the leaves behind it is a wall it holds like any other. So in the climbing pass a vine or ladder is just an
     * open cell beside a wall - climbed with the same grip, pose and pace as the rest of the climb, and over the top
     * the same way. Out of the climbing pass (a walk, a mob that cannot climb) vines and ladders are climbed exactly as
     * before.
     * </p>
     */
    private boolean usesLadderAt(int x, int y, int z) {
        // ⚠ (review pass) Still a ladder where there is NO wall to hold: a vine hanging free under leaves, twisting
        // vines
        // in the nether, scaffolding. Those were ways up before and stay ways up; only a climbable with a wall behind
        // it is climbed as the wall.
        return !surfacePass || !isSurfaceCell(x, y, z);
    }

    private boolean isClimbableFeet(int x, int y, int z) {
        return blockAccessor.isClimbable(blockAccessor.getBlockState(x, y, z));
    }

    private boolean isClimbColumn(int x, int y, int z) {
        return isClimbableFeet(x, y, z) || isClimbableFeet(x, y - 1, z);
    }

    private int appendClimbVerticalNeighbors(
        PathNode node,
        @Nullable PathNode previous,
        PathNode[] neighbors,
        int count
    ) {
        if (!isClimbColumn(node.getX(), node.getY(), node.getZ()) || !usesLadderAt(node.getX(), node.getY(), node.getZ())) {
            return count;
        }

        count = appendClimbVerticalNeighbor(node, previous, neighbors, count, 1);

        return appendClimbVerticalNeighbor(node, previous, neighbors, count, -1);
    }

    private int appendClimbVerticalNeighbor(
        PathNode node,
        @Nullable PathNode previous,
        PathNode[] neighbors,
        int count,
        int dy
    ) {
        var x = node.getX();
        var y = node.getY() + dy;
        var z = node.getZ();

        if (isParentNode(previous, x, y, z, TerrainType.GROUND, PathPosture.STANDING)) {
            markFeatureUsed(PathfindingFeature.PARENT_EDGE_PRUNING);
            return count;
        }

        if (!isClimbColumn(x, y, z)) {
            return count;
        }

        beginEdgeAttempt(node, x, y, z, dy > 0 ? PathEdgeDebugType.STEP_UP : PathEdgeDebugType.STEP_DOWN);

        var candidate = tryCreateGroundNode(x, y, z, PathPosture.STANDING);

        finishEdgeAttempt(candidate != null);

        if (candidate == null) {
            return count;
        }

        return appendNeighbor(
            neighbors,
            count,
            previous,
            markMovementFeatureUsed(candidate, 0, 0, dy > 0 ? PathfindingFeature.STEP_UP : PathfindingFeature.STEP_DOWN)
        );
    }

    private int appendClimbVerticalPredecessorCandidates(
        PathNode node,
        @Nullable PathNode previous,
        PathNode[] predecessors,
        int count
    ) {
        if (!isClimbColumn(node.getX(), node.getY(), node.getZ())) {
            return count;
        }

        count = appendPredecessorCandidate(node, previous, predecessors, count, node.getX(), node.getY() - 1, node.getZ());

        return appendPredecessorCandidate(node, previous, predecessors, count, node.getX(), node.getY() + 1, node.getZ());
    }

    private boolean hasNodeSupport(int x, int y, int z) {
        // ⚠⚠ FEET IN A CLIMBABLE = SUPPORTED. A body on a ladder or in vines is held up by it; without this every rung
        // was "open but unsupported", i.e. a hole, and no route ever went up or down a shaft.
        if (isClimbableFeet(x, y, z) && usesLadderAt(x, y, z)) {
            return true;
        }

        if (!usesFootprintClearance()) {
            return hasGroundSupport(x, y, z);
        }

        markFeatureUsed(PathfindingFeature.FOOTPRINT_CLEARANCE);

        if (usesSteppedFootprintSupport()) {
            markFeatureUsed(PathfindingFeature.STEPPED_FOOTPRINT_SUPPORT);
        }

        if (usesFootprintScanCaching()) {
            return cachedFootprintBoolean(
                footprintNodeSupportCache,
                x,
                y,
                z,
                () -> hasFootprintNodeSupportUncached(x, y, z)
            );
        }

        return hasFootprintNodeSupportUncached(x, y, z);
    }

    private boolean hasFootprintNodeSupportUncached(int x, int y, int z) {
        if (usesSteppedFootprintSupport()) {
            return hasSteppedFootprintSupport(nodeCenterX(x), y, nodeCenterZ(z), true);
        }

        for (var supportX = x; supportX < x + footprintCellWidth(); supportX++) {
            for (var supportZ = z; supportZ < z + footprintCellWidth(); supportZ++) {
                var supported = hasFootprintSupport(supportX, y, supportZ);
                recordSupportCell(supportX, y - 1, supportZ, supported);
                if (!supported) {
                    return false;
                }
            }
        }

        return true;
    }

    private boolean hasFootprintSupport(int x, int feetY, int z) {
        return hasSupportAtTop(x, feetY, z);
    }

    private boolean hasSteppedFootprintSupport(double centerX, double feetY, double centerZ, boolean requireNominalSupport) {
        if (usesFootprintScanCaching()) {
            return cachedFootprintScan(
                steppedFootprintSupportCache,
                centerX,
                feetY,
                centerZ,
                requireNominalSupport,
                () -> hasSteppedFootprintSupportUncached(centerX, feetY, centerZ, requireNominalSupport)
            );
        }

        return hasSteppedFootprintSupportUncached(centerX, feetY, centerZ, requireNominalSupport);
    }

    private boolean hasSteppedFootprintSupportUncached(
        double centerX,
        double feetY,
        double centerZ,
        boolean requireNominalSupport
    ) {
        var halfWidth = entityWidth() / 2.0d;
        var minX = (int) Math.floor(centerX - halfWidth + COLLISION_EPSILON);
        var minZ = (int) Math.floor(centerZ - halfWidth + COLLISION_EPSILON);
        var maxX = (int) Math.floor(centerX + halfWidth - COLLISION_EPSILON);
        var maxZ = (int) Math.floor(centerZ + halfWidth - COLLISION_EPSILON);
        var nominalSupportTopY = (int) Math.floor(feetY);
        var hasNominalSupport = false;

        for (var x = minX; x <= maxX; x++) {
            for (var z = minZ; z <= maxZ; z++) {
                var supportTopY = findSupportTopY(x, nominalSupportTopY, z);

                if (supportTopY == Integer.MIN_VALUE) {
                    recordSupportCell(x, nominalSupportTopY - 1, z, false);
                    return false;
                }

                recordSupportCell(x, supportTopY - 1, z, true);

                if (supportTopY == nominalSupportTopY) {
                    hasNominalSupport = true;
                }
            }
        }

        return !requireNominalSupport || hasNominalSupport;
    }

    private boolean hasAnySteppedFootprintSupport(double centerX, double feetY, double centerZ) {
        if (usesFootprintScanCaching()) {
            return cachedFootprintScan(
                anySteppedFootprintSupportCache,
                centerX,
                feetY,
                centerZ,
                false,
                () -> hasAnySteppedFootprintSupportUncached(centerX, feetY, centerZ)
            );
        }

        return hasAnySteppedFootprintSupportUncached(centerX, feetY, centerZ);
    }

    private boolean hasAnySteppedFootprintSupportUncached(double centerX, double feetY, double centerZ) {
        // A wide body moving between one-deep stair treads can transiently overlap more columns than an endpoint node.
        // Endpoint nodes still require full stepped support; the sweep only needs a supporting tread under part of it.
        var halfWidth = entityWidth() / 2.0d;
        var minX = (int) Math.floor(centerX - halfWidth + COLLISION_EPSILON);
        var minZ = (int) Math.floor(centerZ - halfWidth + COLLISION_EPSILON);
        var maxX = (int) Math.floor(centerX + halfWidth - COLLISION_EPSILON);
        var maxZ = (int) Math.floor(centerZ + halfWidth - COLLISION_EPSILON);
        var nominalSupportTopY = (int) Math.floor(feetY);

        for (var x = minX; x <= maxX; x++) {
            for (var z = minZ; z <= maxZ; z++) {
                var supportTopY = findSupportTopY(x, nominalSupportTopY, z);
                if (supportTopY != Integer.MIN_VALUE) {
                    recordSupportCell(x, supportTopY - 1, z, true);
                    return true;
                }
                recordSupportCell(x, nominalSupportTopY - 1, z, false);
            }
        }

        return false;
    }

    private int findSupportTopY(int x, int feetY, int z) {
        if (usesFootprintScanCaching()) {
            markFeatureUsed(PathfindingFeature.FOOTPRINT_SCAN_CACHE);

            var key = packBlockKey(x, feetY, z);

            if (supportTopSearchCache.containsKey(key)) {
                return supportTopSearchCache.get(key);
            }

            var supportTopY = findSupportTopYUncached(x, feetY, z);
            supportTopSearchCache.put(key, supportTopY);

            return supportTopY;
        }

        return findSupportTopYUncached(x, feetY, z);
    }

    private int findSupportTopYUncached(int x, int feetY, int z) {
        for (var supportTopY = feetY; supportTopY >= feetY - config.getMaxStepHeight(); supportTopY--) {
            if (hasSupportAtTop(x, supportTopY, z)) {
                return supportTopY;
            }
        }

        return Integer.MIN_VALUE;
    }

    private boolean hasSupportAtTop(int x, int supportTopY, int z) {
        if (usesSearchCaching()) {
            return cachedBlockBoolean(supportTopCache, x, supportTopY, z, () -> hasSupportAtTopUncached(x, supportTopY, z));
        }

        return hasSupportAtTopUncached(x, supportTopY, z);
    }

    private boolean hasSupportAtTopUncached(int x, int supportTopY, int z) {
        var supportY = supportTopY - 1;
        var state = blockAccessor.getBlockState(x, supportY, z);

        if (blockAccessor.isLiquid(state)) {
            return false;
        }

        // (review pass) as in hasGroundSupportUncached: no floor for a mob that passes straight through it.
        if (config.canWalkOverFences() && isFenceOrGate(state)) {
            return false;
        }

        var shape = blockAccessor.getCollisionShape(state, x, supportY, z);

        if (shape.isEmpty()) {
            return false;
        }

        var blockPos = new BlockPos(x, supportY, z);
        var supportProbe = new AABB(
            x + COLLISION_EPSILON,
            supportTopY - COLLISION_EPSILON,
            z + COLLISION_EPSILON,
            x + 1.0d - COLLISION_EPSILON,
            supportTopY + COLLISION_EPSILON,
            z + 1.0d - COLLISION_EPSILON
        );

        for (var blockBox : shape.toAabbs()) {
            if (blockBox.move(blockPos).intersects(supportProbe)) {
                return true;
            }
        }

        // ⭐ Nov 4 - PARTIAL-HEIGHT FLOORS COUNT FOR WIDE BODIES TOO. [stated] "Yes lets fix" (wide mobs on all-slab
        // floors).
        // A body one block wide is supported by hasGroundSupport, which asks vanilla's isSolid() - so a bottom slab, a
        // stair's low half or a half-height facade holds it up, and its node sits in the air cell above (the mob rests
        // up to half a block below the node; PathNavigationWaypointFollower's reach tolerances absorb that, July 10).
        // Wider bodies (Crusher 2, Queen/Empress/Harbinger 3) came here instead, where only a collision top reaching
        // the cell's ceiling counted, so a floor made ENTIRELY of half-height pieces had no column at the node's own
        // height and the whole floor was unwalkable to them. Accepting the same solid rule here makes both widths
        // agree.
        // shape.isEmpty() was rejected above, so a forceSolidOn block with no collision still never holds anything up.
        return blockAccessor.isSolid(state);
    }

    private boolean cachedBlockBoolean(Long2ByteOpenHashMap cache, int x, int y, int z, BooleanSupplier loader) {
        markFeatureUsed(PathfindingFeature.SEARCH_CACHING);

        var key = packBlockKey(x, y, z);
        var cached = cache.get(key);

        if (cached == CACHE_TRUE) {
            return true;
        }

        if (cached == CACHE_FALSE) {
            return false;
        }

        var value = loader.getAsBoolean();
        cache.put(key, value ? CACHE_TRUE : CACHE_FALSE);

        return value;
    }

    private boolean cachedFootprintBoolean(Long2ByteOpenHashMap cache, int x, int y, int z, BooleanSupplier loader) {
        markFeatureUsed(PathfindingFeature.FOOTPRINT_SCAN_CACHE);

        var key = packBlockKey(x, y, z);
        var cached = cache.get(key);

        if (cached == CACHE_TRUE) {
            return true;
        }

        if (cached == CACHE_FALSE) {
            return false;
        }

        var value = loader.getAsBoolean();
        cache.put(key, value ? CACHE_TRUE : CACHE_FALSE);

        return value;
    }

    private boolean cachedFootprintScan(
        Map<FootprintScanKey, Boolean> cache,
        double centerX,
        double feetY,
        double centerZ,
        boolean requireNominalSupport,
        BooleanSupplier loader
    ) {
        markFeatureUsed(PathfindingFeature.FOOTPRINT_SCAN_CACHE);

        var key = new FootprintScanKey(
            Double.doubleToLongBits(centerX),
            Double.doubleToLongBits(feetY),
            Double.doubleToLongBits(centerZ),
            requireNominalSupport
        );
        var cached = cache.get(key);

        if (cached != null) {
            return cached;
        }

        var value = loader.getAsBoolean();
        cache.put(key, value);

        return value;
    }

    private static long packBlockKey(int x, int y, int z) {
        return BlockPos.asLong(x, y, z);
    }

    private static long encodeStepDownLandingScan(StepDownLandingScan scan) {
        return ((long) scan.type() << 32) | (scan.y() & 0xFFFFFFFFL);
    }

    private static StepDownLandingScan decodeStepDownLandingScan(long encoded) {
        var type = (int) (encoded >>> 32);
        var y = (int) encoded;

        return new StepDownLandingScan(y, type);
    }

    private PathEdgeDebugType waterEdgeType(PathNode from, int y, PathfindingFeature feature) {
        if (feature == PathfindingFeature.WATER_ENTRY) {
            return PathEdgeDebugType.WATER_ENTRY;
        }

        if (feature == PathfindingFeature.WATER_EXIT) {
            return PathEdgeDebugType.WATER_EXIT;
        }

        return y == from.getY() ? PathEdgeDebugType.WATER_TRAVEL : PathEdgeDebugType.WATER_VERTICAL;
    }

    private void beginEdgeAttempt(PathNode from, int toX, int toY, int toZ, PathEdgeDebugType type) {
        if (debugRecorder != null) {
            debugRecorder.beginEdgeAttempt(from, toX, toY, toZ, type);
        }
    }

    private void finishEdgeAttempt(boolean accepted) {
        if (debugRecorder != null) {
            debugRecorder.finishEdgeAttempt(accepted);
        }
    }

    private void recordClearanceBox(AABB box, PathRejectionReason reason) {
        if (debugRecorder != null) {
            debugRecorder.recordClearanceBox(box, reason);
        }
    }

    private void recordSupportCell(int x, int y, int z, boolean supported) {
        if (debugRecorder != null) {
            debugRecorder.recordSupportCell(x, y, z, supported);
        }
    }

    private void recordBlockingBlock(int x, int y, int z, PathRejectionReason reason) {
        if (debugRecorder != null) {
            debugRecorder.recordBlockingBlock(x, y, z, reason);
        }
    }

    private void reject(PathRejectionReason reason, int x, int y, int z) {
        if (debugRecorder != null) {
            debugRecorder.reject(reason, x, y, z);
        }
    }

    private void markFeatureUsed(PathfindingFeature feature) {
        if (debugRecorder != null) {
            debugRecorder.markFeatureUsed(feature);
        }
    }
}
