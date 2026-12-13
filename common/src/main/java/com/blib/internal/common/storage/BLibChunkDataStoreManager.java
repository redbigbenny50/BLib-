package com.blib.internal.common.storage;

import com.just.core.functional.option.Option;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.NbtIo;
import net.minecraft.nbt.Tag;
import net.minecraft.resources.ResourceKey;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.Level;
import org.jetbrains.annotations.ApiStatus;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;

import com.blib.api.common.registry.v1.BLibHolder;
import com.blib.api.common.storage.v1.DataStore;
import com.blib.api.common.storage.v1.DataStoreType;

/**
 * Per-chunk data stores, saved in region files of 32x32 chunks per namespace.
 * <p>
 * All maps and sets (nested ones too) stay concurrent: mods like C2ME load and save chunks off the server thread, and a
 * racing HashMap can corrupt or spin.
 */
@ApiStatus.Internal
class BLibChunkDataStoreManager {

    private static final Logger LOGGER = LoggerFactory.getLogger(BLibChunkDataStoreManager.class);

    private static final String LEVELS_FOLDER = "levels";

    private static final String CHUNKS_FOLDER = "chunks";

    private static final String REGION_SIZE_KEY = "region_size";

    // 32x32 chunks per region file; must stay a power of two.
    private static final int REGION_SHIFT = 5;

    private static final int REGION_MASK = (1 << REGION_SHIFT) - 1;

    // Chunk stores: dimension -> chunk pos -> store id -> store
    private final Map<ResourceKey<Level>, Map<ChunkPos, Map<ResourceLocation, DataStore>>> stores = new ConcurrentHashMap<>();

    // Cached region NBT data: dimension -> namespace -> region key -> region tag
    private final Map<ResourceKey<Level>, Map<String, Map<Long, CompoundTag>>> loadedRegions = new ConcurrentHashMap<>();

    // Reference counts for regions: dimension -> region key -> number of tracked chunks
    // When the count reaches 0, the region's cached data is released from memory.
    private final Map<ResourceKey<Level>, Map<Long, Integer>> regionRefCounts = new ConcurrentHashMap<>();

    /**
     * The loaded chunks counted in {@link #regionRefCounts}. Only these are uncounted on unload. A store made while its
     * chunk was unloaded is counted on its first use after the chunk loads (the claim listener touches every loaded
     * chunk), so it never uncounts a region other loaded chunks still use.
     */
    private final Map<ResourceKey<Level>, Set<ChunkPos>> countedChunks = new ConcurrentHashMap<>();

    // Dirty cached region files: dimension -> namespace -> region key
    private final Map<ResourceKey<Level>, Map<String, Set<Long>>> dirtyRegions = new ConcurrentHashMap<>();

    // ==================== Public Methods ====================

    @SuppressWarnings("unchecked")
    <T extends DataStore> Option<T> get(ServerLevel level, ChunkPos pos, BLibHolder<DataStoreType<T>> type) {
        if (!level.hasChunk(pos.x, pos.z)) {
            return Option.none();
        }

        return getOrCreate(level, pos, type);
    }

    <T extends DataStore> Option<T> getOrCreatePersistent(
        ServerLevel level,
        ChunkPos pos,
        BLibHolder<DataStoreType<T>> type
    ) {
        return getOrCreate(level, pos, type);
    }

    @SuppressWarnings("unchecked")
    private <T extends DataStore> Option<T> getOrCreate(
        ServerLevel level,
        ChunkPos pos,
        BLibHolder<DataStoreType<T>> type
    ) {
        var levelKey = level.dimension();
        var id = type.getResourceLocation();
        var levelChunkStores = stores.computeIfAbsent(levelKey, k -> new ConcurrentHashMap<>());
        var chunkDataStores = levelChunkStores.computeIfAbsent(pos, p -> new ConcurrentHashMap<>());
        var counted = countedChunks.get(levelKey);

        // Counted whenever the chunk is loaded, not only when its entry is new: a store made while the chunk was
        // unloaded (claims, hive data) must still hold its region once the chunk loads. A second count is ignored.
        if ((counted == null || !counted.contains(pos)) && level.hasChunk(pos.x, pos.z)) {
            incrementRegionRefCount(levelKey, pos);
        }

        return Option.some((T) chunkDataStores.computeIfAbsent(id, k -> loadOrCreate(level, pos, type)));
    }

