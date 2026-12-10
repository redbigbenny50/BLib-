package com.blib.internal.client.territory;

import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.level.ChunkPos;
import org.jetbrains.annotations.ApiStatus;

import java.util.Collections;
import java.util.List;
import java.util.Map;

import com.blib.api.common.territory.v1.BLibClaimVisibility;
import com.blib.internal.client.territory.compat.XaeroWorldMapCompat;
import com.blib.mod.common.network.packet.S2CChunkClaimsSyncPayload;

@ApiStatus.Internal
public class ClientTerritoryCache {

    public static final ClientTerritoryCache INSTANCE = new ClientTerritoryCache();

    private final Map<ResourceLocation, Map<ChunkPos, List<ResourceLocation>>> factionsByDimension;

    private final Map<ResourceLocation, Map<ChunkPos, String>> playerOwnerNamesByDimension;

    // Concurrent maps: Xaero's world map reads these from its own thread while the network thread updates them.
    private ClientTerritoryCache() {
        this.factionsByDimension = new java.util.concurrent.ConcurrentHashMap<>();
        this.playerOwnerNamesByDimension = new java.util.concurrent.ConcurrentHashMap<>();
    }

    public void updateChunk(
        ResourceLocation dimension,
        int chunkX,
        int chunkZ,
        List<ResourceLocation> factionIds,
        String playerOwnerName
    ) {
        var pos = new ChunkPos(chunkX, chunkZ);
        var factionsByChunk = factionsByDimension.computeIfAbsent(dimension, $ -> new java.util.concurrent.ConcurrentHashMap<>());
        var playerOwnerNamesByChunk = playerOwnerNamesByDimension.computeIfAbsent(
            dimension,
            $ -> new java.util.concurrent.ConcurrentHashMap<>()
        );

        if (factionIds.isEmpty()) {
            factionsByChunk.remove(pos);
            playerOwnerNamesByChunk.remove(pos);

            if (factionsByChunk.isEmpty()) {
                factionsByDimension.remove(dimension);
            }
            if (playerOwnerNamesByChunk.isEmpty()) {
                playerOwnerNamesByDimension.remove(dimension);
            }
        } else {
            factionsByChunk.put(pos, List.copyOf(factionIds));
            if (playerOwnerName == null || playerOwnerName.isBlank()) {
                playerOwnerNamesByChunk.remove(pos);
            } else {
                playerOwnerNamesByChunk.put(pos, playerOwnerName);
            }
        }

        XaeroWorldMapCompat.invalidateChunk(chunkX, chunkZ);
    }

    public void updateChunks(ResourceLocation dimension, List<S2CChunkClaimsSyncPayload.Entry> entries) {
        for (var entry : entries) {
            updateChunk(dimension, entry.chunkX(), entry.chunkZ(), entry.factionIds(), entry.playerOwnerName());
        }
    }

    public void replaceArea(
        ResourceLocation dimension,
        int minChunkX,
        int minChunkZ,
        int maxChunkX,
        int maxChunkZ,
        List<S2CChunkClaimsSyncPayload.Entry> entries
    ) {
        var factionsByChunk = factionsByDimension.computeIfAbsent(dimension, $ -> new java.util.concurrent.ConcurrentHashMap<>());
        var playerOwnerNamesByChunk = playerOwnerNamesByDimension.computeIfAbsent(
            dimension,
            $ -> new java.util.concurrent.ConcurrentHashMap<>()
        );
        factionsByChunk
            .keySet()
            .removeIf(pos -> pos.x >= minChunkX && pos.x <= maxChunkX && pos.z >= minChunkZ && pos.z <= maxChunkZ);
        playerOwnerNamesByChunk
            .keySet()
            .removeIf(pos -> pos.x >= minChunkX && pos.x <= maxChunkX && pos.z >= minChunkZ && pos.z <= maxChunkZ);

        for (var entry : entries) {
            var pos = new ChunkPos(entry.chunkX(), entry.chunkZ());

            if (entry.factionIds().isEmpty()) {
                factionsByChunk.remove(pos);
                playerOwnerNamesByChunk.remove(pos);
            } else {
                factionsByChunk.put(pos, List.copyOf(entry.factionIds()));
                if (entry.playerOwnerName() == null || entry.playerOwnerName().isBlank()) {
                    playerOwnerNamesByChunk.remove(pos);
                } else {
                    playerOwnerNamesByChunk.put(pos, entry.playerOwnerName());
                }
            }
        }

        if (factionsByChunk.isEmpty()) {
            factionsByDimension.remove(dimension);
        }
        if (playerOwnerNamesByChunk.isEmpty()) {
            playerOwnerNamesByDimension.remove(dimension);
        }

        XaeroWorldMapCompat.invalidateAll();
    }

