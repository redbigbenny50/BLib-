package com.blib.internal.client.posteffect;

import org.jetbrains.annotations.ApiStatus;

/**
 * Render-thread material ID for entity draws, written to the {@code entityMaterialId} attachment. Opaque to BLib; a
 * consumer's post shader decides what it means. Stack-based so a passenger restores its mount's ID.
 * <p>
 * The uniform is pushed when the batch flushes, so callers needing per-entity accuracy must end the batch at the
 * boundary.
 */
@ApiStatus.Internal
public final class BLibMaterialIdRenderState {

    private static final int MAX_DEPTH = 64;

    private static final int[] STACK = new int[MAX_DEPTH];

    private static int depth;

    private BLibMaterialIdRenderState() {
        throw new UnsupportedOperationException();
    }

    public static void push(int materialId) {
        if (depth < MAX_DEPTH) {
            STACK[depth] = materialId & 0xFF;
        }

        depth++;
    }

    public static void pop() {
        if (depth > 0) {
            depth--;
        }
    }

    /** @return the innermost pushed ID, or 0 when nothing is in scope. */
    public static int current() {
        if (depth <= 0) {
            return 0;
        }

        return STACK[Math.min(depth, MAX_DEPTH) - 1];
    }
}
