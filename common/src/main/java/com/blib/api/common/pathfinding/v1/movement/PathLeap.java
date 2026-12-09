package com.blib.api.common.pathfinding.v1.movement;

import net.minecraft.world.entity.PathfinderMob;

import java.util.Map;
import java.util.WeakHashMap;

import com.blib.api.common.pathfinding.v1.navigator.PathNavigatorApi;

/**
 * Carries out a leap the pathfinder planned (see PathLeapConfig), launching the mob with the impulse that lands it on
 * the planned cell. The upward impulse is fixed; the horizontal one comes from simulating vanilla air physics until the
 * body falls back to landing height. A step relaunches only after {@code RELAUNCH_TICKS} (40 ticks), so a short leap into a pit
 * does not repeat from the pit floor.
 */
public final class PathLeap {

    /** Upward impulse. Peaks 1.84 blocks above the take-off (vanilla's own jump is 0.42 and peaks at 1.25). */
    public static final double LAUNCH_VY = 0.52;

    /** Horizontal speed cap, blocks per tick: enough for a 9-block leap, never a cannon shot. */
    private static final double MAX_HORIZONTAL = 1.4;

    private static final double GRAVITY = 0.08;

    private static final double VERTICAL_DRAG = 0.98;

    private static final double AIR_FRICTION = 0.91;

    /** How far (blocks) the mob may be before the take-off centre, or past it, along the leap and still launch. */
    private static final double TAKEOFF_BEFORE = 0.2;

    private static final double TAKEOFF_PAST = 0.9;

    /** How far off the line of the leap it may stand and still launch. */
    private static final double TAKEOFF_LATERAL = 0.6;

    /**
     * How long the same leap step may not be launched again. Per step, not per mob: two gaps in a row are an ordinary
     * route, and a mob-wide cooldown would refuse the second take-off and walk the mob off the edge.
     */
    private static final int RELAUNCH_TICKS = 40;

    private record Launch(
        com.blib.api.common.pathfinding.v1.node.PathNode node,
        int tick
    ) {}

    /** Weak keys: a mob that dies or unloads mid-leap is forgotten, never kept alive by this map. */
    private static final Map<PathfinderMob, Launch> LAST_LAUNCH = new WeakHashMap<>();

    private PathLeap() {
        throw new UnsupportedOperationException();
    }

    /**
     * Launches the mob if its current path step is a leap and it stands at the take-off. Server side, once per tick.
     */
    static void tryLaunch(PathfinderMob actor, PathNavigatorApi navigator) {
        if (actor.level().isClientSide || !actor.onGround()) {
            return;
        }

        var node = navigator.getState().getCurrentNode();

        if (node == null || !node.isLeap()) {
            return;
        }

        var last = LAST_LAUNCH.get(actor);

        if (last != null && last.node() == node && actor.tickCount - last.tick() < RELAUNCH_TICKS) {
            return;
        }

        var takeoffX = node.getLeapTakeoffX();
        var takeoffZ = node.getLeapTakeoffZ();

        if (Math.abs(actor.getY() - node.getLeapTakeoffY()) > 0.6) {
            return; // not on the take-off's level - fell short, or not there yet
        }

        var landingX = node.getX() + 0.5;
        var landingZ = node.getZ() + 0.5;
        var lineX = landingX - takeoffX;
        var lineZ = landingZ - takeoffZ;
        var lineLength = Math.sqrt(lineX * lineX + lineZ * lineZ);

        if (lineLength < 1.0e-3) {
            return;
        }

        var dirX = lineX / lineLength;
        var dirZ = lineZ / lineLength;
        var offX = actor.getX() - takeoffX;
        var offZ = actor.getZ() - takeoffZ;
        var along = offX * dirX + offZ * dirZ;
        var lateral = Math.abs(offX * dirZ - offZ * dirX);

        if (along < -TAKEOFF_BEFORE || along > TAKEOFF_PAST || lateral > TAKEOFF_LATERAL) {
            return;
        }

        var toX = landingX - actor.getX();
        var toZ = landingZ - actor.getZ();
        var horizontal = Math.sqrt(toX * toX + toZ * toZ);
        var impulse = impulseFor(horizontal, node.getY() - actor.getY());

        actor.setDeltaMovement(toX / horizontal * impulse, LAUNCH_VY, toZ / horizontal * impulse);
        actor.hasImpulse = true;
        actor.setOnGround(false);
        LAST_LAUNCH.put(actor, new Launch(node, actor.tickCount));
    }

    /**
     * {@return the horizontal launch speed that covers {@code distance} blocks while the body rises and comes back down
     * to {@code rise} above (or below, if negative) the take-off}
     */
    public static double impulseFor(double distance, double rise) {
        var y = 0.0;
        var vy = LAUNCH_VY;
        var reach = 0.0;
        var factor = 1.0;

        for (var tick = 0; tick < 200; tick++) {
            y += vy;
            vy = (vy - GRAVITY) * VERTICAL_DRAG;
            reach += factor;
            factor *= AIR_FRICTION;

            if (vy < 0.0 && y <= rise) {
                break;
            }
        }

        return Math.min(MAX_HORIZONTAL, distance / Math.max(1.0e-3, reach));
    }
}
