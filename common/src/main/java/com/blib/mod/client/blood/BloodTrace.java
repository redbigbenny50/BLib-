package com.blib.mod.client.blood;

import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.ClipContext;
import net.minecraft.world.phys.HitResult;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.CollisionContext;

import com.blib.api.common.blood.v1.BloodType;

/**
 * Dec 6 - a drop's whole flight, worked out at once. Blood the server kept for a player who was not there to see it
 * (they logged out, or only just walked up) has no drops left to watch, so each one's flight is followed here in one go
 * - the same gravity and drag a {@link BloodDropParticle} flies under - and it leaves its stain where it lands, as old
 * as it really is.
 */
final class BloodTrace {

    /** A drop's life in the air, as the particle's. */
    private static final int MAX_TICKS = 80;

    private static final double GRAVITY = 0.04 * 0.9;

    private static final double DRAG = 0.985;

    private static final BlockPos.MutableBlockPos POS = new BlockPos.MutableBlockPos();

    private BloodTrace() {}

    /**
     * Follows a drop from {@code origin} and stains the block it strikes. A drop that reaches water or lava, or never
     * lands, leaves nothing.
     *
     * @param time the game time the blood was spilled, so the stain is as dry as it should be by now
     */
    static void land(ClientLevel level, Vec3 origin, Vec3 velocity, BloodType type, float texels, boolean drip, long time) {
        var x = origin.x;
        var y = origin.y;
        var z = origin.z;
        var vx = velocity.x;
        var vy = velocity.y;
        var vz = velocity.z;
        var floor = level.getMinBuildHeight();

        for (var tick = 0; tick < MAX_TICKS; tick++) {
            if (y < floor || !level.getFluidState(POS.set(x, y, z)).isEmpty()) {
                return;
            }

            vy -= GRAVITY;
            var from = new Vec3(x, y, z);
            var to = new Vec3(x + vx, y + vy, z + vz);
            var hit = level.clip(new ClipContext(from, to, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, CollisionContext.empty()));

            if (hit.getType() == HitResult.Type.BLOCK) {
                var at = hit.getLocation();
                BloodClient.land(level, at.x, at.y, at.z, hit.getDirection(), vx, vy, vz, type, texels, drip, time, true);
                return;
            }

            x = to.x;
            y = to.y;
            z = to.z;
            vx *= DRAG;
            vy *= DRAG;
            vz *= DRAG;
        }
    }
}