    <T extends DataStore> void forEachStoredChunk(
        ServerLevel level,
        BLibHolder<DataStoreType<T>> type,
        BiConsumer<ChunkPos, T> consumer
    ) {
        var id = type.getResourceLocation();
        var folder = getRegionFolder(level, id.getNamespace());

        if (!Files.isDirectory(folder)) {
            return;
        }

        var levelKey = level.dimension();
        var namespace = id.getNamespace();
        var before = new HashSet<Long>();
        var beforeRegions = loadedRegions.getOrDefault(levelKey, Map.of()).get(namespace);

        if (beforeRegions != null) {
            before.addAll(beforeRegions.keySet());
        }

        try (var paths = Files.list(folder)) {
            paths
                .filter(Files::isRegularFile)
                .forEach(path -> loadStoredChunksFromRegion(level, type, consumer, path));
        } catch (IOException e) {
            LOGGER.error("Failed to list chunk data store region files in {}", folder, e);
        }

        // The scan read every region file into the cache; drop the ones it brought in that no loaded chunk uses and
        // nothing has changed, or they stayed in memory for the whole session.
        var levelRegions = loadedRegions.get(levelKey);
        var namespaceRegions = levelRegions == null ? null : levelRegions.get(namespace);

        if (namespaceRegions == null) {
            return;
        }

        var refCounts = regionRefCounts.getOrDefault(levelKey, Map.of());

        for (var regionKey : Set.copyOf(namespaceRegions.keySet())) {
            if (
                !before.contains(regionKey)
                    && refCounts.getOrDefault(regionKey, 0) <= 0
                    && !isRegionDirty(levelKey, namespace, regionKey)
            ) {
                namespaceRegions.remove(regionKey);
            }
        }
    }

    boolean saveChunk(ServerLevel level, ChunkPos pos) {
        var levelKey = level.dimension();
        var levelChunkStores = stores.get(levelKey);

        if (levelChunkStores == null) {
            return false;
        }

        var chunkDataStores = levelChunkStores.get(pos);

        if (chunkDataStores == null || chunkDataStores.isEmpty()) {
            return false;
        }

        // Group stores by namespace and save to appropriate region files
        var storesByNamespace = new ConcurrentHashMap<String, Map<ResourceLocation, DataStore>>();

        for (var entry : chunkDataStores.entrySet()) {
            var id = entry.getKey();
            var store = entry.getValue();

            storesByNamespace
                .computeIfAbsent(id.getNamespace(), k -> new ConcurrentHashMap<>())
                .put(id, store);
        }

        for (var entry : storesByNamespace.entrySet()) {
            var namespace = entry.getKey();
            var namespacedStores = entry.getValue();

            saveChunkToRegionCache(level, pos, namespace, namespacedStores);
        }

        return true;
    }

    void saveChunks(ServerLevel level, Iterable<ChunkPos> positions) {
        var levelKey = level.dimension();
        var levelChunkStores = stores.get(levelKey);

        if (levelChunkStores == null || levelChunkStores.isEmpty()) {
            return;
        }

        var byNamespaceAndRegion = new HashMap<String, Map<Long, Map<ChunkPos, Map<ResourceLocation, DataStore>>>>();

        for (var pos : positions) {
            var chunkStores = levelChunkStores.get(pos);

            if (chunkStores == null || chunkStores.isEmpty()) {
                continue;
            }

            addChunkStoresByNamespaceAndRegion(byNamespaceAndRegion, pos, chunkStores);
        }

        saveGroupedRegions(level, byNamespaceAndRegion);
        flushDirtyRegions(level, regionKeys(byNamespaceAndRegion));
        releaseUnloadedChunks(level, positions);
    }

