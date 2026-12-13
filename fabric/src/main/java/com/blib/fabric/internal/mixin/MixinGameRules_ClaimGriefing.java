package com.blib.fabric.internal.mixin;

import net.minecraft.world.level.GameRules;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.blib.fabric.internal.FabricGriefContext;

/**
 * The mob griefing rule reads false for an entity standing in a claim that forbids mob griefing, as NeoForge's mob
 * griefing event does. Fabric only protected claims from endermen; zombies breaking doors, ravagers, withers, sheep,
 * foxes and the rest went through. The key is compared first, so every other rule read costs one reference check. The
 * AVP mods' own mobs are left out (FabricGriefContext), matching NeoForge, where their direct rule reads never reach
 * the event.
 */
@Mixin(GameRules.class)
public abstract class MixinGameRules_ClaimGriefing {

    @Inject(method = "getBoolean", at = @At("RETURN"), cancellable = true)
    private void blib$claimGriefing(GameRules.Key<GameRules.BooleanValue> key, CallbackInfoReturnable<Boolean> cir) {
        if (key == GameRules.RULE_MOBGRIEFING && cir.getReturnValueZ() && !FabricGriefContext.mayGrief()) {
            cir.setReturnValue(false);
        }
    }
}
