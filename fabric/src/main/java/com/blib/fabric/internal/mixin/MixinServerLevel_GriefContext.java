package com.blib.fabric.internal.mixin;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.fabric.internal.FabricGriefContext;

/**
 * Remembers which entity the server is ticking, so the mob griefing rule can be answered for that entity's claim (see
 * {@link MixinGameRules_ClaimGriefing}). NeoForge does this with its mob griefing event; Fabric has none.
 */
@Mixin(ServerLevel.class)
public abstract class MixinServerLevel_GriefContext {

    // No entity is ticking when a level starts its tick, so anything left on the stack is from a tick that threw.
    @Inject(method = "tick", at = @At("HEAD"))
    private void blib$resetGriefContext(java.util.function.BooleanSupplier hasTimeLeft, CallbackInfo ci) {
        FabricGriefContext.reset();
    }

    @Inject(method = "tickNonPassenger", at = @At("HEAD"))
    private void blib$enterNonPassenger(Entity entity, CallbackInfo ci) {
        FabricGriefContext.enter(entity);
    }

    @Inject(method = "tickNonPassenger", at = @At("RETURN"))
    private void blib$leaveNonPassenger(Entity entity, CallbackInfo ci) {
        FabricGriefContext.leave();
    }

    @Inject(method = "tickPassenger", at = @At("HEAD"))
    private void blib$enterPassenger(Entity vehicle, Entity passenger, CallbackInfo ci) {
        FabricGriefContext.enter(passenger);
    }

    @Inject(method = "tickPassenger", at = @At("RETURN"))
    private void blib$leavePassenger(Entity vehicle, Entity passenger, CallbackInfo ci) {
        FabricGriefContext.leave();
    }
}
