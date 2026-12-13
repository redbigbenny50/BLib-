package com.blib.mod.client.blood;

import it.unimi.dsi.fastutil.longs.Long2LongOpenHashMap;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.SectionPos;
import net.minecraft.world.level.ChunkPos;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;

import com.blib.mod.common.blood.BloodRecord;
import com.blib.mod.common.blood.BloodStore;

/**
 * Blood this player was not there to see: notes the server sends for nearby chunks on arrival, laid down a few at a
 * time within a per-tick budget (1 ms, rising to 3 and 5 ms under load) once their blocks have loaded. Each note id is
 * used once. Idle cost is nil: waiting notes are grouped by chunk and checked once a second.
 */
final class BloodReplay {

    /** Notes held at most, ready and set aside together; past it the oldest ready ones are let go. */
    private static final int MAX_HELD = 6000;

    /** Time spent laying old blood down per tick, beyond the first note: 1 ms when only a little is waiting. */
    private static final long BUDGET_NANOS = 1_000_000L;

    /**
     * With more than {@link #BUSY_NOTES} waiting the budget is 3 ms a tick, and with more than {@link #FLOOD_NOTES} it
     * is 5 ms, so a big battlefield fills in several times sooner. It falls back by itself as the backlog drains.
     */
    private static final long BUSY_BUDGET_NANOS = 3_000_000L;

    private static final long FLOOD_BUDGET_NANOS = 5_000_000L;

    private static final int BUSY_NOTES = 60;

    private static final int FLOOD_NOTES = 400;

    /** Ready to be laid down, nearest first as they arrived. */
    private static final ArrayDeque<BloodRecord> READY = new ArrayDeque<>();

    /** Set aside until their chunk reaches this player, by chunk. */
    private static final Long2ObjectOpenHashMap<ArrayList<BloodRecord>> WAITING = new Long2ObjectOpenHashMap<>();

    private static int waiting;

    /** Notes already shown, with when they happened (to forget them once they are too old to come again). */
    private static final Long2LongOpenHashMap SEEN = new Long2LongOpenHashMap();

    /** Trail marks are grouped into spans of this many ticks. */
    private static final long TRAIL_SPAN = 100L;

    /**
     * Chunks where this player watched a mob bleed live, by 5 second span. The server's stored trail notes for those
     * chunks and times are skipped when they come back, or each trail would be drawn twice.
     */
    private static final Long2LongOpenHashMap LIVE_TRAILS = new Long2LongOpenHashMap();

    private BloodReplay() {}

    private static long trailKey(int chunkX, int chunkZ, long span) {
        return ChunkPos.asLong(chunkX, chunkZ) ^ span * 0x9E3779B97F4A7C15L;
    }

    /** A mob is bleeding live in front of this player here and now. */
    static void markLiveTrail(double x, double z, long time) {
        LIVE_TRAILS.put(trailKey(SectionPos.blockToSectionCoord(x), SectionPos.blockToSectionCoord(z), time / TRAIL_SPAN), time);
    }

    /** {@return whether this is a stored trail note for a trail this player already watched being laid} */
    private static boolean trailSeenLive(BloodRecord record) {
        if (record.kind() != BloodRecord.KIND_DRIP || LIVE_TRAILS.isEmpty()) {
            return false;
        }

        var chunkX = SectionPos.blockToSectionCoord(record.x());
        var chunkZ = SectionPos.blockToSectionCoord(record.z());
        var span = record.time() / TRAIL_SPAN;

        // The span either side too: client and server clocks can be a tick or two apart.
        return LIVE_TRAILS.containsKey(trailKey(chunkX, chunkZ, span))
            || LIVE_TRAILS.containsKey(trailKey(chunkX, chunkZ, span - 1))
            || LIVE_TRAILS.containsKey(trailKey(chunkX, chunkZ, span + 1));
    }

    /** {@return whether this note is new} Remembers it, so it is only ever shown once. */
    static boolean firstSight(BloodRecord record) {
        if (record.id() == 0L) {
            return true;
        }

        if (SEEN.containsKey(record.id())) {
            return false;
        }

        SEEN.put(record.id(), record.time());
        return true;
    }

    static void offer(List<BloodRecord> records) {
        for (var record : records) {
            offer(record);
        }
    }

    static void offer(BloodRecord record) {
        if (!firstSight(record) || trailSeenLive(record)) {
            return;
        }

        READY.addLast(record);

        while (READY.size() + waiting > MAX_HELD && !READY.isEmpty()) {
            READY.pollFirst();
        }
    }

    static void tick(ClientLevel level) {
        var now = level.getGameTime();
        var lifeTicks = Math.min(BloodStore.KEEP_TICKS, BloodConfig.stainSeconds * 20L);

        if (now % 600 == 0 && !SEEN.isEmpty()) {
            SEEN.long2LongEntrySet().removeIf(entry -> now - entry.getLongValue() > BloodStore.KEEP_TICKS + 1200L);
        }

        if (now % 600 == 0 && !LIVE_TRAILS.isEmpty()) {
            LIVE_TRAILS.long2LongEntrySet().removeIf(entry -> now - entry.getLongValue() > BloodStore.KEEP_TICKS + 1200L);
        }

        // Once a second: chunks that have arrived hand their notes back; ones too old by now are dropped.
        if (waiting > 0 && now % 20 == 0) {
            var iterator = WAITING.long2ObjectEntrySet().fastIterator();

            while (iterator.hasNext()) {
                var entry = iterator.next();
                var list = entry.getValue();
                // Notes are not in time order (they arrive sorted by distance), so drop the old ones one by one.
                var before = list.size();
                list.removeIf(record -> now - record.time() >= lifeTicks);
                waiting -= before - list.size();

                if (list.isEmpty()) {
                    iterator.remove();
                } else if (level.hasChunk(ChunkPos.getX(entry.getLongKey()), ChunkPos.getZ(entry.getLongKey()))) {
                    waiting -= list.size();
                    READY.addAll(list);
                    iterator.remove();
                }
            }
        }

        if (READY.isEmpty() || BloodConfig.hidden) {
            return;
        }

        var start = System.nanoTime();
        var done = 0;
        // Decided once a tick from how much is waiting.
        var budget = READY.size() > FLOOD_NOTES ? FLOOD_BUDGET_NANOS : READY.size() > BUSY_NOTES ? BUSY_BUDGET_NANOS : BUDGET_NANOS;

        while (!READY.isEmpty()) {
            if (done > 0 && System.nanoTime() - start > budget) {
                return;
            }

            var record = READY.pollFirst();

            if (now - record.time() >= lifeTicks) {
                continue;
            }

            var chunkX = SectionPos.blockToSectionCoord(record.x());
            var chunkZ = SectionPos.blockToSectionCoord(record.z());

            if (!level.hasChunk(chunkX, chunkZ)) {
                WAITING.computeIfAbsent(ChunkPos.asLong(chunkX, chunkZ), key -> new ArrayList<>()).add(record);
                waiting++;
                continue;
            }

            BloodClient.replay(level, record);
            done++;
        }
    }

    static void clear() {
        READY.clear();
        WAITING.clear();
        waiting = 0;
        SEEN.clear();
        LIVE_TRAILS.clear();
    }
}
