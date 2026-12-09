package com.blib.api.client.animation.v1.command.policy;

/**
 * What {@link AzDispatchMode#PLAY_IF_NOT_PLAYING} does when the new sequence has the same animation names but
 * different stage properties (speed, easing). Lets callers retune a running animation instead of restarting it.
 */
public enum OnPropertiesChanged {

    /**
     * Treat the dispatched sequence as a new sequence and restart from frame 0. This matches today's implicit behavior
     * (sequence equality includes properties).
     */
    RESTART,

    /**
     * Treat the dispatched sequence as the same sequence if the animation names and play behaviors match, ignoring
     * retunable per-stage property differences. The track keeps playing without restart; any track-level setters in the
     * same command (e.g. {@code setSpeed}) still apply their changes.
     */
    UPDATE_IN_PLACE
}
