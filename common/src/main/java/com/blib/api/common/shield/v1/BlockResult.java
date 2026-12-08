package com.blib.api.common.shield.v1;

/**
 * Per-hit decision returned from {@link BLibShieldItem#onBlocked}.
 *
 * @param damageReduction      fraction of the incoming damage absorbed, 0 to 1
 * @param disable              whether to put the item on cooldown after this hit (players only)
 * @param disableDurationTicks cooldown length in ticks when {@code disable} is true
 */
public record BlockResult(
    float damageReduction,
    boolean disable,
    int disableDurationTicks
) {

    public BlockResult {
        if (damageReduction < 0f || damageReduction > 1f) {
            throw new IllegalArgumentException("damageReduction must be in [0, 1], got " + damageReduction);
        }
        if (disable && disableDurationTicks <= 0) {
            throw new IllegalArgumentException("disableDurationTicks must be positive when disable=true, got " + disableDurationTicks);
        }
    }

    /** Block the entire hit, do not disable. */
    public static BlockResult fullBlock() {
        return new BlockResult(1f, false, 0);
    }

    /** Block a fraction of the hit, do not disable. */
    public static BlockResult partial(float reduction) {
        return new BlockResult(reduction, false, 0);
    }

    /** Block the entire hit and disable the shield for the given tick count. */
    public static BlockResult blockedAndDisabled(int disableDurationTicks) {
        return new BlockResult(1f, true, disableDurationTicks);
    }

    /** Let the full hit through (no reduction, no disable). Useful for ignoring specific damage sources. */
    public static BlockResult passThrough() {
        return new BlockResult(0f, false, 0);
    }
}
