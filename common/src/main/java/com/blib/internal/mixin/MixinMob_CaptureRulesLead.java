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
 * Nov 30 - a lead follows {@link CaptureRules} like every other capture tool: tying one to a mob a rule refuses shows
 * the reason and does nothing. Taking a lead off is never stopped.
 * <p>
 * ⚠ At the head of {@code Mob.interact}, not {@code checkAndHandleImportantInteractions}: verified in the 1.21.1 jar,
 * the lead is tied in {@code Entity.interact}, which {@code Mob.interact} reaches through {@code super.interact}
 * whenever the earlier step does not consume the click, so a FAIL there would not have stopped it. Server only: the
 * client sends the click to the server before it decides anything itself, and only the server knows if a mob is frozen.
 * </p>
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
