package com.blib.api.client.animation.v1.pose;

import net.minecraft.util.Mth;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.phys.Vec3;
import org.joml.Vector3f;
import org.joml.Vector3fc;

import com.blib.api.common.pathfinding.v1.movement.SurfaceClimbPose;

/**
 * Converts between an entity's model space (see {@link AzBoneChain}) and the world, placed the way the default entity
 * renderer does it: turned by body yaw, or laid flat on the held face while the mob climbs a wall or ceiling
 * ({@link SurfaceClimbPose}). The dying and sleeping poses are ignored; if the renderer scales the model, use
 * {@link #scaled} with the same values.
 * <p>
 * {@link #modelToEntity} and {@link #entityToModel} are linear (a turn and a scale), so they map motion as well as
 * points; the climbing offset off the feet is added only by {@link #modelToWorld} and {@link #worldToModel}.
 */
public final class AzEntityModelSpace {

    public static final AzEntityModelSpace DEFAULT = new AzEntityModelSpace(1, 1);

    private final float widthScale;

    private final float heightScale;

    private AzEntityModelSpace(float widthScale, float heightScale) {
        this.widthScale = widthScale;
        this.heightScale = heightScale;
    }

    public static AzEntityModelSpace scaled(float widthScale, float heightScale) {
        return widthScale == 1 && heightScale == 1 ? DEFAULT : new AzEntityModelSpace(widthScale, heightScale);
    }

    public static float renderYaw(Entity entity, float partialTick) {
        if (entity instanceof LivingEntity) {
            return Mth.rotLerp(partialTick, ((LivingEntity) entity).yBodyRotO, ((LivingEntity) entity).yBodyRot);
        }

        return Mth.rotLerp(partialTick, entity.yRotO, entity.getYRot());
    }

    public Vector3f modelToEntity(Entity entity, float partialTick, Vector3f point) {
        float baseScale = entity instanceof LivingEntity ? ((LivingEntity) entity).getScale() : 1f;
        SurfaceClimbPose climb = SurfaceClimbPose.of(entity, partialTick);

        if (climb != null) {
            // Same basis the renderer draws a climbing mob with.
            double mx = point.x * baseScale * widthScale;
            double my = point.y * baseScale * heightScale;
            double mz = point.z * baseScale * widthScale;
            Vec3 ax = climb.modelX();
            Vec3 ay = climb.modelY();
            Vec3 az = climb.modelZ();
            return point.set(
                (float) (ax.x * mx + ay.x * my + az.x * mz),
                (float) (ax.y * mx + ay.y * my + az.y * mz),
                (float) (ax.z * mx + ay.z * my + az.z * mz)
            );
        }

        float theta = (180f - renderYaw(entity, partialTick)) * Mth.DEG_TO_RAD;
        float c = (float) Math.cos(theta);
        float s = (float) Math.sin(theta);
        float x = c * point.x + s * point.z;
        float z = -s * point.x + c * point.z;
        return point.set(x * baseScale * widthScale, point.y * baseScale * heightScale, z * baseScale * widthScale);
    }

    public Vector3f entityToModel(Entity entity, float partialTick, Vector3f offset) {
        float baseScale = entity instanceof LivingEntity ? ((LivingEntity) entity).getScale() : 1f;
        float sw = baseScale * widthScale;
        float sh = baseScale * heightScale;
        SurfaceClimbPose climb = SurfaceClimbPose.of(entity, partialTick);

        if (climb != null) {
            // The basis is orthonormal, so its transpose undoes it.
            Vec3 ax = climb.modelX();
            Vec3 ay = climb.modelY();
            Vec3 az = climb.modelZ();
            double mx = ax.x * offset.x + ax.y * offset.y + ax.z * offset.z;
            double my = ay.x * offset.x + ay.y * offset.y + ay.z * offset.z;
            double mz = az.x * offset.x + az.y * offset.y + az.z * offset.z;
            return offset.set(
                sw == 0 ? 0 : (float) (mx / sw),
                sh == 0 ? 0 : (float) (my / sh),
                sw == 0 ? 0 : (float) (mz / sw)
            );
        }

        float x = sw == 0 ? 0 : offset.x / sw;
        float y = sh == 0 ? 0 : offset.y / sh;
        float z = sw == 0 ? 0 : offset.z / sw;
        float theta = -(180f - renderYaw(entity, partialTick)) * Mth.DEG_TO_RAD;
        float c = (float) Math.cos(theta);
        float s = (float) Math.sin(theta);
        return offset.set(c * x + s * z, y, -s * x + c * z);
    }

    public Vector3f worldToModel(Entity entity, float partialTick, double x, double y, double z, Vector3f dest) {
        Vec3 origin = modelOrigin(entity, partialTick);
        dest.set((float) (x - origin.x), (float) (y - origin.y), (float) (z - origin.z));
        return entityToModel(entity, partialTick, dest);
    }

    public Vec3 modelToWorld(Entity entity, float partialTick, Vector3fc point) {
        Vector3f offset = modelToEntity(entity, partialTick, new Vector3f(point));
        return modelOrigin(entity, partialTick).add(offset.x, offset.y, offset.z);
    }

    /** Where the model's origin is in the world: the feet, or pressed onto the held face while climbing. */
    private static Vec3 modelOrigin(Entity entity, float partialTick) {
        Vec3 origin = entity.getPosition(partialTick);
        SurfaceClimbPose climb = SurfaceClimbPose.of(entity, partialTick);
        return climb == null ? origin : origin.add(climb.offset());
    }
}
