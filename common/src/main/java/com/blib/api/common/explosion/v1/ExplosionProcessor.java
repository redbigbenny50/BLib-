package com.blib.api.common.explosion.v1;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import com.blib.api.common.server.v1.ServerScheduler;

/**
 * Runs an explosion one cycle per server tick via {@link ServerScheduler}. The batch halves (down to
 * {@code MINIMUM_BLOCKS_PER_CYCLE}) when a cycle overruns {@link ExplosionConfig#maxMillisecondsPerCycle()} and
 * doubles, up to the ceiling, when under half budget. The sampling loop runs millions of times, so it uses a plain
 * array and indexed loop.
 * <p>
 * Every block read and change goes through the level, which loads (or even generates) a missing chunk on the spot and
 * stalls the server thread. So the blast's chunks, plus a two-block border for the rim's neighbour updates, are held by
 * a ticket for the length of the carve, and no block is sampled until all of them are loaded. Waiting cycles still run
 * the cycle callbacks with nothing sampled, so saved progress keeps being written.
 */
public class ExplosionProcessor {

    private static final Direction[] DIRECTIONS = Direction.values();

    /**
     * Floor for the adaptive batch. Below this the explosion would crawl even on hardware that is simply having a bad
     * second, and progress matters more than perfect smoothness.
     */
    private static final int MINIMUM_BLOCKS_PER_CYCLE = 256;

    /**
     * Opening batch. Small enough that no machine can stall on the first cycle; the adaptation below raises it within a
     * handful of cycles if there is headroom.
     */
    private static final int INITIAL_BLOCKS_PER_CYCLE = 1024;

    /** How many visited positions pass between clock checks while sampling: a few hundred microseconds of work. */
    private static final int CLOCK_CHECK_INTERVAL = 4096;

    /**
     * Keeps the blast's chunks loaded (full, not ticking) while it carves. Each explosion has its own number, so two
     * overlapping blasts never remove each other's ticket.
     */
    private static final TicketType<Integer> CARVE_TICKET = TicketType.create("blib_explosion_carve", Integer::compareTo);

    private static final AtomicInteger NEXT_TICKET_ID = new AtomicInteger();

    private final int ticketId = NEXT_TICKET_ID.incrementAndGet();

    private boolean ticketsPlaced;

    private boolean chunksReady;

    private final Explosion explosion;

    private final ExplosionCursor[] cursors;

    private int blocksPerCycle;

    /** Set when the last cycle's sampling ran out of time before it filled its batch. */
    private boolean cutShortByClock;

    public ExplosionProcessor(Explosion explosion) {
        this.explosion = explosion;
        this.cursors = new ExplosionCursor[DIRECTIONS.length];

        for (var i = 0; i < DIRECTIONS.length; i++) {
            cursors[i] = new ExplosionCursor(explosion, DIRECTIONS[i]);
        }

        this.blocksPerCycle = Math.min(INITIAL_BLOCKS_PER_CYCLE, explosion.config().blockSampleCountPerCycle());
    }

    public void process() {
        processBatch(explosion.config().cycleDelayInTicks());
    }

    private void processBatch(int delayBetweenCycles) {
        try {
            runCycle(delayBetweenCycles);
        } catch (RuntimeException exception) {
            // The scheduler logs it and the carve stops for good, so its chunks are let go.
            releaseChunks();
            throw exception;
        }
    }

    private void runCycle(int delayBetweenCycles) {
        var callbacks = explosion.callbacks();
        var config = explosion.config();
        var startedAtNanos = System.nanoTime();

        callbacks.onCycleStart();

        List<BlockPos> blocksToSample;

        if (canAnyWallMoveFurther() && !chunksLoaded()) {
            blocksToSample = List.of();
        } else {
            var budgetNanos = config.maxMillisecondsPerCycle() * 1_000_000L;
            blocksToSample = sampleBlocks(blocksPerCycle, budgetNanos > 0 ? startedAtNanos + budgetNanos : Long.MAX_VALUE);

            for (var i = 0; i < blocksToSample.size(); i++) {
                callbacks.onBlockSample(explosion, blocksToSample.get(i));
            }

            // A cycle cut short while crossing air or protected blocks says nothing about the batch size, so it is
            // kept.
            if (!cutShortByClock) {
                adaptBatchSize(System.nanoTime() - startedAtNanos, config);
            }
        }

        callbacks.onCycleFinish(blocksToSample);

        if (canAnyWallMoveFurther()) {
            ServerScheduler.schedule(
                () -> processBatch(delayBetweenCycles),
                Duration.ofMillis(delayBetweenCycles * 50L)
            );
        } else {
            releaseChunks();
            callbacks.onExplosionFinish();
        }
    }

    /**
     * Places the carve's tickets the first time it is asked, then reports whether every chunk in the square is loaded.
     * Once they all are, the tickets keep them so, and the square is not checked again.
     */
    private boolean chunksLoaded() {
        if (chunksReady) {
            return true;
        }

        var chunkSource = explosion.level().getChunkSource();
        var ready = true;

        for (var chunkX = minChunkX(); chunkX <= maxChunkX(); chunkX++) {
            for (var chunkZ = minChunkZ(); chunkZ <= maxChunkZ(); chunkZ++) {
                if (!ticketsPlaced) {
                    chunkSource.addRegionTicket(CARVE_TICKET, new ChunkPos(chunkX, chunkZ), 0, ticketId);
                }

                if (ready && chunkSource.getChunkNow(chunkX, chunkZ) == null) {
                    ready = false;
                }
            }
        }

        ticketsPlaced = true;
        chunksReady = ready;

        return ready;
    }

