package com.blib.mod.common.blood;

import net.minecraft.tags.DamageTypeTags;
import net.minecraft.util.Mth;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.projectile.Projectile;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;
import org.jetbrains.annotations.Nullable;

/**
 * Nov 26 - where on a mob a blow landed and which way it was going, worked out on the server from the damage source.
 * After Cruor's HitResolver (raiiiden, used with permission).
 */
public final class HitResolver {

    private HitResolver() {}

    public record Hit(
        Vec3 impact,
        Vec3 direction,
        float speed
    ) {}

    public static Hit resolve(LivingEntity victim, DamageSource source) {
        var box = victim.getBoundingBox();
        var centre = box.getCenter();
        var direct = source.getDirectEntity();

        if (source.is(DamageTypeTags.IS_FALL)) {
            return new Hit(new Vec3(victim.getX(), box.minY + 0.05, victim.getZ()), new Vec3(0, -1, 0), 0);
        }

        if (direct instanceof Projectile) {
            var velocity = direct.getDeltaMovement();
            var direction = velocity.lengthSqr() > 1.0E-6 ? velocity.normalize() : centre.subtract(direct.position()).normalize();
            var origin = direct.position().subtract(direction.scale(victim.getBbWidth() + 2.0));
            return new Hit(entry(box, origin, direction, centre), direction, (float) velocity.length());
        }

        if (source.getEntity() instanceof LivingEntity attacker && direct == attacker) {
            var eye = attacker.getEyePosition();
            var direction = attacker.getLookAngle();

            if (direction.lengthSqr() < 1.0E-6) {
                direction = centre.subtract(eye);
            }

            if (direction.lengthSqr() < 1.0E-6) {
                direction = new Vec3(0, 0, 1);
            }

            direction = direction.normalize();
            return new Hit(entry(box, eye, direction, centre), direction, 0);
        }

        var from = source.getSourcePosition();

        if (from != null && from.distanceToSqr(centre) > 1.0E-4) {
            var direction = centre.subtract(from).normalize();
            var origin = centre.subtract(direction.scale(victim.getBbWidth() + victim.getBbHeight() + 1.0));
            return new Hit(entry(box, origin, direction, centre), direction, 0);
        }

        var yaw = victim.getRandom().nextFloat() * Mth.TWO_PI;
        var direction = new Vec3(Mth.sin(yaw), -0.1, Mth.cos(yaw)).normalize();
        var aim = centre.add(0, victim.getBbHeight() * 0.15, 0);
        return new Hit(entry(box, aim.subtract(direction.scale(4.0)), direction, aim), direction, 0);
    }

    /** The melee attacker, if this was a blow struck by hand or held weapon. */
    public static @Nullable LivingEntity melee(DamageSource source) {
        if (source.getEntity() instanceof LivingEntity attacker && source.getDirectEntity() == attacker) {
            return attacker;
        }

        return null;
    }

    private static Vec3 entry(AABB box, Vec3 origin, Vec3 direction, Vec3 fallback) {
        var end = origin.add(direction.scale(origin.distanceTo(fallback) + box.getSize() + 2.0));
        return box.inflate(0.02).clip(origin, end).orElseGet(() -> {
            var nearest = closestOnSegment(origin, end, fallback);
            return new Vec3(
                Mth.clamp(nearest.x, box.minX, box.maxX),
                Mth.clamp(nearest.y, box.minY, box.maxY),
                Mth.clamp(nearest.z, box.minZ, box.maxZ)
            );
        });
    }

    private static Vec3 closestOnSegment(Vec3 start, Vec3 end, Vec3 target) {
        var segment = end.subtract(start);
        var lengthSq = segment.lengthSqr();

        if (lengthSq < 1.0E-6) {
            return target;
        }

        var t = Mth.clamp(target.subtract(start).dot(segment) / lengthSq, 0.0, 1.0);
        return start.add(segment.scale(t));
    }
}
