package com.blib.api.common.pathfinding.v1.evaluator;

import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.EmptyBlockGetter;
import net.minecraft.world.level.LevelReader;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.chunk.LevelChunkSection;
import net.minecraft.world.phys.shapes.CollisionContext;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.jetbrains.annotations.Nullable;

/**
 * Fast block state access with chunk caching and block property caching. Optimized for spatial locality during
 * pathfinding searches.
 * <p>
 * Chunk data is cached per-chunk to avoid repeated lookups. Block properties (solid, liquid, passable) are cached by
 * block state ID to avoid virtual dispatch overhead (Baritone-style PrecomputedData).
 * </p>
 */
public final class BlockAccessor {

    private static final BlockState AIR = Blocks.AIR.defaultBlockState();

    /**
     * What a synchronous search sees in a chunk that is not loaded: a solid wall. Nothing can stand in it or walk
     * through it, so the search simply routes around - or reports no path - instead of loading the chunk.
     */
    private static final BlockState UNLOADED = Blocks.BARRIER.defaultBlockState();

    // --- Chunk cache (spatial locality, direct section access) ---
    private final Long2ObjectOpenHashMap<ChunkAccess> chunkMap = new Long2ObjectOpenHashMap<>();

    /** Chunks found not loaded during this search, so the lookup is made once per chunk rather than once per block. */
    private final it.unimi.dsi.fastutil.longs.LongOpenHashSet unloadedChunks = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

    private LevelChunkSection @Nullable [] cachedSections;

    private int cachedChunkX = Integer.MIN_VALUE;

    private int cachedChunkZ = Integer.MIN_VALUE;

    private int cachedMinSectionY;

    // --- Block property cache (avoid virtual dispatch) ---
    private boolean @Nullable [] solidCache;

    private boolean @Nullable [] climbableCache;

    private boolean @Nullable [] liquidCache;

    private boolean @Nullable [] passableCache;

    private boolean @Nullable [] propertyComputed;

    /** Whether each block state is another mod's pipe that can carry a facade cover. */
    private boolean @Nullable [] coverableCache;

    /**
     * Facade covers on other mods' pipes, taken on the server thread before the search. Covers live beside the block
     * state, so a state alone never shows them; the store is concurrent, so an async search may read it.
     */
    private com.blib.api.common.block.v1.facade.ExternalFacadeCovers.@Nullable Store facadeCovers;

    private @Nullable LevelReader level;

    /**
     * Prepares the accessor for synchronous block reads from the level's already-loaded chunks.
     */
    public void prepare(LevelReader level) {
        this.level = level;
        resetChunkCache();
        captureFacadeCovers(level);
    }

    /**
     * Takes the level's facade covers for this search. Call on the server thread (after {@link #prepareAsync()} for an
     * async search).
     */
    public void captureFacadeCovers(@Nullable LevelReader level) {
        facadeCovers = level instanceof net.minecraft.world.level.Level fullLevel
            ? com.blib.api.common.block.v1.facade.ExternalFacadeCovers.store(fullLevel)
            : null;
    }

    /**
     * Prepares the accessor for async (off-thread) block reads. Chunks must be pre-loaded via
     * {@link #preloadChunk(int, int, ChunkAccess)} before the search starts. Reads that miss the cache return AIR.
     */
    public void prepareAsync() {
        this.level = null;
        this.facadeCovers = null;
        resetChunkCache();
    }

    /**
     * Pre-loads a chunk for async access. Call from the main thread before dispatching a background search.
     */
    public void preloadChunk(int chunkX, int chunkZ, ChunkAccess chunk) {
        chunkMap.put(packChunkKey(chunkX, chunkZ), chunk);
    }

    /**
     * Releases the level reference after a search completes.
     */
    public void cleanup() {
        this.level = null;
    }