    /**
     * The factions whose claims show in this chunk, filtered through {@link BLibClaimVisibility}, so a hidden faction's
     * claims drop out of the map colour, the claimed test, the contest blink and the region hash all at once.
     */
    public List<ResourceLocation> getFactionIds(ResourceLocation dimension, ChunkPos pos) {
        return visible(chunksForDimension(dimension).getOrDefault(pos, List.of()));
    }

    public boolean isClaimed(ResourceLocation dimension, ChunkPos pos) {
        return !getFactionIds(dimension, pos).isEmpty();
    }

    public boolean isContested(ResourceLocation dimension, ChunkPos pos) {
        return getFactionIds(dimension, pos).size() > 1;
    }

    private static List<ResourceLocation> visible(List<ResourceLocation> factionIds) {
        if (factionIds.isEmpty()) {
            return factionIds;
        }

        var level = net.minecraft.client.Minecraft.getInstance().level;
        List<ResourceLocation> shown = null;

        for (var i = 0; i < factionIds.size(); i++) {
            if (!BLibClaimVisibility.isVisible(level, factionIds.get(i))) {
                if (shown == null) {
                    shown = new java.util.ArrayList<>(factionIds.subList(0, i));
                }
            } else if (shown != null) {
                shown.add(factionIds.get(i));
            }
        }

        return shown == null ? factionIds : shown;
    }

    public String getPlayerOwnerName(ResourceLocation dimension, ChunkPos pos) {
        return playerOwnerNamesByDimension.getOrDefault(dimension, Map.of()).getOrDefault(pos, "");
    }

    /**
     * The Xaero map regions (32x32 chunks) holding a contested claim the player can see, packed as
     * {@code ChunkPos.asLong(regionX, regionZ)}. Covers every dimension; a region key from another dimension only
     * redraws one extra map region.
     */
    public it.unimi.dsi.fastutil.longs.LongSet contestedRegions() {
        var regions = new it.unimi.dsi.fastutil.longs.LongOpenHashSet();

        for (var chunks : factionsByDimension.values()) {
            for (var entry : chunks.entrySet()) {
                var factionIds = entry.getValue();

                if (factionIds.size() > 1 && visible(factionIds).size() > 1) {
                    regions.add(ChunkPos.asLong(entry.getKey().x >> 5, entry.getKey().z >> 5));
                }
            }
        }

        return regions;
    }

    public boolean hasContestedClaims() {
        for (var chunks : factionsByDimension.values()) {
            for (var factionIds : chunks.values()) {
                if (factionIds.size() > 1 && visible(factionIds).size() > 1) {
                    return true;
                }
            }
        }
        return false;
    }

    /**
     * Read-only view of the underlying chunk -> claimants map. Renderers iterate this each frame to draw claim overlays
     * / map cells. Mutations go through {@link #updateChunk}; the view doesn't support direct edits.
     */
    public Map<ChunkPos, List<ResourceLocation>> factionsByChunk(ResourceLocation dimension) {
        return Collections.unmodifiableMap(chunksForDimension(dimension));
    }

    /** Counts how many chunks in the cache list {@code factionId} as a claimant. Used by the inspector. */
    public int chunkCountForFaction(ResourceLocation dimension, ResourceLocation factionId) {
        var count = 0;
        for (var ids : chunksForDimension(dimension).values()) {
            if (ids.contains(factionId)) {
                count++;
            }
        }
        return count;
    }

    public void clear() {
        factionsByDimension.clear();
        playerOwnerNamesByDimension.clear();
    }

    private Map<ChunkPos, List<ResourceLocation>> chunksForDimension(ResourceLocation dimension) {
        return factionsByDimension.getOrDefault(dimension, Map.of());
    }
}
