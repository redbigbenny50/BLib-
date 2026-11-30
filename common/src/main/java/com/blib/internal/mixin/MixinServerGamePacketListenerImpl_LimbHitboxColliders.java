package com.blib.internal.mixin;

import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.blib.api.common.dismemberment.v1.hitbox.LimbHitboxColliders;

/**
 * Nov 28 - a player standing on a solid or platform limb is standing on something: without this the server's "flying is
 * not enabled on this server" check would kick them after a few seconds. See {@link LimbHitboxColliders}.
 */
@Mixin(ServerGamePacketListenerImpl.class)
public abstract class MixinServerGamePacketListenerImpl_LimbHitboxColliders {

    @Inject(method = "noBlocksAround", at = @At("HEAD"), cancellable = true, require = 0)
    private void blib$standingOnLimbCollider(Entity entity, CallbackInfoReturnable<Boolean> callback) {
        if (LimbHitboxColliders.isSupported(entity)) {
            callback.setReturnValue(false);
        }
    }
}
