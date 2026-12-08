package com.blib.internal.mixin;

import net.minecraft.world.entity.Mob;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.internal.common.perf.BLibPerfProfiler;

/**
 * Splits a mob's vanilla AI step for {@code /blib perf} at the calls Mob.serverAiStep makes: sensing and selectors,
 * navigation, customServerAiStep, then the controls. All injections are {@code require = 0}: a profiler must never stop
 * the game starting.
 */
@Mixin(Mob.class)
public abstract class MixinMob_PerfBreakdown {

    @Inject(method = "serverAiStep", at = @At("HEAD"), require = 0)
    private void blib$perfGoalsStart(CallbackInfo ci) {
        if (BLibPerfProfiler.isActive()) {
            BLibPerfProfiler.markSection((Mob) (Object) this, BLibPerfProfiler.SECTION_GOALS);
        }
    }

    @Inject(
        method = "serverAiStep",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/world/entity/ai/navigation/PathNavigation;tick()V"
        ),
        require = 0
    )
    private void blib$perfNavStart(CallbackInfo ci) {
        if (BLibPerfProfiler.isActive()) {
            BLibPerfProfiler.markSection((Mob) (Object) this, BLibPerfProfiler.SECTION_NAV);
        }
    }

    @Inject(
        method = "serverAiStep",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/Mob;customServerAiStep()V"),
        require = 0
    )
    private void blib$perfStepStart(CallbackInfo ci) {
        if (BLibPerfProfiler.isActive()) {
            BLibPerfProfiler.markSection((Mob) (Object) this, BLibPerfProfiler.SECTION_MOB_STEP);
        }
    }

    @Inject(
        method = "serverAiStep",
        at = @At(value = "INVOKE", target = "Lnet/minecraft/world/entity/ai/control/MoveControl;tick()V"),
        require = 0
    )
    private void blib$perfControlsStart(CallbackInfo ci) {
        if (BLibPerfProfiler.isActive()) {
            BLibPerfProfiler.markSection((Mob) (Object) this, BLibPerfProfiler.SECTION_CONTROLS);
        }
    }

    @Inject(method = "serverAiStep", at = @At("RETURN"), require = 0)
    private void blib$perfAiStepEnd(CallbackInfo ci) {
        if (BLibPerfProfiler.isActive()) {
            BLibPerfProfiler.markSection((Mob) (Object) this, -1);
        }
    }
}
