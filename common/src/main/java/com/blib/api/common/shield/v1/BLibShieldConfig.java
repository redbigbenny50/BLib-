package com.blib.api.common.shield.v1;

import net.minecraft.sounds.SoundEvent;
import org.jetbrains.annotations.Nullable;

/**
 * Static configuration for a {@link BLibShieldItem}. Per-hit decisions are made by {@link BLibShieldItem#onBlocked}.
 *
 * @param useDuration       ticks returned from {@code Item.getUseDuration}; vanilla shields use 72000
 * @param blockAngleDegrees total width of the front block cone in degrees; 360 blocks from any side, vanilla is ~100
 * @param blockSound        sound played when a hit is blocked, or {@code null} for none
 */
public record BLibShieldConfig(
    int useDuration,
    float blockAngleDegrees,
    @Nullable SoundEvent blockSound
) {

    public BLibShieldConfig {
        if (useDuration <= 0) {
            throw new IllegalArgumentException("useDuration must be positive, got " + useDuration);
        }
        if (blockAngleDegrees <= 0 || blockAngleDegrees > 360) {
            throw new IllegalArgumentException("blockAngleDegrees must be in (0, 360], got " + blockAngleDegrees);
        }
    }
}
