package com.blib.internal.mixin;

import net.minecraft.client.Minecraft;
import net.minecraft.world.InteractionHand;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.blib.api.client.render.v1.item.BLibItemTransformOverrides;

/**
 * With the {@code force-blocking} debug toggle on, makes {@link Minecraft#player} report it is raising its main-hand
 * item, so it renders in the blocking pose. Client only: the server player is untouched, so it can still walk and
 * attack normally.
 */
@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity_ForceBlocking {

    @Inject(method = "isUsingItem", at = @At("HEAD"), cancellable = true)
    private void blib$forceUsingItem(CallbackInfoReturnable<Boolean> cir) {
        if (blib$shouldForce()) {
            cir.setReturnValue(true);
        }
    }

    @Inject(method = "getUseItem", at = @At("HEAD"), cancellable = true)
    private void blib$forceUseItem(CallbackInfoReturnable<ItemStack> cir) {
        if (blib$shouldForce()) {
            var self = (LivingEntity) (Object) this;
            cir.setReturnValue(self.getMainHandItem());
        }
    }

    @Inject(method = "getUsedItemHand", at = @At("HEAD"), cancellable = true)
    private void blib$forceUsedItemHand(CallbackInfoReturnable<InteractionHand> cir) {
        if (blib$shouldForce()) {
            cir.setReturnValue(InteractionHand.MAIN_HAND);
        }
    }

    @Inject(method = "getUseItemRemainingTicks", at = @At("HEAD"), cancellable = true)
    private void blib$forceUseItemRemainingTicks(CallbackInfoReturnable<Integer> cir) {
        if (blib$shouldForce()) {
            // Any positive value satisfies vanilla's "is currently using" check in PlayerRenderer.getArmPose; this is
            // re-asserted every frame, so it never ticks down.
            cir.setReturnValue(100);
        }
    }

    @Unique
    private boolean blib$shouldForce() {
        if (!BLibItemTransformOverrides.isForceBlockingEnabled()) {
            return false;
        }

        var self = (LivingEntity) (Object) this;
        var mc = Minecraft.getInstance();

        // Local client player only. The integrated-server ServerPlayer is a different instance, so server logic runs
        // unmodified.
        return mc != null && self == mc.player;
    }
}
