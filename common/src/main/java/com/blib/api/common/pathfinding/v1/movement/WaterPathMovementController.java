package com.blib.api.common.pathfinding.v1.movement;

import net.minecraft.world.entity.PathfinderMob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import net.minecraft.world.phys.Vec3;

import com.blib.api.common.pathfinding.v1.feature.PathfindingFeature;
import com.blib.api.common.pathfinding.v1.navigator.PathNavigatorApi;
import com.blib.api.common.pathfinding.v1.terrain.TerrainType;

/**
 * Applies water-specific movement assist for {@link PathNavigatorApi} waypoints.
 */
public final class WaterPathMovementController {

    private static final double WATER_MOVE_CONTROL_SPEED_SCALE = 1.0;

    private static final double WATER_HORIZONTAL_SPEED_SCALE = 0.70;

    private static final double WATER_MIN_HORIZONTAL_SPEED = 0.04;

    private static final double WATER_MAX_HORIZONTAL_SPEED = 0.18;

    private static final double WATER_HORIZONTAL_ACCELERATION = 0.035;

    private static final double WATER_VERTICAL_SPEED_SCALE = 0.14;

    private static final double WATER_MAX_ASCEND_SPEED = 0.16;

    private static final double WATER_MAX_DESCEND_SPEED = 0.12;

    private static final double WATER_VERTICAL_ACCELERATION = 0.05;

    private static final double WATER_VERTICAL_DEADZONE = 0.12;

    private static final double WATER_VERTICAL_IDLE_DAMPING = 0.65;

    private static final double WATER_EXIT_HORIZONTAL_SPEED = 0.12;

    private static final double WATER_EXIT_MIN_UPWARD_SPEED = 0.20;

    private static final double WATER_EXIT_VERTICAL_ACCELERATION = 0.10;

    private static final double WATER_EXIT_LEVEL_TOLERANCE = 0.35;

    private static final double WATER_STEP_UP_READY_TOLERANCE = 0.06;

    private static final double WATER_STEP_UP_PRE_LIFT_HORIZONTAL_SPEED = 0.02;

    private static final double WATER_STEP_UP_MIN_UPWARD_SPEED = 0.20;

    private static final double WATER_STEP_UP_VERTICAL_ACCELERATION = 0.10;

    private static final double WATER_MIN_HORIZONTAL_DISTANCE_SQUARED = 1.0E-4;

    public static double resolveSpeedMultiplier(
        PathfinderMob actor,
        PathNavigatorApi navigator,
        double speedMultiplier
    ) {
        if (!shouldUseWaterMovementAssist(actor, navigator)) {
            return speedMultiplier;
        }

        return speedMultiplier * WATER_MOVE_CONTROL_SPEED_SCALE;
    }

