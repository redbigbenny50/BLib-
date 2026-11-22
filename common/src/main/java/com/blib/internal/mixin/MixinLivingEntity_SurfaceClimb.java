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
 * Nov 9 - drives wall and ceiling climbing for every {@link PathSurfaceClimber}, so a climbing mob needs no tick code
 * of its own: holding on between moves, letting go, the landing report after a drop, and client interpolation.
 */
@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity_SurfaceClimb {

    /**
     * Knockback this strong (after knockback resistance) throws a climber off its wall. Weaker hits - a burst of
     * gunfire - do not, or a stream of bullets would keep it on the ground for good.
     * <p>
     * Nov 11 - 0.35 -> 0.7 [stated: "increase how much it needs to knock them off"]. What the numbers mean, for the
     * least resistant climbers (a drone resists 30%): an ordinary hit or bullet is 0.4 (0.28 after resistance), a
     * sprinting hit or Knockback I is 0.5 (0.35), a shotgun blast is 0.75 (0.53) - none of those dislodge it now, where
     * the sprinting hit and the shotgun both did. It takes a blow of 1.0 or more - Knockback II, a Punch II shotgun -
     * to throw a drone off, and more still for the heavier castes (a praetorian resists 70%).
     * </p>
     */
    @Unique
    private static final double blib$CLIMB_KNOCKOFF_STRENGTH = 0.7;

    /**
     * ⚠ TAIL, after the mob has moved this tick: the GOAP agent runs at the HEAD of tick and moves the mob along its
     * route, so by now this tick's climb (if any) is known, and anything set here applies to the next move.
     */
    @Inject(method = "tick", at = @At("TAIL"))
    private void blib$tickSurfaceClimb(CallbackInfo callbackInfo) {
        if ((Object) this instanceof Mob mob && mob instanceof PathSurfaceClimber) {
            SurfaceClimbController.entityTick(mob);
        }
    }

    /**
     * 🚨 Nov 10 - A CLIMBER HOLDING A WALL IS NOT ON A LADDER. [tester] xenos "struggle to transition from climbing
     * vines into their actual climbing upon leaves". Vines (and ladders, scaffolding, twisting vines) are vanilla
     * climbables, and a body whose feet are in one gets vanilla's ladder physics every tick: sideways speed clamped to
     * 0.15, and whenever it touches a wall, its vertical speed forced to 0.2 upward. A xenomorph that took hold of the
     * trunk or the leaves at the top of a vine was still standing in the vine block - so each tick its route's move
     * (across onto the leaves, or up the trunk at its own pace) was overwritten by vanilla shoving it up the vine,
     * pressed into the face it was trying to move along. While it holds a wall or ceiling the climb controller moves
     * it, not vanilla: it is not "on a climbable" then. On the vine itself, not holding anything, vanilla climbs it
     * exactly as before.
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
