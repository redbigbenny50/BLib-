package com.blib.api.client.animation.v1.command.policy;

/**
 * How a track handles a play command relative to what it is already doing. Without a mode, re-dispatching the same
 * sequence restarts {@code PLAY_ONCE} and does nothing for looping, holding or frozen behaviors.
 */
public enum AzDispatchMode {

    /**
     * Always restart from frame 0, regardless of what's currently playing or queued. Clears the queue.
     */
    REPLAY,

    /**
     * If the dispatched sequence is already the active one, no-op. Otherwise behave like {@link #REPLAY}. The "already
     * active" check is governed by {@link OnPropertiesChanged}.
     */
    PLAY_IF_NOT_PLAYING,

    /**
     * Append the dispatched sequence to the end of the queue without interrupting the current animation. If the track
     * is stopped or idle, start the sequence immediately. The behavior when the current animation is endless
     * ({@code LOOP}) is governed by {@link OnBlockedByEndless}.
     */
    ENQUEUE
}
