package com.blib.internal.mixin.server;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.internal.common.perf.BLibPerfProfiler;

/**
 * Times every entity tick for {@code /blib perf} and marks the ticking entity so its path searches are charged to it.
 * Riders tick inside their vehicle's call; the profiler pauses the vehicle's clock so each is charged only for itself.
 */
@Mixin(ServerLevel.class)
public abstract class MixinServerLevel_PerfEntityTick {

    @Inject(method = "tickNonPassenger", at = @At("HEAD"))
    private void blib$perfTickNonPassengerHead(Entity entity, CallbackInfo ci) {
        if (BLibPerfProfiler.isActive()) {
            BLibPerfProfiler.pushEntity(entity);
        }
    }

    @Inject(method = "tickNonPassenger", at = @At("RETURN"))
    private void blib$perfTickNonPassengerReturn(Entity entity, CallbackInfo ci) {
        if (BLibPerfProfiler.isActive()) {
            BLibPerfProfiler.popEntity(entity);
        }
    }

    @Inject(method = "tickPassenger", at = @At("HEAD"))
    private void blib$perfTickPassengerHead(Entity vehicle, Entity passenger, CallbackInfo ci) {
        if (BLibPerfProfiler.isActive()) {
            BLibPerfProfiler.pushEntity(passenger);
        }
    }

    @Inject(method = "tickPassenger", at = @At("RETURN"))
    private void blib$perfTickPassengerReturn(Entity vehicle, Entity passenger, CallbackInfo ci) {
        if (BLibPerfProfiler.isActive()) {
            BLibPerfProfiler.popEntity(passenger);
        }
    }
}
