package com.blib.api.common.pathfinding.v1.movement;

import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.phys.Vec3;

import com.blib.api.common.pathfinding.v1.navigator.PathNavigatorApi;

/**
 * Applies {@link PathNavigatorApi} waypoints to Minecraft mob movement controls.
 */
public final class PathMovementController {

    /** Vanilla's own ladder rise, blocks per tick. */
    private static final double CLIMB_RISE = 0.2;

    /** Blocks per tick of sideways push toward an off-column waypoint while on a climbable. */
    private static final double LEDGE_NUDGE = 0.06;

    /** How far off the column (blocks) a waypoint must be before the nudge applies. */
    private static final double LEDGE_NUDGE_MIN_OFFSET = 0.35;

    /**
     * Moves a mob toward the supplied navigator waypoint, applying terrain-specific execution behavior when needed.
     */
    public static void follow(
        PathfinderMob actor,
        PathNavigatorApi navigator,
        Vec3 waypointCenter,
        double speedMultiplier
    ) {
        // A wall or ceiling stretch of the route (or a mantle) is driven by the climb controller instead: walking,
        // leaping
        // and swimming below all assume a body under gravity.
        if (SurfaceClimbController.follow(actor, navigator, waypointCenter, speedMultiplier)) {
            return;
        }

        var resolvedSpeedMultiplier = WaterPathMovementController.resolveSpeedMultiplier(
            actor,
            navigator,
            speedMultiplier
        );

        actor.getMoveControl()
            .setWantedPosition(
                waypointCenter.x,
                waypointCenter.y,
                waypointCenter.z,
                resolvedSpeedMultiplier
            );

        // Vanilla lifts a body on a climbable only while it jumps, so jump to climb; descending needs nothing.
        // Check for a minecraft:climbable block, not onClimbable(): mods override that for their own wall climbing,
        // and jumping on top of it launches the mob upward.
        if (inClimbableBlock(actor)) {
            if (waypointCenter.y > actor.getY() + 0.5) {
                // Both: vanilla's travel keys the lift on the jump flag, but only on the tick it is set, and this runs
                // from the AI
                // tick, so the lift is also written directly. The climbable clamp only bounds the fall, so a 0.2 rise
                // survives it.
                actor.getJumpControl().jump();

                var motion = actor.getDeltaMovement();

                if (motion.y < CLIMB_RISE) {
                    actor.setDeltaMovement(motion.x, CLIMB_RISE, motion.z);
                }
            }

            // Ledge nudge: at the top rung the next waypoint is beside the column, one block up. The climbable clamp
            // caps
            // horizontal motion at 0.15/tick and the move control alone can leave a body hanging on the lip; a small
            // push toward
            // the waypoint carries it over. Off-column waypoints only.
            var dx = waypointCenter.x - actor.getX();
            var dz = waypointCenter.z - actor.getZ();
            var horizontal = Math.sqrt(dx * dx + dz * dz);

            if (horizontal > LEDGE_NUDGE_MIN_OFFSET && waypointCenter.y >= actor.getY() - 0.5) {
                var motion = actor.getDeltaMovement();

                actor.setDeltaMovement(
                    motion.x + dx / horizontal * LEDGE_NUDGE,
                    motion.y,
                    motion.z + dz / horizontal * LEDGE_NUDGE
                );
            }
        }

        // A planned leap across a gap is launched here, at the take-off. See PathLeap.
        PathLeap.tryLaunch(actor, navigator);

        WaterPathMovementController.apply(actor, navigator, waypointCenter, resolvedSpeedMultiplier);
    }

    private static boolean inClimbableBlock(PathfinderMob actor) {
        return actor.level().getBlockState(actor.blockPosition()).is(net.minecraft.tags.BlockTags.CLIMBABLE);
    }

    private PathMovementController() {
        throw new UnsupportedOperationException();
    }
}
