package com.blib.api.common.pathfinding.v1.evaluator;

/**
 * How far a mob can leap across a gap, for the pathfinder's leap move. {@link #DISABLED} (the default) adds no move. A
 * leap crosses up to {@code standingGap} blocks from a standstill, or {@code runningGap} with a one-block run-up.
 *
 * @param standingGap the widest gap, in blocks, leapt from a standstill; 0 or less disables leaping
 * @param runningGap  the widest gap leapt with a run-up; never less than {@code standingGap}
 * @param maxRise     how much higher than the take-off the landing may be
 */
public record PathLeapConfig(
    int standingGap,
    int runningGap,
    int maxRise
) {

    /** No leaping. */
    public static final PathLeapConfig DISABLED = new PathLeapConfig(0, 0, 0);

    /** The narrowest gap worth a leap: a single missing block is stepped across or down, not leapt. */
    public static final int MIN_GAP = 2;

    public PathLeapConfig {
        standingGap = Math.max(0, standingGap);
        runningGap = Math.max(standingGap, runningGap);
        maxRise = Math.max(0, Math.min(1, maxRise));
    }

    /**
     * A leap of up to {@code standingGap} from a standstill and {@code runningGap} at a run, landing up to 1 higher.
     */
    public static PathLeapConfig of(int standingGap, int runningGap) {
        return standingGap < MIN_GAP ? DISABLED : new PathLeapConfig(standingGap, runningGap, 1);
    }

    public boolean enabled() {
        return standingGap >= MIN_GAP;
    }
}