    public static void apply(
        PathfinderMob actor,
        PathNavigatorApi navigator,
        Vec3 waypointCenter,
        double speedMultiplier
    ) {
        if (!usesWaterPathMovement(actor, navigator)) {
            return;
        }

        // Nov 10 - aquatic and amphibious mobs swim in full 3D (see applyFullSwim).
        if (navigator.getRuntimeConfig().getConfig().getEvaluatorConfig().getAquaticConfig().fullSwim()) {
            applyFullSwim(actor, waypointCenter, speedMultiplier);
            return;
        }

        var dx = waypointCenter.x - actor.getX();
        var dy = waypointCenter.y - actor.getY();
        var dz = waypointCenter.z - actor.getZ();
        var horizontalDistanceSquared = dx * dx + dz * dz;
        var features = navigator.getFeatureControl().getPathfindingFeatures();
        var movementAssist = features.waterMovementAssist();
        var exitingWater = features.waterExitBreach() && isWaterExitMovement(actor, navigator, waypointCenter);
        var preLiftingWaterStepUp = features.waterStepUpPreLift() && isPreLiftingWaterStepUp(actor, navigator, waypointCenter);

        if (!movementAssist && !exitingWater && !preLiftingWaterStepUp) {
            return;
        }

        if (movementAssist) {
            navigator.markPathfindingFeatureUsed(PathfindingFeature.WATER_MOVEMENT_ASSIST);
        }

        if (exitingWater) {
            navigator.markPathfindingFeatureUsed(PathfindingFeature.WATER_EXIT_BREACH);
        }

        if (preLiftingWaterStepUp) {
            navigator.markPathfindingFeatureUsed(PathfindingFeature.WATER_STEP_UP_PRE_LIFT);
        }

        var baseSpeed = actor.getAttributeValue(Attributes.MOVEMENT_SPEED) * Math.max(0.05, speedMultiplier);
        var targetHorizontalSpeed = movementAssist
            ? clamp(baseSpeed * WATER_HORIZONTAL_SPEED_SCALE, WATER_MIN_HORIZONTAL_SPEED, WATER_MAX_HORIZONTAL_SPEED)
            : 0.0;

        if (exitingWater) {
            targetHorizontalSpeed = Math.max(targetHorizontalSpeed, WATER_EXIT_HORIZONTAL_SPEED);
        } else if (preLiftingWaterStepUp) {
            targetHorizontalSpeed = movementAssist
                ? Math.min(targetHorizontalSpeed, WATER_STEP_UP_PRE_LIFT_HORIZONTAL_SPEED)
                : WATER_STEP_UP_PRE_LIFT_HORIZONTAL_SPEED;
        }

        var targetVelocityX = 0.0;
        var targetVelocityZ = 0.0;

        if (horizontalDistanceSquared > WATER_MIN_HORIZONTAL_DISTANCE_SQUARED) {
            var horizontalDistance = Math.sqrt(horizontalDistanceSquared);
            targetVelocityX = dx / horizontalDistance * targetHorizontalSpeed;
            targetVelocityZ = dz / horizontalDistance * targetHorizontalSpeed;
        }

        var delta = actor.getDeltaMovement();
        var nextX = approach(delta.x, targetVelocityX, WATER_HORIZONTAL_ACCELERATION);
        var nextZ = approach(delta.z, targetVelocityZ, WATER_HORIZONTAL_ACCELERATION);
        var targetVelocityY = movementAssist && Math.abs(dy) > WATER_VERTICAL_DEADZONE
            ? clamp(dy * WATER_VERTICAL_SPEED_SCALE, -WATER_MAX_DESCEND_SPEED, WATER_MAX_ASCEND_SPEED)
            : delta.y * (movementAssist ? WATER_VERTICAL_IDLE_DAMPING : 1.0);

        if (exitingWater) {
            targetVelocityY = Math.max(targetVelocityY, WATER_EXIT_MIN_UPWARD_SPEED);
        } else if (preLiftingWaterStepUp) {
            targetVelocityY = Math.max(targetVelocityY, WATER_STEP_UP_MIN_UPWARD_SPEED);
        }

        var verticalAcceleration = exitingWater
            ? WATER_EXIT_VERTICAL_ACCELERATION
            : preLiftingWaterStepUp
                ? WATER_STEP_UP_VERTICAL_ACCELERATION
                : WATER_VERTICAL_ACCELERATION;
        var nextY = approach(delta.y, targetVelocityY, verticalAcceleration);

        actor.setDeltaMovement(nextX, nextY, nextZ);
    }

    private static boolean usesWaterPathMovement(PathfinderMob actor, PathNavigatorApi navigator) {
        // Nov 10 - in a swim fluid: water, or lava for a mob that swims in lava (the nether strains).
        var swimsInLava = navigator.getRuntimeConfig().getConfig().getEvaluatorConfig().getAquaticConfig().swimsInLava();

        return SwimFluids.isInSwimFluid(actor, swimsInLava)
            && navigator.getFeatureControl().getPathfindingFeatures().waterPathfinding();
    }

    /** Full-swim speed per unit of (movement speed attribute x speed multiplier), in blocks per tick. */
    private static final double FULL_SWIM_SPEED_SCALE = 1.1;

