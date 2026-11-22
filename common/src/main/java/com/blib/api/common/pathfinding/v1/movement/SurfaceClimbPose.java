package com.blib.api.common.pathfinding.v1.movement;

import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Nov 9 - where a climbing mob's MODEL sits while it holds a wall or ceiling: the one placement both the renderer and
 * the limb hitboxes use, so a shot lands where the body is drawn.
 * <p>
 * [stated] "when they crawl the hitbox rotates with them now right" - the per-limb hitboxes (the bone volumes the
 * dismemberment and the crest immunity use) were placed by the body's YAW only, while the climbing body is drawn turned
 * flat against the wall. Both now take their axes from here. The plain collision box stays an upright box, as designed.
 * </p>
 *
 * @param offset from the entity's position (feet) to the model's origin, in world blocks: the model's feet sit on the
 *               held face at the height of the box's middle
 * @param modelX the world direction of the model's +X
 * @param modelY the world direction of the model's +Y (away from the face)
 * @param modelZ the world direction of the model's +Z (backwards; geo models look along -Z)
 */
public record SurfaceClimbPose(
    Vec3 offset,
    Vec3 modelX,
    Vec3 modelY,
    Vec3 modelZ
) {

    /**
     * {@return the climbing placement of this entity's model, or null when it is not holding a surface}
     *
     * @param entity      the entity
     * @param partialTick the render partial tick (1 on the server)
     */
    public static @Nullable SurfaceClimbPose of(Entity entity, float partialTick) {
        if (!(entity instanceof PathSurfaceClimber climber)) {
            return null;
        }

        var state = climber.blib$getSurfaceClimbState();

        if (!state.isAttached()) {
            return null;
        }

        var up = state.getUp(partialTick);

        if (up.lengthSqr() < 1.0E-6) {
            up = new Vec3(0.0, 1.0, 0.0);
        }

        up = up.normalize();

        var forward = state.getForward(partialTick);
        forward = forward.subtract(up.scale(forward.dot(up)));

        if (forward.lengthSqr() < 1.0E-6) {
            forward = Math.abs(up.y) < 0.9 ? new Vec3(0.0, 1.0, 0.0) : new Vec3(0.0, 0.0, 1.0);
            forward = forward.subtract(up.scale(forward.dot(up)));
        }

        forward = forward.normalize();

        var width = entity.getBbWidth();
        var height = entity.getBbHeight();
        var extent = Math.abs(up.x) * width / 2.0 + Math.abs(up.y) * height / 2.0 + Math.abs(up.z) * width / 2.0;
        var press = extent + state.getSurfaceDistance(partialTick);
        var offset = new Vec3(-up.x * press, height / 2.0 - up.y * press, -up.z * press);

        // Right-handed: X = Y x Z. With up = world up this is exactly the ordinary 180 - yaw turn.
        var back = forward.scale(-1.0);
        var side = up.cross(back);

        return new SurfaceClimbPose(offset, side, up, back);
    }
}