    void saveAllForLevel(ServerLevel level) {
        var levelKey = level.dimension();
        var levelChunkStores = stores.get(levelKey);

        if (levelChunkStores == null || levelChunkStores.isEmpty()) {
            flushDirtyRegionsForLevel(level);
            return;
        }

        // Group all chunks by namespace and region
        // Structure: namespace -> region key -> chunk pos -> stores
        var byNamespaceAndRegion = new HashMap<String, Map<Long, Map<ChunkPos, Map<ResourceLocation, DataStore>>>>();

        for (var chunkEntry : levelChunkStores.entrySet()) {
            var pos = chunkEntry.getKey();
            var chunkStores = chunkEntry.getValue();
            addChunkStoresByNamespaceAndRegion(byNamespaceAndRegion, pos, chunkStores);
        }

        saveGroupedRegions(level, byNamespaceAndRegion);
        flushDirtyRegionsForLevel(level);
        releaseUnloadedChunks(level, List.copyOf(levelChunkStores.keySet()));
    }

    /**
     * Drops data of unloaded chunks once it is on disk; nothing else would free entries written for chunks that were
     * never loaded. Safe because the next read reloads from disk. Call only right after the regions were written.
     */
    private void releaseUnloadedChunks(ServerLevel level, Iterable<ChunkPos> positions) {
        var levelKey = level.dimension();
        var levelChunkStores = stores.get(levelKey);

        if (levelChunkStores == null) {
            return;
        }

        var regions = new HashSet<Long>();

        for (var pos : positions) {
            if (level.hasChunk(pos.x, pos.z)) {
                continue;
            }

            var chunkStores = levelChunkStores.get(pos);

            // remove(key, value): a chunk-load thread that has just put a fresh entry here keeps it.
            if (chunkStores != null && levelChunkStores.remove(pos, chunkStores)) {
                regions.add(getRegionKey(pos));
            }
        }

        if (regions.isEmpty()) {
            return;
        }

        var refCounts = regionRefCounts.get(levelKey);
        var levelRegions = loadedRegions.get(levelKey);

        if (levelRegions == null) {
            return;
        }

        for (var regionKey : regions) {
            if (refCounts != null && refCounts.getOrDefault(regionKey, 0) > 0) {
                continue;
            }

            for (var namespace : Set.copyOf(levelRegions.keySet())) {
                var namespaceRegions = levelRegions.get(namespace);

                if (
                    namespaceRegions == null
                        || !namespaceRegions.containsKey(regionKey)
                        || isRegionDirty(levelKey, namespace, regionKey)
                ) {
                    continue;
                }

                namespaceRegions.remove(regionKey);

                if (namespaceRegions.isEmpty()) {
                    levelRegions.remove(namespace, namespaceRegions);
                }
            }
        }

        if (levelRegions.isEmpty()) {
            loadedRegions.remove(levelKey, levelRegions);
        }
    }

    private static void addChunkStoresByNamespaceAndRegion(
        Map<String, Map<Long, Map<ChunkPos, Map<ResourceLocation, DataStore>>>> byNamespaceAndRegion,
        ChunkPos pos,
        Map<ResourceLocation, DataStore> chunkStores
    ) {
        var regionKey = getRegionKey(pos);

        for (var storeEntry : chunkStores.entrySet()) {
            var id = storeEntry.getKey();
            var store = storeEntry.getValue();

            byNamespaceAndRegion
                .computeIfAbsent(id.getNamespace(), k -> new ConcurrentHashMap<>())
                .computeIfAbsent(regionKey, k -> new ConcurrentHashMap<>())
                .computeIfAbsent(pos, k -> new ConcurrentHashMap<>())
                .put(id, store);
        }
    }

    private void saveGroupedRegions(
        ServerLevel level,
        Map<String, Map<Long, Map<ChunkPos, Map<ResourceLocation, DataStore>>>> byNamespaceAndRegion
    ) {
        for (var namespaceEntry : byNamespaceAndRegion.entrySet()) {
            var namespace = namespaceEntry.getKey();

            for (var regionEntry : namespaceEntry.getValue().entrySet()) {
                var regionKey = regionEntry.getKey();
                var chunksInRegion = regionEntry.getValue();

                saveRegion(level, namespace, regionKey, chunksInRegion);
            }
        }
    }