    private static final double FULL_SWIM_MIN_SPEED = 0.06;

    private static final double FULL_SWIM_MAX_SPEED = 0.40;

    /** How quickly velocity turns toward the wanted one each tick: momentum, so turns are curves, not corners. */
    private static final double FULL_SWIM_ACCELERATION = 0.06;

    /**
     * Nov 10 - FULL 3D SWIMMING for aquatic and amphibious mobs: steer the velocity toward the waypoint in all three
     * axes at once, with momentum, and point the body along the swim - yaw to the heading, pitch to the climb or dive -
     * so a renderer can tilt the model with it. No surface bobbing: up and down are as free as across.
     */
    private static void applyFullSwim(PathfinderMob actor, Vec3 waypointCenter, double speedMultiplier) {
        var offset = waypointCenter.subtract(actor.position());
        var distance = offset.length();
        var speed = clamp(
            actor.getAttributeValue(Attributes.MOVEMENT_SPEED) * Math.max(0.05, speedMultiplier) * FULL_SWIM_SPEED_SCALE,
            FULL_SWIM_MIN_SPEED,
            FULL_SWIM_MAX_SPEED
        );
        var wanted = distance < 1.0E-4 ? Vec3.ZERO : offset.scale(Math.min(speed, distance) / distance);
        var delta = actor.getDeltaMovement();

        actor.setDeltaMovement(
            approach(delta.x, wanted.x, FULL_SWIM_ACCELERATION),
            approach(delta.y, wanted.y, FULL_SWIM_ACCELERATION),
            approach(delta.z, wanted.z, FULL_SWIM_ACCELERATION)
        );

        var horizontal = Math.sqrt(offset.x * offset.x + offset.z * offset.z);

        if (distance > 1.0E-3) {
            if (horizontal > 1.0E-3) {
                var yaw = (float) (Math.atan2(offset.z, offset.x) * (180.0 / Math.PI)) - 90.0f;
                actor.setYRot(yaw);
                actor.yBodyRot = yaw;
            }

            actor.setXRot((float) (-Math.atan2(offset.y, horizontal) * (180.0 / Math.PI)));
        }
    }

    private static boolean shouldUseWaterMovementAssist(PathfinderMob actor, PathNavigatorApi navigator) {
        return usesWaterPathMovement(actor, navigator)
            && navigator.getFeatureControl().getPathfindingFeatures().waterMovementAssist();
    }

    private static boolean isWaterExitMovement(
        PathfinderMob actor,
        PathNavigatorApi navigator,
        Vec3 waypointCenter
    ) {
        var currentNode = navigator.getState().getCurrentNode();

        return currentNode != null
            && currentNode.getTerrainType() != TerrainType.WATER
            && waypointCenter.y >= actor.getY() - WATER_EXIT_LEVEL_TOLERANCE;
    }

    private static boolean isPreLiftingWaterStepUp(
        PathfinderMob actor,
        PathNavigatorApi navigator,
        Vec3 waypointCenter
    ) {
        if (actor.getY() >= waypointCenter.y - WATER_STEP_UP_READY_TOLERANCE) {
            return false;
        }

        var path = navigator.getState().getCurrentPath();

        if (path == null || path.isDone()) {
            return false;
        }

        var currentIndex = path.getCurrentNodeIndex();

        if (currentIndex <= 0 || currentIndex >= path.getNodeCount()) {
            return false;
        }

        var from = path.getNode(currentIndex - 1);
        var to = path.getNode(currentIndex);

        return from.getTerrainType() == TerrainType.WATER
            && to.getTerrainType() == TerrainType.WATER
            && to.getY() > from.getY()
            && (to.getX() != from.getX() || to.getZ() != from.getZ());
    }

    private static double approach(double current, double target, double maxDelta) {
        if (current < target) {
            return Math.min(current + maxDelta, target);
        }

        if (current > target) {
            return Math.max(current - maxDelta, target);
        }

        return current;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }

    private WaterPathMovementController() {
        throw new UnsupportedOperationException();
    }
}
