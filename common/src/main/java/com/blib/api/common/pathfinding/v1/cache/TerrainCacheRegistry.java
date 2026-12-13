package com.blib.api.common.pathfinding.v1.cache;

import net.minecraft.core.BlockPos;
import net.minecraft.world.level.Level;

import java.util.Collections;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;

import com.blib.api.common.pathfinding.v1.terrain.TerrainClassifier;

/**
 * Global registry of terrain classification caches, keyed by Level and classifier identity. Entities with the same
 * classifier share a cache. Block change events invalidate all caches for the affected level.
 */
public final class TerrainCacheRegistry {

    private static final Map<Level, Map<TerrainClassifier, TerrainClassificationCache>> CACHES = new ConcurrentHashMap<>();

    // Client worlds are held weakly: a client joined to a dedicated server never sees a server stop, so a strong map
    // would keep every old ClientLevel alive after each dimension change or reconnect.
    private static final Map<Level, Map<TerrainClassifier, TerrainClassificationCache>> CLIENT_CACHES =
        Collections.synchronizedMap(new WeakHashMap<>());

    private static Map<Level, Map<TerrainClassifier, TerrainClassificationCache>> mapFor(Level level) {
        return level.isClientSide() ? CLIENT_CACHES : CACHES;
    }

    /**
     * Gets or creates a classification cache for the given level and classifier. Entities with the same classifier
     * share the same cache.
     */
    public static TerrainClassificationCache getOrCreate(Level level, TerrainClassifier classifier) {
        return mapFor(level)
            .computeIfAbsent(level, $ -> new ConcurrentHashMap<>())
            .computeIfAbsent(classifier, TerrainClassificationCache::new);
    }

    /**
     * Called when a block changes in the level. Invalidates the affected section in all caches for that level.
     */
    public static void onBlockChanged(Level level, BlockPos pos) {
        var levelCaches = mapFor(level).get(level);

        if (levelCaches == null) {
            return;
        }

        for (var cache : levelCaches.values()) {
            cache.invalidateBlock(pos);
        }
    }

    /**
     * Called on the server thread when a chunk unloads. Drops that chunk's sections from every cache of the level, so
     * the caches only hold loaded areas instead of every area searched since the server started. One spare section
     * above and below the build height covers searches that probed just outside it.
     */
    public static void onChunkUnload(Level level, int chunkX, int chunkZ) {
        var levelCaches = mapFor(level).get(level);

        if (levelCaches == null) {
            return;
        }

        var minSectionY = level.getMinSection() - 1;
        var maxSectionY = level.getMaxSection();

        for (var cache : levelCaches.values()) {
            cache.invalidateColumn(chunkX, chunkZ, minSectionY, maxSectionY);
        }
    }

    /**
     * Removes all caches for a level (call on level unload).
     * <p>
     * BLib has no level-unload event; {@link #pruneUnloaded} and {@link #clear()} at server stop release worlds.
     */
    public static void onLevelUnload(Level level) {
        mapFor(level).remove(level);
    }

    /**
     * Drops the caches of server levels the server no longer holds, so a dimension a mod unloads while the server runs
     * is not kept in memory until the server stops. Called every few seconds from the server tick.
     */
    public static void pruneUnloaded(net.minecraft.server.MinecraftServer server) {
        CACHES.keySet().removeIf(level -> server.getLevel(level.dimension()) != level);
    }

    /**
     * Drops every cache for every level when the server stops, so old Level objects are not kept in memory. Safe:
     * navigators hold their own cache reference, so a search still running keeps working.
     */
    public static void clear() {
        CACHES.clear();
        CLIENT_CACHES.clear();
    }

    private TerrainCacheRegistry() {
        throw new UnsupportedOperationException();
    }
}