    private static Map<String, Set<Long>> regionKeys(
        Map<String, Map<Long, Map<ChunkPos, Map<ResourceLocation, DataStore>>>> byNamespaceAndRegion
    ) {
        var result = new HashMap<String, Set<Long>>();

        for (var namespaceEntry : byNamespaceAndRegion.entrySet()) {
            result.put(namespaceEntry.getKey(), Set.copyOf(namespaceEntry.getValue().keySet()));
        }

        return result;
    }

    void flushDirtyRegions(MinecraftServer server) {
        for (var levelKey : Set.copyOf(dirtyRegions.keySet())) {
            var level = server.getLevel(levelKey);

            if (level == null) {
                LOGGER.warn("Cannot flush dirty chunk store regions for unloaded dimension {}", levelKey.location());
                continue;
            }

            flushDirtyRegionsForLevel(level);
        }
    }

    private void flushDirtyRegionsForLevel(ServerLevel level) {
        var levelKey = level.dimension();
        var namespaces = dirtyRegions.get(levelKey);

        if (namespaces == null || namespaces.isEmpty()) {
            return;
        }

        var dirty = new HashMap<String, Set<Long>>();

        for (var entry : namespaces.entrySet()) {
            var regions = Set.copyOf(entry.getValue());
            dirty.put(entry.getKey(), regions);
        }

        flushDirtyRegions(level, dirty);
    }

    private void flushDirtyRegions(ServerLevel level, Map<String, Set<Long>> regions) {
        for (var namespaceEntry : regions.entrySet()) {
            var namespace = namespaceEntry.getKey();

            for (var regionKey : namespaceEntry.getValue()) {
                flushDirtyRegion(level, namespace, regionKey);
            }
        }
    }

    private void flushDirtyRegion(ServerLevel level, String namespace, long regionKey) {
        if (!isRegionDirty(level.dimension(), namespace, regionKey)) {
            return;
        }

        var regionTag = getCachedRegion(level.dimension(), namespace, regionKey);

        if (regionTag == null) {
            LOGGER.warn(
                "Dirty chunk store region {} namespace={} region={} had no cached data; skipping flush",
                level.dimension().location(),
                namespace,
                formatRegionKey(regionKey)
            );
            clearRegionDirty(level.dimension(), namespace, regionKey);
            return;
        }

        // The region stays dirty (and cached) when the write fails, so the next save tries again instead of the data
        // being dropped.
        if (writeRegionToDisk(getRegionPath(level, namespace, regionKey), regionTag)) {
            clearRegionDirty(level.dimension(), namespace, regionKey);
        }
    }

    private CompoundTag getCachedRegion(ResourceKey<Level> levelKey, String namespace, long regionKey) {
        var levelRegions = loadedRegions.get(levelKey);

        if (levelRegions == null) {
            return null;
        }

        var namespaceRegions = levelRegions.get(namespace);

        if (namespaceRegions == null) {
            return null;
        }

        return namespaceRegions.get(regionKey);
    }

    private void markRegionDirty(ResourceKey<Level> levelKey, String namespace, long regionKey) {
        dirtyRegions
            .computeIfAbsent(levelKey, k -> new ConcurrentHashMap<>())
            .computeIfAbsent(namespace, k -> ConcurrentHashMap.newKeySet())
            .add(regionKey);
    }

    private boolean isRegionDirty(ResourceKey<Level> levelKey, String namespace, long regionKey) {
        var namespaces = dirtyRegions.get(levelKey);

        if (namespaces == null) {
            return false;
        }

        var regions = namespaces.get(namespace);
        return regions != null && regions.contains(regionKey);
    }

    private void clearRegionDirty(ResourceKey<Level> levelKey, String namespace, long regionKey) {
        var namespaces = dirtyRegions.get(levelKey);

        if (namespaces == null) {
            return;
        }

        var regions = namespaces.get(namespace);

        if (regions == null) {
            return;
        }

        regions.remove(regionKey);

        if (regions.isEmpty()) {
            namespaces.remove(namespace);
        }

        if (namespaces.isEmpty()) {
            dirtyRegions.remove(levelKey);
        }
    }

