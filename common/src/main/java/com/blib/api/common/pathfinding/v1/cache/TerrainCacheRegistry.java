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
     * Removes all caches for a level (call on level unload).
     * <p>
     * Nothing calls this yet; {@link #clear()} at server stop is what releases worlds.
     */
    public static void onLevelUnload(Level level) {
        mapFor(level).remove(level);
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
