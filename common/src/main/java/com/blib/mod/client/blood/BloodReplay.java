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
 * Dec 6 - blood this player was not there to see. The server keeps a note of everything that bled for as long as a
 * stain lasts and sends the notes for the chunks around a player who has just arrived (logged in, walked up, changed
 * dimension). They wait here and are laid down a few at a time - within a time budget, and only once the blocks they
 * landed on have reached this player - so a battlefield coming into view never stalls a frame. The budget is 1 ms a
 * tick, rising to 3 and then 5 ms while a lot is waiting.
 * <p>
 * Each note is used once: a hit seen live is remembered by its id, so the same note arriving again later (walking away
 * and back) does nothing.
 * </p>
 * <p>
 * What it costs while idle: nothing. Notes whose chunk has not arrived are set aside by chunk and only the chunks are
 * asked about, once a second - never every note every tick.
 * </p>
 */
final class BloodReplay {

    /** Notes held at most, ready and set aside together; past it the oldest ready ones are let go. */
    private static final int MAX_HELD = 6000;

    /** Time spent laying old blood down per tick, beyond the first note: 1 ms when only a little is waiting. */
    private static final long BUDGET_NANOS = 1_000_000L;

    /**
     * Dec 6 - [stated] "if theres a large battlefield can we temporarily up the limit to say 3 ms or even 5". With more
     * than {@link #BUSY_NOTES} waiting the budget is 3 ms a tick, and with more than {@link #FLOOD_NOTES} it is 5 ms,
     * so a big battlefield fills in several times sooner. It falls back by itself as the backlog drains.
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

    private BloodReplay() {}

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
        if (!firstSight(record)) {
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

        // Once a second: chunks that have arrived hand their notes back; ones too old by now are dropped.
        if (waiting > 0 && now % 20 == 0) {
            var iterator = WAITING.long2ObjectEntrySet().fastIterator();

            while (iterator.hasNext()) {
                var entry = iterator.next();
                var list = entry.getValue();
                var newest = list.get(list.size() - 1);

                if (now - newest.time() >= lifeTicks) {
                    waiting -= list.size();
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
    }
}