    boolean onChunkUnload(ServerLevel level, ChunkPos pos) {
        var saved = saveChunk(level, pos);

        var levelKey = level.dimension();
        var levelChunkStores = stores.get(levelKey);

        if (levelChunkStores != null) {
            levelChunkStores.remove(pos);
        }

        var counted = countedChunks.get(levelKey);

        if (counted != null && counted.remove(pos)) {
            decrementRegionRefCount(level, pos);
        }

        return saved;
    }

    void clear() {
        stores.clear();
        loadedRegions.clear();
        regionRefCounts.clear();
        countedChunks.clear();
        dirtyRegions.clear();
    }

    void clearLevel(ResourceKey<Level> levelKey) {
        stores.remove(levelKey);
        loadedRegions.remove(levelKey);
        regionRefCounts.remove(levelKey);
        countedChunks.remove(levelKey);
        dirtyRegions.remove(levelKey);
    }

    // ==================== Load/Save Helpers ====================

    private <T extends DataStore> T loadOrCreate(
        ServerLevel level,
        ChunkPos pos,
        BLibHolder<DataStoreType<T>> type
    ) {
        var id = type.getResourceLocation();
        var store = type.value().createInstance();

        // Try to load from region file
        var regionTag = getOrLoadRegion(level, pos, id.getNamespace());

        if (regionTag != null) {
            var chunkKey = getChunkKey(pos);
            if (regionTag.contains(chunkKey)) {
                var chunkTag = regionTag.getCompound(chunkKey);
                if (chunkTag.contains(id.getPath())) {
                    var storeTag = chunkTag.getCompound(id.getPath());
                    store.load(storeTag);
                    LOGGER.debug("Loaded chunk store '{}' at {} from region", id, pos);
                }
            }
        }

        return store;
    }

    private void saveChunkToRegionCache(
        ServerLevel level,
        ChunkPos pos,
        String namespace,
        Map<ResourceLocation, DataStore> chunkStores
    ) {
        var regionKey = getRegionKey(pos);

        // Load existing region data or create new
        var regionTag = getOrLoadRegion(level, pos, namespace);

        if (regionTag == null) {
            regionTag = new CompoundTag();
        }

        // Update the chunk's data in the region
        var chunkKey = getChunkKey(pos);
        var chunkTag = regionTag.contains(chunkKey) ? regionTag.getCompound(chunkKey) : new CompoundTag();
        // What was stored before, to skip marking the region dirty when nothing changed. Most loaded chunks have no
        // claim at all, and each dirty region means a compressed file write on the next save or unload.
        var before = regionTag.contains(chunkKey) ? chunkTag.copy() : null;

        for (var entry : chunkStores.entrySet()) {
            var id = entry.getKey();
            var store = entry.getValue();
            var storeTag = new CompoundTag();
            store.save(storeTag);

            if (storeTag.isEmpty()) {
                chunkTag.remove(id.getPath());
            } else {
                chunkTag.put(id.getPath(), storeTag);
            }
        }

        if (chunkTag.isEmpty()) {
            regionTag.remove(chunkKey);
        } else {
            regionTag.put(chunkKey, chunkTag);
        }

        var unchanged = java.util.Objects.equals(before, regionTag.contains(chunkKey) ? regionTag.getCompound(chunkKey) : null);

        // Update cache
        var levelKey = level.dimension();
        loadedRegions
            .computeIfAbsent(levelKey, k -> new ConcurrentHashMap<>())
            .computeIfAbsent(namespace, k -> new ConcurrentHashMap<>())
            .put(regionKey, regionTag);

        if (!unchanged) {
            markRegionDirty(levelKey, namespace, regionKey);
        }
    }

