package com.blib.internal.client.posteffect;

import org.jetbrains.annotations.ApiStatus;

/**
 * Render-thread flag set around entity draws that should blend into the world background instead of reading as
 * foreground entities. Patched shaders pack it into {@code entityMask.g} via {@link BLibGbufferUniforms}.
 * <p>
 * Two lanes (A and B) allow per-side flags during a vision transition, packed as {@code 0.25 * laneA + 0.5 * laneB};
 * single-lane callers use A. Unrelated to potion invisibility.
 */
@ApiStatus.Internal
public final class BLibBackgroundEntityRenderState {

    private static int depthA;

    private static int depthB;

    private BLibBackgroundEntityRenderState() {
        throw new UnsupportedOperationException();
    }

    /** Push lane A. Re-entrant via depth count so nested calls compose correctly. */
    public static void pushA() {
        depthA++;
    }

    /** Pop lane A. Safe to call without a matching push (no-ops). */
    public static void popA() {
        if (depthA > 0) {
            depthA--;
        }
    }

    /** Push lane B. Re-entrant via depth count. */
    public static void pushB() {
        depthB++;
    }

    /** Pop lane B. Safe to call without a matching push (no-ops). */
    public static void popB() {
        if (depthB > 0) {
            depthB--;
        }
    }

    public static boolean isActiveA() {
        return depthA > 0;
    }

    public static boolean isActiveB() {
        return depthB > 0;
    }
}
