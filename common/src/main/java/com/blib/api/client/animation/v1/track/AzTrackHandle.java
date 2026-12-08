package com.blib.api.client.animation.v1.track;

/**
 * A typed track identifier, declared as a {@code static final} on the owning animator and used with
 * {@link com.blib.api.client.animation.v1.command.AzTarget#track(AzTrackHandle)}. Catches name typos at compile time.
 * Commands aren't generic, so a mismatched handle is looked up by name and skipped if the track is missing.
 */
public final class AzTrackHandle<T> {

    private final String name;

    private AzTrackHandle(String name) {
        this.name = name;
    }

    /**
     * Declares a track handle with the given name, scoped to the animatable type {@code T}. The handle is a pure
     * compile-time tag — it does not register the track. Pair with
     * {@link AzAnimationTrackContainer#register(AzTrackHandle, AzAnimationTrack)} inside the animator's
     * {@code registerTracks(...)} to bind the handle to a real track.
     */
    public static <T> AzTrackHandle<T> declare(String name) {
        return new AzTrackHandle<>(name);
    }

    public String name() {
        return name;
    }
}
