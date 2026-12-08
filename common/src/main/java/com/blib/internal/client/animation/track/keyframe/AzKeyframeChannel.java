package com.blib.internal.client.animation.track.keyframe;

import it.unimi.dsi.fastutil.doubles.Double2DoubleFunction;
import org.jetbrains.annotations.Nullable;

import java.util.List;

import com.blib.mod.BLib;

/**
 * A baked, immutable snapshot of one axis of keyframes (e.g. one bone's X rotation).
 * <p>
 * Precomputes each keyframe's end time and, where possible, its easing curve, so lookups are a hint check
 * ({@link #locate(double, int)}) or a binary search ({@link #search(double)}) with no allocation.
 */
@SuppressWarnings("unused")
public final class AzKeyframeChannel {

    /** A channel with no keyframes. */
    public static final AzKeyframeChannel EMPTY = new AzKeyframeChannel(List.of());

    /**
     * How many keyframes a cached lookup walks before giving up and binary searching instead. Normal playback moves at
     * most one keyframe per frame, so this only matters for jumps (looping back to the start, seeking).
     */
    private static final int SCAN_LIMIT = 4;

    private final AzKeyframe<?>[] frames;

    /** {@code endTimes[i]} is the tick keyframe {@code i} ends at; it starts at {@code endTimes[i - 1]} (or 0). */
    private final double[] endTimes;

    /** {@code transformers[i]} is keyframe {@code i}'s baked easing curve, or {@code null} if resolved at playback. */
    private final Double2DoubleFunction[] transformers;

    public AzKeyframeChannel(List<? extends AzKeyframe<?>> keyframes) {
        var size = keyframes.size();

        this.frames = new AzKeyframe<?>[size];
        this.endTimes = new double[size];
        this.transformers = new Double2DoubleFunction[size];

        var total = 0D;

        for (var i = 0; i < size; i++) {
            var frame = keyframes.get(i);
            total += frame.length();
            this.frames[i] = frame;
            this.endTimes[i] = total;
            this.transformers[i] = resolveTransformer(frame);
        }
    }

    @Nullable
    private static Double2DoubleFunction resolveTransformer(AzKeyframe<?> frame) {
        var easingType = frame.easingType();

        if (easingType == null)
            return null;

        try {
            return easingType.resolveTransformer(frame);
        } catch (RuntimeException e) {
            // Leave it to playback, which reports the problem.
            BLib.LOGGER.debug("Couldn't bake easing curve for {}, resolving it at playback", easingType.name(), e);
            return null;
        }
    }

    public boolean isEmpty() {
        return frames.length == 0;
    }

    public int size() {
        return frames.length;
    }

    /**
     * @return the keyframe at {@code index}. Only valid for an index returned by {@link #locate} or {@link #search}.
     */
    public AzKeyframe<?> frame(int index) {
        return frames[index];
    }

    /**
     * @return the keyframe at {@code index}'s easing curve, resolved when the channel was built, or {@code null} if it
     *         has to be resolved at playback
     */
    @Nullable
    public Double2DoubleFunction transformer(int index) {
        return transformers[index];
    }

    /**
     * @return the tick the keyframe at {@code index} starts at
     */
    public double startTime(int index) {
        return index == 0 ? 0 : endTimes[index - 1];
    }

    /**
     * @return the tick the keyframe at {@code index} ends at
     */
    public double endTime(int index) {
        return endTimes[index];
    }

    /**
     * @return the combined length of every keyframe in this channel, in ticks
     */
    public double totalLength() {
        return frames.length == 0 ? 0 : endTimes[frames.length - 1];
    }

    /**
     * Finds the keyframe for {@code tick}, starting from {@code hint} (usually last frame's index), falling back to
     * {@link #search(double)} when the hint is far off. Returns the same keyframe {@link #search(double)} would.
     *
     * @param tick the tick being sampled
     * @param hint any index; out-of-range values are clamped
     * @return the index of the keyframe to sample, or {@code -1} if this channel is empty
     */
    public int locate(double tick, int hint) {
        var ends = endTimes;
        var last = ends.length - 1;

        if (last < 0) {
            return -1;
        }

        var index = hint < 0 ? 0 : Math.min(hint, last);

        if (index < last && ends[index] <= tick) {
            // The tick is past this keyframe; walk forward.
            for (var steps = 0; steps < SCAN_LIMIT; steps++) {
                index++;

                if (index == last || ends[index] > tick) {
                    return index;
                }
            }

            return search(tick);
        }

        if (index > 0 && ends[index - 1] > tick) {
            // The tick is before this keyframe; walk backward.
            for (var steps = 0; steps < SCAN_LIMIT; steps++) {
                index--;

                if (index == 0 || ends[index - 1] <= tick) {
                    return index;
                }
            }

            return search(tick);
        }

        return index;
    }

    /**
     * Binary searches for the keyframe for {@code tick}: the first keyframe that ends after {@code tick}, or the last
     * keyframe if none do.
     *
     * @return the index of the keyframe to sample, or {@code -1} if this channel is empty
     */
    public int search(double tick) {
        var ends = endTimes;
        var lo = 0;
        var hi = ends.length - 1;
        var result = hi;

        while (lo <= hi) {
            var mid = (lo + hi) >>> 1;

            if (ends[mid] > tick) {
                result = mid;
                hi = mid - 1;
            } else {
                lo = mid + 1;
            }
        }

        return result;
    }
}
