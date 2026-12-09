package com.blib.internal.client.posteffect;

import org.jetbrains.annotations.ApiStatus;

/**
 * Render-thread flag set while a held item draws. Patched shaders then write mask {@code 0.875}, which the thermal post
 * shader passes through in original colour so held items stay readable.
 */
@ApiStatus.Internal
public final class BLibHeldItemRenderState {

    private static int depth;

    private BLibHeldItemRenderState() {
        throw new UnsupportedOperationException();
    }

    /** Push: enter held-item rendering scope. Re-entrant via depth count so nested calls compose correctly. */
    public static void push() {
        depth++;
    }

    /** Pop: leave held-item rendering scope. Re-entrant via depth count. */
    public static void pop() {
        if (depth > 0) {
            depth--;
        }
    }

    public static boolean isActive() {
        return depth > 0;
    }
}
