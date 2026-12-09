package com.blib.internal.common.perf;

import com.just.ai.goap.StateKey;
import com.just.ai.goap.graph.Graph;
import com.just.ai.goap.sensor.Sensor;
import com.just.ai.goap.state.ReadableWorldState;
import net.minecraft.world.entity.Entity;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Per-sensor timing, so the GOAP "(planning + sensors)" line splits into named sensors and the remaining planning.
 * While a session runs, each graph's sensors are swapped once for {@link Timed} wrappers (one wrapper per original).
 * Each sensor is charged only its own work, nested sensors subtracted, and reads inside an action's perform are left
 * to that action, so the lines partition the time.
 */
public final class TimedSensors {

    /** Graphs already wrapped. Weak: a graph that is no longer used must not be held by the profiler. */
    private static final Map<Graph<?>, Boolean> WRAPPED = Collections.synchronizedMap(new WeakHashMap<>());

    /**
     * Exclusive timing: a sensor that reads other keys must not be charged for their sensors, or a trivial sensor that
     * happens to trigger an expensive scan would look expensive. A stack of child-time accumulators subtracts nested
     * sensors from their parent. Index 0..depth-1 hold the time already spent in children of each open sensor.
     */
    private static final long[] CHILD_NANOS = new long[64];

    /** Depth of timed sensor evaluation on the server thread. */
    private static int depth;

    private TimedSensors() {
        throw new UnsupportedOperationException();
    }

    /** Graph.sensorMap, opened once; null if it could not be (then nothing is timed and the report shows 0). */
    private static @org.jetbrains.annotations.Nullable java.lang.reflect.Field sensorMapField;

    private static boolean sensorMapFieldResolved;

    /**
     * Wraps {@code graph}'s sensors once, while a session is running. Server thread only. The sensor map is
     * unmodifiable, so the private {@code sensorMap} field is swapped by reflection; on failure it logs once and
     * sensing stays untimed.
     */
    @SuppressWarnings({ "rawtypes", "unchecked" })
    public static void ensureWrapped(Graph<?> graph) {
        if (!BLibPerfProfiler.isActive() || WRAPPED.containsKey(graph)) {
            return;
        }

        WRAPPED.put(graph, Boolean.TRUE);

        var field = sensorMapField();

        if (field == null) {
            return;
        }

        try {
            Map<StateKey<?>, Sensor<?>> current = (Map) field.get(graph);
            Map<Sensor<?>, Timed<?>> wrappers = new IdentityHashMap<>();
            Map<StateKey<?>, Sensor<?>> replaced = new java.util.HashMap<>(current.size() * 2);

            for (var entry : current.entrySet()) {
                var sensor = entry.getValue();

                replaced.put(
                    entry.getKey(),
                    sensor == null || sensor instanceof Timed<?> ? sensor : wrappers.computeIfAbsent(sensor, Timed::new)
                );
            }

            field.set(graph, Collections.unmodifiableMap(replaced));
        } catch (ReflectiveOperationException | RuntimeException exception) {
            com.blib.mod.BLib.LOGGER.warn("[BLib] /blib perf could not time GOAP sensors: {}", exception.toString());
            sensorMapField = null;
        }
    }

    private static @org.jetbrains.annotations.Nullable java.lang.reflect.Field sensorMapField() {
        if (!sensorMapFieldResolved) {
            sensorMapFieldResolved = true;

            try {
                var field = Graph.class.getDeclaredField("sensorMap");
                field.setAccessible(true);
                sensorMapField = field;
            } catch (ReflectiveOperationException | RuntimeException exception) {
                com.blib.mod.BLib.LOGGER.warn("[BLib] /blib perf could not time GOAP sensors: {}", exception.toString());
            }
        }

        return sensorMapField;
    }

    /** {@return the sensor a {@link Timed} wraps, or the sensor itself} For the debug overlay. */
    public static Sensor<?> unwrap(Sensor<?> sensor) {
        return sensor instanceof Timed<?> timed ? timed.delegate : sensor;
    }

    /** Pass-through wrapper that times each {@code apply}, its own work only. */
    static final class Timed<T> implements Sensor<T> {

        final Sensor<T> delegate;

        @SuppressWarnings("unchecked")
        Timed(Sensor<?> delegate) {
            this.delegate = (Sensor<T>) delegate;
        }

        @Override
        public Set<StateKey.Sensed<?>> outputKeys() {
            return delegate.outputKeys();
        }

        @Override
        public <V> V apply(StateKey<V> key, T actor, ReadableWorldState worldState) {
            if (
                depth >= CHILD_NANOS.length
                    || BLibPerfProfiler.actionDepth() > 0
                    || !(actor instanceof Entity entity)
            ) {
                return delegate.apply(key, actor, worldState);
            }

            var start = BLibPerfProfiler.timerStart();

            if (start == 0L) {
                return delegate.apply(key, actor, worldState);
            }

            var slot = depth;
            CHILD_NANOS[slot] = 0L;
            depth++;

            try {
                return delegate.apply(key, actor, worldState);
            } finally {
                var total = System.nanoTime() - start;
                depth--;
                BLibPerfProfiler.recordLabelNanos(
                    entity,
                    BLibPerfProfiler.LABEL_SENSOR,
                    key.id(),
                    Math.max(0L, total - CHILD_NANOS[slot])
                );

                if (slot > 0) {
                    CHILD_NANOS[slot - 1] += total;
                }
            }
        }

        @Override
        public int refreshTicks() {
            return delegate.refreshTicks();
        }

        @Override
        public String toString() {
            return delegate.toString();
        }
    }
}
