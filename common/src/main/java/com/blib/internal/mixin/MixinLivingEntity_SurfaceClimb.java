package com.blib.internal.mixin;

import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.ai.attributes.Attributes;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.blib.api.common.pathfinding.v1.movement.PathSurfaceClimber;
import com.blib.api.common.pathfinding.v1.movement.SurfaceClimbController;

/**
 * Drives wall and ceiling climbing for every {@link PathSurfaceClimber}, so a climbing mob needs no tick code
 * of its own: holding on between moves, letting go, the landing report after a drop, and client interpolation.
 */
@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity_SurfaceClimb {

    /**
     * Knockback this strong (after knockback resistance) throws a climber off its wall. Weaker hits, like a burst of
     * gunfire, do not, or a stream of bullets would keep it on the ground for good.
     * <p>
     * For scale, with 30% resistance: an ordinary hit is 0.4 (0.28 after resistance), a sprinting hit or Knockback I
     * 0.5 (0.35), a shotgun blast 0.75 (0.53). It takes a blow of 1.0 or more to dislodge such a climber.
     * </p>
     */
    @Unique
    private static final double blib$CLIMB_KNOCKOFF_STRENGTH = 0.7;

    /**
     * At TAIL, after the mob has moved this tick: the GOAP agent runs at the HEAD of tick and moves the mob along its
     * route, so by now this tick's climb (if any) is known, and anything set here applies to the next move.
     */
    @Inject(method = "tick", at = @At("TAIL"))
    private void blib$tickSurfaceClimb(CallbackInfo callbackInfo) {
        if ((Object) this instanceof Mob mob && mob instanceof PathSurfaceClimber) {
            SurfaceClimbController.entityTick(mob);
        }
    }

    /**
     * A climber holding a wall or ceiling is not on a ladder. Vines, ladders and scaffolding give vanilla ladder physics
     * (sideways speed clamped to 0.15, vertical speed forced to 0.2 up against a wall), which would override the climb
     * controller's moves for a mob still standing in a vine block. While attached, the controller moves it; otherwise
     * vanilla climbing works as normal.
     */
    @Inject(method = "onClimbable", at = @At("HEAD"), cancellable = true)
    private void blib$notOnLadderWhileHoldingSurface(CallbackInfoReturnable<Boolean> callbackInfo) {
        if (
            (Object) this instanceof PathSurfaceClimber climber
                && climber.blib$getSurfaceClimbState() != null
                && climber.blib$getSurfaceClimbState().isAttached()
        ) {
            callbackInfo.setReturnValue(false);
        }
    }

    @Inject(method = "knockback", at = @At("HEAD"))
    private void blib$knockOffSurface(double strength, double x, double z, CallbackInfo callbackInfo) {
        if (!((Object) this instanceof Mob mob) || !(mob instanceof PathSurfaceClimber)) {
            return;
        }

        var effective = strength * (1.0 - mob.getAttributeValue(Attributes.KNOCKBACK_RESISTANCE));

        if (effective >= blib$CLIMB_KNOCKOFF_STRENGTH) {
            SurfaceClimbController.detach(mob);
        }
    }
}
