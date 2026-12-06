package com.blib.internal.mixin;

import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfoReturnable;

import com.blib.mod.common.blood.BloodServer;

/**
 * Nov 26 - advanced blood. Measures how much health (and absorption) a hurt really took - after armour, enchantments,
 * resistance and every mod's own changes - by reading it before and after, so it works the same on both loaders
 * whatever patches the hurt code carries. Only the server sends anything; see BloodServer.
 */
@Mixin(LivingEntity.class)
public abstract class MixinLivingEntity_BloodHit {

    @Unique
    private float blib$healthBeforeHurt = -1.0F;

    @Inject(method = "hurt", at = @At("HEAD"))
    private void blib$bloodBefore(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        var self = (LivingEntity) (Object) this;

        if (!self.level().isClientSide) {
            blib$healthBeforeHurt = self.getHealth() + self.getAbsorptionAmount();
        }
    }

    @Inject(method = "hurt", at = @At("RETURN"))
    private void blib$bloodAfter(DamageSource source, float amount, CallbackInfoReturnable<Boolean> cir) {
        var self = (LivingEntity) (Object) this;
        var before = blib$healthBeforeHurt;
        blib$healthBeforeHurt = -1.0F;

        if (before < 0.0F || self.level().isClientSide || !cir.getReturnValueZ()) {
            return;
        }

        var taken = before - (self.getHealth() + self.getAbsorptionAmount());

        if (taken > 0.0F) {
            BloodServer.onHurt(self, source, taken, amount);
        }
    }
}
