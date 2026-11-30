package com.blib.internal.mixin;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.level.Level;
import net.minecraft.world.phys.AABB;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;

import com.blib.api.common.dismemberment.v1.hitbox.LimbHitboxColliders;

/**
 * Nov 28 - sneaking on a solid or platform limb: the edge check that keeps a sneaking player from walking off a block
 * counts such a limb as ground too. See {@link LimbHitboxColliders}.
 */
@Mixin(Player.class)
public abstract class MixinPlayer_LimbHitboxColliders {

    @WrapOperation(
        method = { "canFallAtLeast", "isAboveGround", "maybeBackOffFromEdge" },
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/level/Level;noCollision(Lnet/minecraft/world/entity/Entity;Lnet/minecraft/world/phys/AABB;)Z"
        ),
        require = 0
    )
    private boolean blib$sneakOnLimbColliders(Level level, Entity entity, AABB area, Operation<Boolean> original) {
        return original.call(level, entity, area) && !LimbHitboxColliders.blocksFall(entity, area);
    }
}
