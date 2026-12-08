package com.blib.internal.client.animation.track.state;

/**
 * Outcome of a state machine transition: {@link Applied} (legal, exit/enter hooks ran), {@link AlreadyInState} (already
 * there, nothing ran) or {@link Rejected} (not allowed from the current state, nothing ran). {@link #isApplied()} is
 * true for {@link Applied} and {@link AlreadyInState}.
 */
public sealed interface AzTransitionResult {

    /**
     * True if the requested target state is now (or already was) the current state.
     */
    boolean isApplied();

    /**
     * The state the machine ended up in after this attempt.
     */
    AzAnimationStateKind currentState();

    record Applied(
        AzAnimationStateKind from,
        AzAnimationStateKind to
    ) implements AzTransitionResult {

        @Override
        public boolean isApplied() {
            return true;
        }

        @Override
        public AzAnimationStateKind currentState() {
            return to;
        }
    }

    record AlreadyInState(AzAnimationStateKind state) implements AzTransitionResult {

        @Override
        public boolean isApplied() {
            return true;
        }

        @Override
        public AzAnimationStateKind currentState() {
            return state;
        }
    }

    record Rejected(
        AzAnimationStateKind from,
        AzAnimationStateKind requested
    ) implements AzTransitionResult {

        @Override
        public boolean isApplied() {
            return false;
        }

        @Override
        public AzAnimationStateKind currentState() {
            return from;
        }
    }
}
