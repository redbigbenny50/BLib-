package com.blib.internal.mixin;

import com.llamalad7.mixinextras.injector.ModifyExpressionValue;
import com.llamalad7.mixinextras.injector.ModifyReturnValue;
import com.llamalad7.mixinextras.sugar.Local;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.phys.Vec3;
import net.minecraft.world.phys.shapes.VoxelShape;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

import com.blib.api.common.dismemberment.v1.hitbox.LimbHitboxColliders;

/**
 * Solid and platform limb hitboxes (AzureLib 3.2.10's bone-hitbox colliders, on BLib's limb hitboxes). See
 * {@link LimbHitboxColliders}. The two collision hooks are a single boolean read until a mob with such a limb exists.
 * The tick hook is an instanceof and a tag check per entity: it is what finds the first such mob, so it can't wait on
 * that flag. {@code require = 0} throughout: if another mod rewrites these methods the feature is lost, never the game.
 */
@Mixin(Entity.class)
public abstract class MixinEntity_LimbHitboxColliders {

    /** A move collides with solid and platform limbs as it does with boats and shulkers. */
    @ModifyExpressionValue(
        method = "collide",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;getEntityCollisions(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Ljava/util/List;"
        ),
        require = 0
    )
    private List<VoxelShape> blib$addLimbColliders(List<VoxelShape> original, @Local(argsOnly = true) Vec3 movement) {
        if (!LimbHitboxColliders.present()) {
            return original;
        }

        var self = (Entity) (Object) this;
        return LimbHitboxColliders.appendColliders(self, self.getBoundingBox().expandTowards(movement), original);
    }

    /** A mover left sunk into the top of a limb it may stand on is lifted onto it. */
    @ModifyReturnValue(method = "collide", at = @At("RETURN"), require = 0)
    private Vec3 blib$standOnLimbColliders(Vec3 result, @Local(argsOnly = true) Vec3 movement) {
        if (!LimbHitboxColliders.present()) {
            return result;
        }

        return LimbHitboxColliders.resolveStanding((Entity) (Object) this, movement, result);
    }

    /** A mob with such limbs carries whoever stands on them. Not gated on present(): this is what sets it. */
    @Inject(method = "tick", at = @At("TAIL"), require = 0)
    private void blib$carryLimbRiders(CallbackInfo callback) {
        LimbHitboxColliders.tickPlatform((Entity) (Object) this);
    }
}
