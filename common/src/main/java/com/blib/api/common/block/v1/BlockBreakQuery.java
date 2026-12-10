package com.blib.api.common.block.v1;

import java.util.function.BooleanSupplier;

/**
 * Asking whether a player may break a block by firing the loader's break event (so claim and protection mods answer),
 * without anything acting on it as a real break. Listeners that change the world on a break (taking a facade cover off
 * a pipe) check {@link #isAsking()} and do nothing then. Used for gunfire and quarry permission checks: before this,
 * one bullet, or one quarry check, popped the cover off a covered pipe.
 */
public final class BlockBreakQuery {

    private static final ThreadLocal<int[]> DEPTH = ThreadLocal.withInitial(() -> new int[1]);

    private BlockBreakQuery() {}

    /** Runs {@code question} (which fires the break event) marked as a question, and returns its answer. */
    public static boolean ask(BooleanSupplier question) {
        var depth = DEPTH.get();
        depth[0]++;

        try {
            return question.getAsBoolean();
        } finally {
            depth[0]--;
        }
    }

    /** Whether the break event running now is only a question (see {@link #ask}). */
    public static boolean isAsking() {
        return DEPTH.get()[0] > 0;
    }
}
