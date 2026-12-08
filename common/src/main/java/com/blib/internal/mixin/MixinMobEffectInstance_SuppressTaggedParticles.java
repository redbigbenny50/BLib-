package com.blib.internal.mixin;

import net.minecraft.world.effect.MobEffectInstance;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.blib.api.common.tag.v1.BLibMobEffectTags;

/**
 * {@link MobEffectInstance#isVisible()} returns false for effects tagged {@link BLibMobEffectTags#NO_PARTICLES},
 * however the instance was made, so no world particles. The effect icon still shows.
 */
@Mixin(MobEffectInstance.class)
public abstract class MixinMobEffectInstance_SuppressTaggedParticles {

    @Inject(method = "isVisible", at = @At("HEAD"), cancellable = true)
    private void blib$suppressTaggedParticles(CallbackInfoReturnable<Boolean> cir) {
        var instance = (MobEffectInstance) (Object) this;

        if (instance.getEffect().is(BLibMobEffectTags.NO_PARTICLES)) {
            cir.setReturnValue(false);
        }
    }
}
