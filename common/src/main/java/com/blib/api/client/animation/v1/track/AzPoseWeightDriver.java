package com.blib.api.client.animation.v1.track;

import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.Map;

import com.blib.api.client.animation.v1.animator.AzAnimationContext;
import com.blib.api.client.animation.v1.animator.AzAnimator;
import com.blib.api.client.animation.v1.pose.AzPoseLayer;
import com.blib.api.client.animation.v1.pose.AzPoseModifierEntry;
import com.blib.internal.client.animation.primitive.AzBakedAnimation;
import com.blib.internal.client.animation.primitive.AzPoseWeights;
import com.blib.internal.client.animation.primitive.AzQueuedAnimation;
import com.blib.internal.client.animation.track.state.machine.AzAnimationTrackStateMachine;

/**
 * AzureLib 3.2.7 (ported Nov 26) - applies the pose modifier weights an animation authors in its
 * {@code azurelib:pose_weights} while a track plays it: weights fade in as the animation starts, may follow a curve
 * over its length, and are handed back (faded to the modifier's default) when the next animation doesn't set them. One
 * per track; its per-animatable state lives in the animation context's attachments.
 */
final class AzPoseWeightDriver {

    private final AzAnimationTrack<?> controller;

    private final AzAnimator<?, ?> animator;

    AzPoseWeightDriver(AzAnimationTrack<?> controller, AzAnimator<?, ?> animator) {
        this.controller = controller;
        this.animator = animator;
    }

    void update() {
        AzAnimationContext<?> context = animator.context();

        if (context == null) {
            return;
        }

        AzPoseWeightDriver.State state = state(context);
        AzQueuedAnimation current = controller.currentAnimation();
        AzAnimationTrackStateMachine<?> stateMachine = controller.stateMachine();
        AzBakedAnimation active = current == null || stateMachine.isStopped() ? null : current.animation();

        if (active != null && active.poseWeights().isEmpty()) {
            active = null;
        }

        AzPoseLayer<?> layer = context.poseLayer();
        double now = context.timer().getAnimTime();

        if (active != state.applied) {
            switchTo(layer, state, active, now);
        }

        if (active == null) {
            return;
        }

        double animTick = sampleTick(active);

        for (AzPoseWeights.Entry entry : active.poseWeights().entries()) {
            if (entry.track() == null) {
                continue;
            }

            double target = entry.targetAt(animTick);
            double fadeIn = entry.fadeIn();
            double elapsed = now - state.startedAt;

            if (fadeIn > 0 && elapsed < fadeIn) {
                double from = state.startWeight(entry.modifierId(), target);
                double progress = Math.max(0, elapsed / fadeIn);
                layer.setWeight(entry.modifierId(), from + (target - from) * progress);
            } else {
                layer.setWeight(entry.modifierId(), target);
            }
        }
    }

    private void switchTo(AzPoseLayer<?> layer, State state, @Nullable AzBakedAnimation next, double now) {
        AzBakedAnimation previous = state.applied;
        AzPoseWeights nextWeights = next == null ? AzPoseWeights.NONE : next.poseWeights();

        if (previous != null) {
            for (AzPoseWeights.Entry entry : previous.poseWeights().entries()) {
                if (entry.restore() && nextWeights.get(entry.modifierId()) == null) {
                    layer.fadeWeight(entry.modifierId(), defaultWeight(entry.modifierId()), entry.fadeOut());
                }
            }
        }

        state.applied = next;
        state.startedAt = now;
        state.clearStartWeights();

        if (next == null) {
            return;
        }

        double animTick = sampleTick(next);

        for (AzPoseWeights.Entry entry : nextWeights.entries()) {
            String id = entry.modifierId();

            if (entry.track() != null) {
                state.rememberStartWeight(id, layer.getWeight(id));
            } else {
                layer.fadeWeight(id, entry.targetAt(animTick), entry.fadeIn());
            }
        }
    }

    private double sampleTick(AzBakedAnimation animation) {
        if (controller.stateMachine().isTransitioning()) {
            return controller.isPlayingReversed() ? animation.length() : 0;
        }

        return controller.sampleTick();
    }

    private double defaultWeight(String modifierId) {
        AzPoseModifierEntry<?> entry = animator.getPoseModifiers().get(modifierId);
        return entry == null ? 1 : entry.defaultWeight();
    }

    private State state(AzAnimationContext<?> context) {
        return (State) context.attachments().computeIfAbsent(this, ignored -> new State());
    }

    private static final class State {

        private @Nullable AzBakedAnimation applied;

        private double startedAt;

        private final Map<String, Double> startWeights = new HashMap<>(4);

        double startWeight(String modifierId, double fallback) {
            Double weight = startWeights.get(modifierId);
            return weight == null ? fallback : weight;
        }

        void rememberStartWeight(String modifierId, double weight) {
            startWeights.put(modifierId, weight);
        }

        void clearStartWeights() {
            startWeights.clear();
        }
    }
}
