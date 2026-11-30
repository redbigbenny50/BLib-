package com.blib.internal.client.animation.primitive;

import com.blib.internal.client.animation.track.keyframe.AzBoneAnimation;

/**
 * A baked animation clip.
 *
 * @param defaults    playback defaults authored in the animation JSON ({@code loop}, {@code repeat_times},
 *                    {@code freeze_at}), used when a command doesn't say otherwise
 * @param poseWeights AzureLib 3.2.7 (ported Nov 26) - pose modifier weights the animation sets while it plays, authored
 *                    in the animation JSON's {@code azurelib:pose_weights}; see AzPoseWeights
 */
public record AzBakedAnimation(
    String name,
    double length,
    AzBoneAnimation[] boneAnimations,
    AzKeyframes keyframes,
    AzAnimationDefaults defaults,
    AzPoseWeights poseWeights
) {

    public AzBakedAnimation {
        poseWeights = poseWeights == null ? AzPoseWeights.NONE : poseWeights;
    }

    public AzBakedAnimation(
        String name,
        double length,
        AzBoneAnimation[] boneAnimations,
        AzKeyframes keyframes,
        AzAnimationDefaults defaults
    ) {
        this(name, length, boneAnimations, keyframes, defaults, AzPoseWeights.NONE);
    }

    public AzBakedAnimation(String name, double length, AzBoneAnimation[] boneAnimations, AzKeyframes keyframes) {
        this(name, length, boneAnimations, keyframes, AzAnimationDefaults.NONE, AzPoseWeights.NONE);
    }
}
