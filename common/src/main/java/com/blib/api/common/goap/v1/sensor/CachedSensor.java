package com.blib.api.common.goap.v1.sensor;

import com.just.ai.goap.StateKey;
import com.just.ai.goap.sensor.Sensor;
import com.just.ai.goap.state.ReadableWorldState;
import net.minecraft.world.entity.Entity;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.WeakHashMap;

/**
 * Wraps a just-goap {@link Sensor} so its value is reused for {@code refreshTicks} ticks, for expensive sensors (entity
 * queries, raycasts) that plan preconditions read every tick. Don't wrap sensors an action must react to at once
 * (health, riding, target alive) or cheap field reads. Usage: {@code CachedSensor.every(4, sensor)}.
 */
public final class CachedSensor<T extends Entity> implements Sensor<T> {

    private final Sensor<T> delegate;

    private final int refreshTicks;

    /**
     * Per-actor, per-key cached values.
     * <p>
     * Weakly keyed by the actor's UUID object, so entries go once the actor is collected. A strong map would slowly
     * leak on any server that spawns and kills entities continuously.
     * </p>
     */
    private final Map<UUID, Map<StateKey<?>, Entry>> cache = new WeakHashMap<>();

    private CachedSensor(int refreshTicks, Sensor<T> delegate) {
        this.refreshTicks = refreshTicks;
        this.delegate = delegate;
    }

    /**
     * Reuses the wrapped sensor's value for {@code refreshTicks} ticks.
     *
     * @param refreshTicks how long a value stays good. 4 is a reasonable default for "what is near me" - vanilla's own
     *                     target scanning runs every 10.
     */
    public static <T extends Entity> CachedSensor<T> every(int refreshTicks, Sensor<T> delegate) {
        return new CachedSensor<>(refreshTicks, delegate);
    }

    @Override
    public Set<StateKey.Sensed<?>> outputKeys() {
        return delegate.outputKeys();
    }

    @SuppressWarnings("unchecked")
    @Override
    public <V> V apply(StateKey<V> key, T actor, ReadableWorldState worldState) {
        var now = actor.tickCount;
        var byKey = cache.computeIfAbsent(actor.getUUID(), $ -> new java.util.HashMap<>());
        var entry = byKey.get(key);

        // The now >= entry.tick check guards a world reload or an entity whose tickCount restarted; without it a stale
        // value could be held indefinitely.
        if (entry != null && now - entry.tick < refreshTicks && now >= entry.tick) {
            return (V) entry.value;
        }

        var value = delegate.apply(key, actor, worldState);
        byKey.put(key, new Entry(now, value));

        return value;
    }

    private record Entry(
        int tick,
        Object value
    ) {}
}
