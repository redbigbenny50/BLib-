package com.blib.internal.mixin;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.entity.layers.HumanoidArmorLayer;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

/**
 * Hides armor over body parts that dismemberment hid on the parent model; the armor layer uses its own
 * {@link HumanoidModel} and would otherwise keep drawing them. Runs at the tail of {@code setPartVisibility}, after the
 * slot mask is applied.
 */
@Mixin(HumanoidArmorLayer.class)
public abstract class MixinHumanoidArmorLayer_Dismemberment<T extends LivingEntity, M extends HumanoidModel<T>, A extends HumanoidModel<T>> {

    @Inject(method = "setPartVisibility", at = @At("RETURN"))
    private void blib$mirrorParentHiddenParts(A armorModel, EquipmentSlot slot, CallbackInfo ci) {
        // getParentModel is declared on RenderLayer (the superclass), not on HumanoidArmorLayer itself, so @Shadow
        // can't resolve it. Cast through the inheritance chain instead; at runtime `this` is the
        // HumanoidArmorLayer instance, which extends RenderLayer.
        @SuppressWarnings("unchecked")
        var parent = ((RenderLayer<T, M>) (Object) this).getParentModel();

        if (parent == null) {
            return;
        }

        if (!parent.head.visible) {
            armorModel.head.visible = false;
        }

        if (!parent.hat.visible) {
            armorModel.hat.visible = false;
        }

        if (!parent.body.visible) {
            armorModel.body.visible = false;
        }

        if (!parent.rightArm.visible) {
            armorModel.rightArm.visible = false;
        }

        if (!parent.leftArm.visible) {
            armorModel.leftArm.visible = false;
        }

        if (!parent.rightLeg.visible) {
            armorModel.rightLeg.visible = false;
        }

        if (!parent.leftLeg.visible) {
            armorModel.leftLeg.visible = false;
        }
    }
}
