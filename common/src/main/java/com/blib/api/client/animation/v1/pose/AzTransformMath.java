package com.blib.api.client.animation.v1.pose;

/**
 * Per-channel blend rules shared by animation controllers and the pose layer: {@link #blend} for overrides,
 * {@link #additive} for rotation and position offsets, {@link #additiveScale} for scale ratios.
 */
public final class AzTransformMath {

    private AzTransformMath() {}

    public static float blend(float from, float to, float weight) {
        return from + (to - from) * weight;
    }

    public static float additive(float base, float value, float bind, float weight) {
        return base + (value - bind) * weight;
    }

    public static float additiveScale(float base, float value, float bind, float weight) {
        return base * blend(1, ratio(value, bind), weight);
    }

    public static float ratio(float value, float bindScale) {
        return bindScale == 0 ? value : value / bindScale;
    }
}