    /**
     * Drops every chunk this accessor is holding: the snapshot map and the cached section array.
     * <p>
     * {@link #cleanup()} only drops the level; without this each pathing mob would keep the chunks of its last search
     * alive until it searched again. Not folded into cleanup() on purpose: an async search's cleanup runs on a
     * background thread, and releasing there is only safe because {@code SearchTicket} guarantees no newer search is
     * using this accessor. The pathfinder decides when to call this; nothing else should.
     */
    public void releaseChunks() {
        chunkMap.clear();
        unloadedChunks.clear();
        cachedSections = null;
        cachedChunkX = Integer.MIN_VALUE;
        cachedChunkZ = Integer.MIN_VALUE;
    }

    /**
     * Returns the block state at the given position. Uses cached chunk sections for fast spatial access. Returns AIR
     * outside the height range and for chunks missing in async mode; an unloaded chunk in sync mode reads as a solid
     * barrier.
     */
    public BlockState getBlockState(int x, int y, int z) {
        var cx = x >> 4;
        var cz = z >> 4;

        if (cx != cachedChunkX || cz != cachedChunkZ) {
            var key = packChunkKey(cx, cz);
            var chunk = chunkMap.get(key);

            if (chunk == null) {
                if (level != null) {
                    // Never load or generate a chunk mid-search (see loadedChunkOrNull).
                    if (unloadedChunks.contains(key)) {
                        return UNLOADED;
                    }
                    chunk = loadedChunkOrNull(level, cx, cz);
                    if (chunk == null) {
                        unloadedChunks.add(key);
                        return UNLOADED;
                    }
                    chunkMap.put(key, chunk);
                } else {
                    return AIR;
                }
            }

            cachedSections = chunk.getSections();
            cachedChunkX = cx;
            cachedChunkZ = cz;
            cachedMinSectionY = chunk.getMinSection();
        }

        var sectionIndex = (y >> 4) - cachedMinSectionY;

        if (sectionIndex < 0 || sectionIndex >= cachedSections.length) {
            return AIR;
        }

        var section = cachedSections[sectionIndex];

        if (section == null || section.hasOnlyAir()) {
            return AIR;
        }

        return section.getBlockState(x & 15, y & 15, z & 15);
    }

    /**
     * The chunk at the given chunk coordinates if it is already loaded, else null. Never loads or generates.
     * <p>
     * A plain {@code getChunk(x, z)} loads missing chunks synchronously on the server thread, which froze the server
     * for seconds on far searches. An unloaded chunk counts as unpathable.
     * </p>
     */
    public static @Nullable ChunkAccess loadedChunkOrNull(LevelReader level, int chunkX, int chunkZ) {
        if (level instanceof net.minecraft.world.level.Level fullLevel) {
            return fullLevel.getChunkSource().getChunkNow(chunkX, chunkZ);
        }
        return level.getChunk(chunkX, chunkZ, net.minecraft.world.level.chunk.status.ChunkStatus.FULL, false);
    }

    public boolean isSolid(BlockState state) {
        var id = Block.BLOCK_STATE_REGISTRY.getId(state);
        ensurePropertyCached(state, id);
        return solidCache[id];
    }

    /**
     * {@return whether a body can stand in and move vertically through this block} Ladders, vines, scaffolding, weeping
     * and twisting vines — vanilla's {@code minecraft:climbable} tag.
     * <p>
     * A climbable is neither a wall nor a hole. By {@link #isSolid} alone a ladder column reads as a wall and a vine
     * shaft (no collision) as an unsupported hole. Vanilla's own node evaluator treats both as walkable; this gives the
     * BLib planner the same knowledge.
     */
    public boolean isClimbable(BlockState state) {
        var id = Block.BLOCK_STATE_REGISTRY.getId(state);
        ensurePropertyCached(state, id);
        return climbableCache[id];
    }

    public boolean isLiquid(BlockState state) {
        var id = Block.BLOCK_STATE_REGISTRY.getId(state);
        ensurePropertyCached(state, id);
        return liquidCache[id];
    }

    /**
     * {@return whether this state holds a fluid the mob swims in} Water - and lava too for a mob that swims in lava
     * (the nether strains; see {@link #setLavaSwimmable}). Every "is it water" question in the evaluator comes through
     * here, so for such a mob lava is planned exactly like water.
     */
    public boolean isWater(BlockState state) {
        var fluid = state.getFluidState();
        return fluid.is(FluidTags.WATER) || (lavaSwimmable && fluid.is(FluidTags.LAVA));
    }