    private void saveRegion(
        ServerLevel level,
        String namespace,
        long regionKey,
        Map<ChunkPos, Map<ResourceLocation, DataStore>> chunksInRegion
    ) {
        // Load existing region data or create new
        var regionTag = getOrLoadRegionByKey(level, namespace, regionKey);

        if (regionTag == null) {
            regionTag = new CompoundTag();
        }

        // Update all chunks in the region. The region is only rewritten when something in it changed: every autosave
        // used to rewrite every region a loaded chunk touched, unchanged or not.
        var changed = false;

        for (var chunkEntry : chunksInRegion.entrySet()) {
            var pos = chunkEntry.getKey();
            var chunkStores = chunkEntry.getValue();

            var chunkKey = getChunkKey(pos);
            var chunkTag = regionTag.contains(chunkKey) ? regionTag.getCompound(chunkKey) : new CompoundTag();

            for (var storeEntry : chunkStores.entrySet()) {
                var id = storeEntry.getKey();
                var store = storeEntry.getValue();
                var storeTag = new CompoundTag();
                store.save(storeTag);

                if (storeTag.isEmpty()) {
                    changed |= chunkTag.contains(id.getPath());
                    chunkTag.remove(id.getPath());
                } else if (!storeTag.equals(chunkTag.get(id.getPath()))) {
                    chunkTag.put(id.getPath(), storeTag);
                    changed = true;
                }
            }

            if (chunkTag.isEmpty()) {
                changed |= regionTag.contains(chunkKey);
                regionTag.remove(chunkKey);
            } else if (!regionTag.contains(chunkKey)) {
                regionTag.put(chunkKey, chunkTag);
                changed = true;
            }
        }

        loadedRegions
            .computeIfAbsent(level.dimension(), k -> new ConcurrentHashMap<>())
            .computeIfAbsent(namespace, k -> new ConcurrentHashMap<>())
            .put(regionKey, regionTag);

        if (changed) {
            markRegionDirty(level.dimension(), namespace, regionKey);
        }
    }