    private void releaseChunks() {
        if (!ticketsPlaced) {
            return;
        }

        ticketsPlaced = false;
        chunksReady = false;

        var chunkSource = explosion.level().getChunkSource();

        for (var chunkX = minChunkX(); chunkX <= maxChunkX(); chunkX++) {
            for (var chunkZ = minChunkZ(); chunkZ <= maxChunkZ(); chunkZ++) {
                chunkSource.removeRegionTicket(CARVE_TICKET, new ChunkPos(chunkX, chunkZ), 0, ticketId);
            }
        }
    }

    /** Blocks past the blast's edge that are also held: a rim block's shape update reads its neighbours' neighbours. */
    private static final int BORDER_BLOCKS = 2;

    // The blast's horizontal reach plus the border, in chunks.
    private int minChunkX() {
        return (explosion.config().centerBlockPosition().getX() - horizontalRadius(Direction.WEST) - BORDER_BLOCKS) >> 4;
    }

    private int maxChunkX() {
        return (explosion.config().centerBlockPosition().getX() + horizontalRadius(Direction.EAST) + BORDER_BLOCKS) >> 4;
    }

    private int minChunkZ() {
        return (explosion.config().centerBlockPosition().getZ() - horizontalRadius(Direction.NORTH) - BORDER_BLOCKS) >> 4;
    }

    private int maxChunkZ() {
        return (explosion.config().centerBlockPosition().getZ() + horizontalRadius(Direction.SOUTH) + BORDER_BLOCKS) >> 4;
    }

    private int horizontalRadius(Direction direction) {
        return Math.max(0, explosion.config().directionToRadiusMap().getOrDefault(direction, 0));
    }

    /**
     * Saves each wall's progress so an interrupted explosion resumes instead of restarting (a restart would transform
     * blocks twice). Cursors are in {@link Direction#values()} order; the adaptive batch size is not saved and
     * re-adapts.
     */
    public int[] saveState() {
        var state = new int[cursors.length * ExplosionCursor.STATE_LENGTH];

        for (var i = 0; i < cursors.length; i++) {
            System.arraycopy(cursors[i].saveState(), 0, state, i * ExplosionCursor.STATE_LENGTH, ExplosionCursor.STATE_LENGTH);
        }

        return state;
    }

    /**
     * Restores progress captured by {@link #saveState()}.
     */
    public void restoreState(int[] state) {
        var expectedLength = cursors.length * ExplosionCursor.STATE_LENGTH;

        if (state == null || state.length != expectedLength) {
            throw new IllegalArgumentException(
                "Expected " + expectedLength + " ints of explosion state, got " + (state == null ? "null" : state.length)
            );
        }

        var cursorState = new int[ExplosionCursor.STATE_LENGTH];

        for (var i = 0; i < cursors.length; i++) {
            System.arraycopy(state, i * ExplosionCursor.STATE_LENGTH, cursorState, 0, ExplosionCursor.STATE_LENGTH);
            cursors[i].restoreState(cursorState);
        }
    }

    private void adaptBatchSize(long elapsedNanos, ExplosionConfig config) {
        var budgetNanos = config.maxMillisecondsPerCycle() * 1_000_000L;

        if (budgetNanos <= 0) {
            return;
        }

        if (elapsedNanos > budgetNanos) {
            blocksPerCycle = Math.max(MINIMUM_BLOCKS_PER_CYCLE, blocksPerCycle / 2);
        } else if (elapsedNanos * 2 < budgetNanos) {
            blocksPerCycle = Math.min(config.blockSampleCountPerCycle(), blocksPerCycle * 2);
        }
    }

    /**
     * Only accepted positions count toward the batch, so a wall crossing air, bedrock or protected blocks could
     * otherwise visit the rest of the crater in one tick. The clock is checked every {@link #CLOCK_CHECK_INTERVAL}
     * visits and the cycle ends at the deadline; the cursors keep their place, so the next cycle carries on from there.
     */
    private List<BlockPos> sampleBlocks(int maxBlocksPerCycle, long deadlineNanos) {
        var count = 0;
        var sampledBlocks = new ArrayList<BlockPos>(maxBlocksPerCycle);
        var samplerPredicate = explosion.samplerPredicate();
        var sinceClockCheck = 0;
        cutShortByClock = false;

        while (count < maxBlocksPerCycle && canAnyWallMoveFurther()) {
            for (var cursor : cursors) {
                if (count >= maxBlocksPerCycle) {
                    break;
                }

                if (!cursor.canExpandFurther()) {
                    continue;
                }

                var pos = cursor.next();
                sinceClockCheck++;

                if (cursor.owns(pos) && samplerPredicate.test(explosion, pos)) {
                    sampledBlocks.add(pos);
                    count++;
                }
            }

            if (sinceClockCheck >= CLOCK_CHECK_INTERVAL) {
                sinceClockCheck = 0;

                if (deadlineNanos != Long.MAX_VALUE && System.nanoTime() - deadlineNanos > 0) {
                    cutShortByClock = count < maxBlocksPerCycle && canAnyWallMoveFurther();
                    break;
                }
            }
        }

        return sampledBlocks;
    }

    private boolean canAnyWallMoveFurther() {
        for (var cursor : cursors) {
            if (cursor.canExpandFurther()) {
                return true;
            }
        }

        return false;
    }
}
