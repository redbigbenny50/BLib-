package com.blib.api.common.pathfinding.v1.search;

import org.jetbrains.annotations.ApiStatus;

import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

/**
 * The life of one background path search, so a pathfinder never runs two searches on its shared state at once.
 * Cancelling a future does not stop running code, so {@link #abandonAndAwait} asks the search to stop and waits for it;
 * the search checks {@link #shouldStop()} each step. States: QUEUED -&gt; RUNNING -&gt; DONE, or QUEUED -&gt; SKIPPED,
 * each by compare-and-set.
 */
@ApiStatus.Internal
final class SearchTicket {

    private static final int QUEUED = 0;

    private static final int RUNNING = 1;

    private static final int DONE = 2;

    private static final int SKIPPED = 3;

    private final AtomicInteger state = new AtomicInteger(QUEUED);

    private final CountDownLatch finished = new CountDownLatch(1);

    private volatile boolean stopRequested;

    /** Called by the background task before any work. False means it was abandoned in the queue: do nothing. */
    boolean tryStart() {
        return state.compareAndSet(QUEUED, RUNNING);
    }

    /** Checked on every step of the search loops. */
    boolean shouldStop() {
        return stopRequested;
    }

    /** Called by the background task as its very last act, after all cleanup. */
    void finish() {
        state.set(DONE);
        finished.countDown();
    }

    /**
     * Asks the search to stop and waits until it has. Returns true once it is not running (at once if it never started
     * or already finished), or false if it was still running after {@code timeoutMillis}.
     */
    boolean abandonAndAwait(long timeoutMillis) {
        stopRequested = true;

        if (state.compareAndSet(QUEUED, SKIPPED)) {
            return true;
        }

        if (state.get() != RUNNING) {
            return true;
        }

        try {
            return finished.await(timeoutMillis, TimeUnit.MILLISECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }
}