    /**
     * Writes one region file, or deletes it when the region is empty.
     * <p>
     * The file is written beside the real one first and then moved over it, so a crash or full disk part-way through
     * leaves the old file whole instead of a truncated one that no longer loads.
     *
     * @param path      the region file
     * @param regionTag the region's data
     * @return true when the file on disk now matches the data
     */
    private boolean writeRegionToDisk(Path path, CompoundTag regionTag) {
        // A damaged region that could not be set aside yet must not be written over.
        if (!SafeNbtIo.mayWrite(path)) {
            return false;
        }

        if (regionTag.isEmpty()) {
            if (Files.exists(path)) {
                try {
                    Files.delete(path);
                    LOGGER.debug("Deleted empty region file {}", path);
                } catch (IOException e) {
                    LOGGER.error("Failed to delete empty region file {}", path, e);
                    return false;
                }
            }

            return true;
        }

        var temp = path.resolveSibling(path.getFileName() + ".tmp");

        try {
            Files.createDirectories(path.getParent());
            regionTag.putInt(REGION_SIZE_KEY, REGION_SIZE);
            NbtIo.writeCompressed(regionTag, temp);

            try {
                Files.move(
                    temp,
                    path,
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                    java.nio.file.StandardCopyOption.ATOMIC_MOVE
                );
            } catch (java.nio.file.AtomicMoveNotSupportedException notAtomic) {
                Files.move(temp, path, java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            }

            LOGGER.debug("Saved region file {}", path);
            return true;
        } catch (IOException e) {
            LOGGER.error("Failed to save region file {} - it stays queued and will be tried again on the next save", path, e);

            try {
                Files.deleteIfExists(temp);
            } catch (IOException ignored) {
                // nothing more to do; the next save overwrites it
            }

            return false;
        } finally {
            regionTag.remove(REGION_SIZE_KEY);
        }
    }

    // ==================== Region Cache ====================

    private <T extends DataStore> void loadStoredChunksFromRegion(
        ServerLevel level,
        BLibHolder<DataStoreType<T>> type,
        BiConsumer<ChunkPos, T> consumer,
        Path path
    ) {
        var regionKey = parseRegionKey(path.getFileName().toString());

        if (regionKey == null) {
            return;
        }

        var id = type.getResourceLocation();
        var regionTag = getOrLoadRegionByKey(level, id.getNamespace(), regionKey);

        if (regionTag == null || regionTag.isEmpty()) {
            return;
        }

        for (var chunkKey : regionTag.getAllKeys()) {
            if (REGION_SIZE_KEY.equals(chunkKey) || !regionTag.contains(chunkKey, Tag.TAG_COMPOUND)) {
                continue;
            }

            var pos = parseChunkPos(regionKey, chunkKey);

            if (pos == null) {
                continue;
            }

            var chunkTag = regionTag.getCompound(chunkKey);

            if (!chunkTag.contains(id.getPath(), Tag.TAG_COMPOUND)) {
                continue;
            }

            var store = type.value().createInstance();
            store.load(chunkTag.getCompound(id.getPath()));
            consumer.accept(pos, store);
        }
    }

    private CompoundTag getOrLoadRegion(ServerLevel level, ChunkPos pos, String namespace) {
        return getOrLoadRegionByKey(level, namespace, getRegionKey(pos));
    }

    private CompoundTag getOrLoadRegionByKey(ServerLevel level, String namespace, long regionKey) {
        var levelKey = level.dimension();

        // Check cache first
        var levelRegions = loadedRegions.get(levelKey);

        if (levelRegions != null) {
            var namespaceRegions = levelRegions.get(namespace);

            if (namespaceRegions != null && namespaceRegions.containsKey(regionKey)) {
                return namespaceRegions.get(regionKey);
            }
        }

        // Load from disk
        var path = getRegionPath(level, namespace, regionKey);
        CompoundTag regionTag = null;

        if (Files.exists(path)) {
            try {
                // Tried again on a passing failure (a backup or virus scan holding the file) before it is set aside.
                regionTag = SafeNbtIo.read(path, "region file");

                if (regionTag.contains(REGION_SIZE_KEY)) {
                    var storedSize = regionTag.getInt(REGION_SIZE_KEY);
                    regionTag.remove(REGION_SIZE_KEY);

                    if (storedSize != REGION_SIZE) {
                        LOGGER.warn(
                            "Region file {} was saved with region size {} but current size is {}. Data may be misaligned.",
                            path,
                            storedSize,
                            REGION_SIZE
                        );
                    }
                }

                LOGGER.debug("Loaded region file {}", path);
            } catch (RuntimeException e) {
                LOGGER.error("Failed to load region file {}", path, e);
                // Keep the damaged file aside so the next save of this region can't write over the other chunks in it.
                SafeNbtIo.quarantine(path);
                regionTag = null;
            }
        }

        // Cache the result (even if null, store an empty tag to avoid repeated disk checks)
        loadedRegions
            .computeIfAbsent(levelKey, k -> new ConcurrentHashMap<>())
            .computeIfAbsent(namespace, k -> new ConcurrentHashMap<>())
            .put(regionKey, regionTag != null ? regionTag : new CompoundTag());

        return regionTag;
    }

    // ==================== Region Reference Counting ====================

    private void incrementRegionRefCount(ResourceKey<Level> levelKey, ChunkPos pos) {
        if (!countedChunks.computeIfAbsent(levelKey, k -> ConcurrentHashMap.newKeySet()).add(pos)) {
            return;
        }

        var regionKey = getRegionKey(pos);

        regionRefCounts
            .computeIfAbsent(levelKey, k -> new ConcurrentHashMap<>())
            .merge(regionKey, 1, Integer::sum);
    }

    private void decrementRegionRefCount(ServerLevel level, ChunkPos pos) {
        var levelKey = level.dimension();
        var levelRefCounts = regionRefCounts.get(levelKey);

        if (levelRefCounts == null) {
            return;
        }

        var regionKey = getRegionKey(pos);
        var count = levelRefCounts.getOrDefault(regionKey, 0) - 1;

        if (count <= 0) {
            // Last chunk in this region was unloaded - release the cached region data
            levelRefCounts.remove(regionKey);

            var levelRegions = loadedRegions.get(levelKey);

            if (levelRegions != null) {
                for (var namespaceEntry : Set.copyOf(levelRegions.entrySet())) {
                    var namespace = namespaceEntry.getKey();
                    var namespaceRegions = namespaceEntry.getValue();

                    if (namespaceRegions.containsKey(regionKey)) {
                        flushDirtyRegion(level, namespace, regionKey);

                        // Kept in memory if the write failed, so the next save can still write it.
                        if (!isRegionDirty(levelKey, namespace, regionKey)) {
                            namespaceRegions.remove(regionKey);
                        }
                    }

                    if (namespaceRegions.isEmpty()) {
                        levelRegions.remove(namespace);
                    }
                }

                if (levelRegions.isEmpty()) {
                    loadedRegions.remove(levelKey);
                }
            }

            LOGGER.debug(
                "Released region cache for region ({}, {}) in dimension '{}'",
                (int) (regionKey >> 32),
                (int) regionKey,
                levelKey.location()
            );
        } else {
            levelRefCounts.put(regionKey, count);
        }
    }

    // ==================== Path Helper Methods ====================

    private static final int REGION_SIZE = 1 << REGION_SHIFT;

    /**
     * Gets the path for a region file.
     * <p>
     * Structure: {@code world/blib/data_storage/{namespace}/levels/{dimension}/chunks/r{size}.{rx}.{rz}.nbt}
     */
    private Path getRegionPath(ServerLevel level, String namespace, long regionKey) {
        var rx = (int) (regionKey >> 32);
        var rz = (int) regionKey;

        return getRegionFolder(level, namespace)
            .resolve("r" + REGION_SIZE + "." + rx + "." + rz + ".nbt");
    }

    private Path getRegionFolder(ServerLevel level, String namespace) {
        return DataStoreIO.getBlibDataPath(level.getServer())
            .resolve(namespace)
            .resolve(LEVELS_FOLDER)
            .resolve(DataStoreIO.getDimensionFolder(level))
            .resolve(CHUNKS_FOLDER);
    }

    // ==================== Region Coordinate Helper Methods ====================

    /**
     * Converts a chunk position to a region key (packed long with rx in high bits, rz in low bits).
     */
    private static long getRegionKey(ChunkPos pos) {
        var rx = pos.x >> REGION_SHIFT;
        var rz = pos.z >> REGION_SHIFT;

        return ((long) rx << 32) | (rz & 0xFFFFFFFFL);
    }

    private static String formatRegionKey(long regionKey) {
        return (int) (regionKey >> 32) + "," + (int) regionKey;
    }

    private static Long parseRegionKey(String fileName) {
        var prefix = "r" + REGION_SIZE + ".";
        var suffix = ".nbt";

        if (!fileName.startsWith(prefix) || !fileName.endsWith(suffix)) {
            return null;
        }

        var coordinates = fileName.substring(prefix.length(), fileName.length() - suffix.length());
        var separator = coordinates.indexOf('.');

        if (separator < 0) {
            return null;
        }

        try {
            var rx = Integer.parseInt(coordinates.substring(0, separator));
            var rz = Integer.parseInt(coordinates.substring(separator + 1));

            return ((long) rx << 32) | (rz & 0xFFFFFFFFL);
        } catch (NumberFormatException e) {
            return null;
        }
    }

    /**
     * Gets the chunk key for storage within a region file. Uses relative coordinates within the region (0-31, 0-31).
     */
    private static String getChunkKey(ChunkPos pos) {
        var relX = pos.x & REGION_MASK;
        var relZ = pos.z & REGION_MASK;

        return relX + "," + relZ;
    }

    private static ChunkPos parseChunkPos(long regionKey, String chunkKey) {
        var separator = chunkKey.indexOf(',');

        if (separator < 0) {
            return null;
        }

        try {
            var relX = Integer.parseInt(chunkKey.substring(0, separator));
            var relZ = Integer.parseInt(chunkKey.substring(separator + 1));

            if (relX < 0 || relX > REGION_MASK || relZ < 0 || relZ > REGION_MASK) {
                return null;
            }

            var rx = (int) (regionKey >> 32);
            var rz = (int) regionKey;

            return new ChunkPos((rx << REGION_SHIFT) + relX, (rz << REGION_SHIFT) + relZ);
        } catch (NumberFormatException e) {
            return null;
        }
    }
}
