package com.blib.api.client.animation.v1.pose;

/**
 * One step of procedural posing, run every frame after the controllers. Writes go through {@link AzPoseContext}, so
 * they are weighted, masked and undone before the next frame, and never accumulate. Register in
 * {@code AzAnimator#registerPoseModifiers}.
 *
 * @param <T> the animatable type
 */
@FunctionalInterface
public interface AzPoseModifier<T> {

    void apply(AzPoseContext<T> pose);
}