    private boolean lavaSwimmable;

    /**
     * Whether lava counts as a swim fluid for the mob this accessor plans for.
     *
     * @param lavaSwimmable true for a mob that swims in lava
     */
    public void setLavaSwimmable(boolean lavaSwimmable) {
        this.lavaSwimmable = lavaSwimmable;
    }

    public boolean isPassable(BlockState state) {
        var id = Block.BLOCK_STATE_REGISTRY.getId(state);
        ensurePropertyCached(state, id);
        return passableCache[id];
    }

    public VoxelShape getCollisionShape(BlockState state, int x, int y, int z) {
        var pos = new BlockPos(x, y, z);
        var shape = state.getCollisionShape(blockGetter(), pos, CollisionContext.empty());

        // With a level the cover is added by the block-state mixin; an async search has none, so add it here.
        if (level == null && facadeCovers != null && isCoverable(state)) {
            shape = com.blib.api.common.block.v1.facade.ExternalFacadeCovers.withStoredCover(shape, facadeCovers, pos);
        }

        return shape;
    }

    /**
     * {@link #isSolid} for a position: a facade cover on another mod's pipe counts as its facade would (a full cover is
     * a wall, a slab cover is not), since the pipe's own state cannot show it.
     */
    public boolean isSolidAt(BlockState state, int x, int y, int z) {
        if (isSolid(state)) {
            return true;
        }

        var facade = coverFacade(state, x, y, z);
        return facade != null && isSolid(facade);
    }

    /** The facade of a cover on another mod's pipe at this position, or null. */
    public @Nullable BlockState coverFacade(BlockState state, int x, int y, int z) {
        if (facadeCovers == null || !isCoverable(state)) {
            return null;
        }

        var cover = facadeCovers.get(BlockPos.asLong(x, y, z));
        return cover == null ? null : cover.getFacade();
    }

    private boolean isCoverable(BlockState state) {
        var id = Block.BLOCK_STATE_REGISTRY.getId(state);
        ensurePropertyCached(state, id);
        return coverableCache[id];
    }

    public boolean isCollisionShapeFullBlock(BlockState state, int x, int y, int z) {
        return Block.isShapeFullBlock(getCollisionShape(state, x, y, z));
    }

    private BlockGetter blockGetter() {
        return level != null ? level : EmptyBlockGetter.INSTANCE;
    }

    private void resetChunkCache() {
        cachedSections = null;
        cachedChunkX = Integer.MIN_VALUE;
        cachedChunkZ = Integer.MIN_VALUE;
        chunkMap.clear();
        unloadedChunks.clear();

        // Initialize property cache once (block state properties never change at runtime).
        if (solidCache == null) {
            var stateCount = Block.BLOCK_STATE_REGISTRY.size();
            solidCache = new boolean[stateCount];
            climbableCache = new boolean[stateCount];
            liquidCache = new boolean[stateCount];
            passableCache = new boolean[stateCount];
            coverableCache = new boolean[stateCount];
            propertyComputed = new boolean[stateCount];
        }
    }

    private void ensurePropertyCached(BlockState state, int id) {
        if (!propertyComputed[id]) {
            var solid = state.isSolid();
            var liquid = state.liquid();
            var climbable = state.is(BlockTags.CLIMBABLE);
            solidCache[id] = solid;
            liquidCache[id] = liquid;
            climbableCache[id] = climbable;
            // A ladder is "solid" (thin collision) but a body passes into it: passable, not blocked.
            passableCache[id] = (!solid || climbable) && !liquid;
            coverableCache[id] = com.blib.api.common.block.v1.facade.ExternalFacadeCovers.isCoverable(state.getBlock());
            propertyComputed[id] = true;
        }
    }

    private static long packChunkKey(int chunkX, int chunkZ) {
        return ((long) chunkX & 0xFFFFFFFFL) << 32 | ((long) chunkZ & 0xFFFFFFFFL);
    }
}
