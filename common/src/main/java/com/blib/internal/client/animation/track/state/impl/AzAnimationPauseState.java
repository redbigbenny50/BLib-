package com.blib.internal.client.animation.track.state.impl;

import com.blib.internal.client.animation.track.state.AzAnimationStateKind;
import com.blib.internal.client.animation.track.state.machine.AzAnimationTrackStateMachine;

public final class AzAnimationPauseState<T> extends AzAnimationPlayState<T> {

    public AzAnimationPauseState() {}

    @Override
    public AzAnimationStateKind kind() {
        return AzAnimationStateKind.PAUSE;
    }

    @Override
    public void onEnter(AzAnimationTrackStateMachine.Context<T> context) {
        // Do nothing, because the pause state shouldn't reset on enter.
    }

    @Override
    public void onUpdate(AzAnimationTrackStateMachine.Context<T> context) {
        // Runs the play state's update so the held pose is still drawn; the timer holds its tick while paused.
        super.onUpdate(context);
    }
}
