package com.blib.api.common.perf.v1;

import net.minecraft.world.entity.Entity;

import com.blib.internal.common.perf.BLibPerfProfiler;

/**
 * Named laps for a mod's own tick code, shown in {@code /blib perf}'s "inside the tick" table: call {@link #start()},
 * then {@link #lap} after each part to charge its time to a label. Costs one static read when no session runs. Server
 * thread only; pass constant labels; don't wrap {@code super.tick()}, which is already timed.
 */
public final class BLibPerf {

    private BLibPerf() {
        throw new UnsupportedOperationException();
    }

    /**
     * A goal (or other timed object) that wraps another and should be reported under a more useful name than its own
     * class - e.g. a gate around a weapon goal. Return a constant or cached string; it is a map key.
     */
    public interface Named {

        /** {@return the name /blib perf shows for this object} */
        String perfName();
    }

    /** {@return the lap start time, or 0 when nothing is being recorded} */
    public static long start() {
        return BLibPerfProfiler.timerStart();
    }

    /**
     * Charges the time since {@code start} to {@code label} for {@code entity}, and starts the next lap.
     *
     * @param entity the mob whose tick this is
     * @param label  a constant label, e.g. {@code "queen.ovipositor"}
     * @param start  the previous {@link #start()} or {@code lap} result
     * @return the start of the next lap (0 when nothing is being recorded)
     */
    public static long lap(Entity entity, String label, long start) {
        return BLibPerfProfiler.recordLabel(entity, BLibPerfProfiler.LABEL_CODE, label, start);
    }
}
