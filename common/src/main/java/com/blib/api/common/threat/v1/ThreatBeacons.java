package com.blib.api.common.threat.v1;

import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * Things about to go off that hostile mobs should rush and stop: a placed gauntlet counting down, a lit nuke. The mod
 * that owns the thing registers it while it counts (and drops it when it stops); a mob's AI asks for the nearest one
 * and calls {@link Threat#defuse} when it gets there. A short list per dimension, so asking costs nothing when there
 * are none. Server thread only.
 */
public final class ThreatBeacons {

    /** One thing counting down. */
    public interface Threat {

        /** Where to go to stop it. */
        Vec3 position();

        /** False once it has gone off, been defused or been removed: it is dropped from the list. */
        boolean isActive();

        /** Stops it: called by the mob that reached it. */
        void defuse(ServerLevel level, @Nullable Entity by);
    }

    /** A threat with the id it was registered under. */
    public record Found(
        UUID id,
        Threat threat
    ) {}

    private static final Map<ResourceKey<Level>, Map<UUID, Threat>> BY_DIMENSION = new HashMap<>();

    private ThreatBeacons() {}

    /** Registers or refreshes a threat. Safe to call every tick. */
    public static void register(ServerLevel level, UUID id, Threat threat) {
        BY_DIMENSION.computeIfAbsent(level.dimension(), key -> new LinkedHashMap<>()).put(id, threat);
    }

    public static void unregister(ServerLevel level, UUID id) {
        var threats = BY_DIMENSION.get(level.dimension());

        if (threats != null) {
            threats.remove(id);

            if (threats.isEmpty()) {
                BY_DIMENSION.remove(level.dimension());
            }
        }
    }

    /** True when this dimension has any threat at all: the cheap first check before a search. */
    public static boolean any(ServerLevel level) {
        var threats = BY_DIMENSION.get(level.dimension());
        return threats != null && !threats.isEmpty();
    }

    /** The nearest active threat within {@code radius} of {@code from} that {@code skip} does not rule out, or null. */
    public static @Nullable Found nearest(ServerLevel level, Vec3 from, double radius, Predicate<UUID> skip) {
        var threats = BY_DIMENSION.get(level.dimension());

        if (threats == null || threats.isEmpty()) {
            return null;
        }

        Found best = null;
        var bestSqr = radius * radius;
        var iterator = threats.entrySet().iterator();

        while (iterator.hasNext()) {
            var entry = iterator.next();
            var threat = entry.getValue();

            if (!threat.isActive()) {
                iterator.remove();
                continue;
            }

            if (skip.test(entry.getKey())) {
                continue;
            }

            var distanceSqr = threat.position().distanceToSqr(from);

            if (distanceSqr <= bestSqr) {
                bestSqr = distanceSqr;
                best = new Found(entry.getKey(), threat);
            }
        }

        if (threats.isEmpty()) {
            BY_DIMENSION.remove(level.dimension());
        }

        return best;
    }

    /** Server stopping: nothing carries over to the next world. */
    public static void clear() {
        BY_DIMENSION.clear();
    }
}
