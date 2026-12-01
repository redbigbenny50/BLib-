package com.blib.internal.mixin;

import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Final;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Shadow;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import java.util.List;

import com.blib.mod.client.blood.DamageLookLayer;

/**
 * Nov 30 - gives every vanilla-style mob renderer the advanced blood damage look. Added at the end of the base
 * constructor, so it sits before the layers each renderer adds itself: armour, held items and eyes draw over it.
 */
@Mixin(LivingEntityRenderer.class)
public abstract class MixinLivingEntityRenderer_DamageLook<T extends LivingEntity, M extends EntityModel<T>> {

    @Shadow
    @Final
    protected List<RenderLayer<T, M>> layers;

    @SuppressWarnings("unchecked")
    @Inject(method = "<init>", at = @At("TAIL"))
    private void blib$addDamageLook(EntityRendererProvider.Context context, M model, float shadowRadius, CallbackInfo ci) {
        layers.add(new DamageLookLayer<>((RenderLayerParent<T, M>) (Object) this));
    }
}
