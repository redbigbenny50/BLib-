package com.blib.internal.mixin;

import net.minecraft.world.InteractionHand;
import net.minecraft.world.InteractionResult;
import net.minecraft.world.entity.Mob;
import net.minecraft.world.entity.player.Player;
import net.minecraft.world.item.Items;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.blib.api.common.capture.v1.CaptureRules;

/**
 * Tying a lead obeys {@link CaptureRules}: a refused mob shows the reason and nothing happens. Removing a lead is never
 * stopped. Hooks the head of {@code Mob.interact} because the lead is tied in {@code Entity.interact}, reached via
 * {@code super}. Server only.
 */
@Mixin(Mob.class)
public abstract class MixinMob_CaptureRulesLead {

    @Inject(method = "interact", at = @At("HEAD"), cancellable = true)
    private void blib$captureRulesLead(Player player, InteractionHand hand, CallbackInfoReturnable<InteractionResult> cir) {
        var self = (Mob) (Object) this;

        if (self.level().isClientSide || !self.isAlive() || self.isLeashed() || !player.getItemInHand(hand).is(Items.LEAD)) {
            return;
        }

        if (!CaptureRules.allow(player, self, CaptureRules.TOOL_LEAD)) {
            cir.setReturnValue(InteractionResult.FAIL);
        }
    }
}
