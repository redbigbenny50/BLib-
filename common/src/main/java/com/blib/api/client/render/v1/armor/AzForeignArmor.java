package com.blib.api.client.render.v1.armor;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.texture.OverlayTexture;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import com.blib.api.BLibAPI;
import com.blib.api.common.mod.v1.BLibMod;
import com.blib.internal.client.service.BLibInternalClientServices;

/**
 * Draws armor from other mods that has no {@link AzArmorRenderer} but its own humanoid model, mainly GeckoLib armor,
 * one vanilla part at a time, following GeckoLib's {@code InternalUtil.tryRenderGeoArmorPiece}. Skip
 * {@code prepForRender} and the renderer logs an error instead of drawing. GeckoLib types stay inside the inner
 * {@link GeckoLib} class so nothing loads them when GeckoLib is absent.
 */
public final class AzForeignArmor {

    private static final BLibMod GECKOLIB = BLibAPI.createMod("geckolib");

    /**
     * {@return the model another mod wants drawn for this stack, or null when there is none} Loader hook first (that is
     * how GeckoLib registers on NeoForge, and how every other NeoForge armor mod does), then GeckoLib directly (which
     * is the only route on Fabric).
     */
    public static @Nullable HumanoidModel<?> getModel(
        LivingEntity livingEntity,
        ItemStack itemStack,
        EquipmentSlot equipmentSlot,
        HumanoidModel<?> baseModel
    ) {
        var model = BLibInternalClientServices.CLIENT_REGISTRY.getForeignArmorModel(livingEntity, itemStack, equipmentSlot, baseModel);

        if (model == null && GECKOLIB.isLoaded()) {
            model = GeckoLib.getModel(livingEntity, itemStack, equipmentSlot, baseModel);
        }

        return model == baseModel ? null : model;
    }

    /**
     * Draws one vanilla part's worth of a foreign model, posed like {@code baseModel} (whose parts the caller has
     * already positioned from the Az bone).
     */
    @SuppressWarnings({ "unchecked", "rawtypes" })
    public static void render(
        HumanoidModel<?> foreignModel,
        HumanoidModel<?> baseModel,
        ModelPart part,
        LivingEntity livingEntity,
        ItemStack itemStack,
        EquipmentSlot equipmentSlot,
        PoseStack poseStack,
        MultiBufferSource bufferSource,
        VertexSupplier vertexSupplier,
        int packedLight,
        int packedOverlay,
        int color,
        float partialTick
    ) {
        ((HumanoidModel) baseModel).copyPropertiesTo((HumanoidModel) foreignModel);

        if (GECKOLIB.isLoaded() && GeckoLib.isGeoArmor(foreignModel)) {
            GeckoLib.render(
                foreignModel,
                baseModel,
                part,
                livingEntity,
                itemStack,
                equipmentSlot,
                poseStack,
                bufferSource,
                packedLight,
                color,
                partialTick
            );

            return;
        }

        // A plain custom HumanoidModel: show only the part being drawn and render it through the mod's textures.
        restrictToPart(foreignModel, baseModel, part);
        foreignModel.renderToBuffer(poseStack, vertexSupplier.get(), packedLight, packedOverlay, color);
    }

    /** One vertex consumer per foreign texture layer; resolved lazily because a GeckoLib model never asks. */
    @FunctionalInterface
    public interface VertexSupplier {

        com.mojang.blaze3d.vertex.VertexConsumer get();
    }

    private static void restrictToPart(HumanoidModel<?> model, HumanoidModel<?> baseModel, ModelPart part) {
        model.setAllVisible(false);

        if (part == baseModel.head) {
            model.head.visible = true;
            model.hat.visible = true;
            model.hat.copyFrom(model.head);
        } else if (part == baseModel.body) {
            model.body.visible = true;
        } else if (part == baseModel.rightArm) {
            model.rightArm.visible = true;
        } else if (part == baseModel.leftArm) {
            model.leftArm.visible = true;
        } else if (part == baseModel.rightLeg) {
            model.rightLeg.visible = true;
        } else if (part == baseModel.leftLeg) {
            model.leftLeg.visible = true;
        }
    }

    /** Everything that names a GeckoLib type. Not loaded until {@link #GECKOLIB} says the mod is present. */
    private static final class GeckoLib {

        private static @Nullable HumanoidModel<?> getModel(
            LivingEntity livingEntity,
            ItemStack itemStack,
            EquipmentSlot equipmentSlot,
            HumanoidModel<?> baseModel
        ) {
            return software.bernie.geckolib.animatable.client.GeoRenderProvider.of(itemStack)
                .getGeoArmorRenderer(livingEntity, itemStack, equipmentSlot, (HumanoidModel<LivingEntity>) baseModel);
        }

        private static boolean isGeoArmor(HumanoidModel<?> model) {
            return model instanceof software.bernie.geckolib.renderer.GeoArmorRenderer<?>;
        }

        @SuppressWarnings({ "unchecked", "rawtypes" })
        private static void render(
            HumanoidModel<?> foreignModel,
            HumanoidModel<?> baseModel,
            ModelPart part,
            LivingEntity livingEntity,
            ItemStack itemStack,
            EquipmentSlot equipmentSlot,
            PoseStack poseStack,
            MultiBufferSource bufferSource,
            int packedLight,
            int color,
            float partialTick
        ) {
            var renderer = (software.bernie.geckolib.renderer.GeoArmorRenderer<?>) foreignModel;

            // The same limb and head figures vanilla's LivingEntityRenderer hands its layers.
            var limbSwing = livingEntity.walkAnimation.position(partialTick);
            var limbSwingAmount = Math.min(1.0F, livingEntity.walkAnimation.speed(partialTick));
            var bodyYaw = Mth.rotLerp(partialTick, livingEntity.yBodyRotO, livingEntity.yBodyRot);
            var headYaw = Mth.rotLerp(partialTick, livingEntity.yHeadRotO, livingEntity.yHeadRot);
            var netHeadYaw = Mth.wrapDegrees(headYaw - bodyYaw);
            var headPitch = Mth.lerp(partialTick, livingEntity.xRotO, livingEntity.getXRot());

            renderer.prepForRender(
                livingEntity,
                itemStack,
                equipmentSlot,
                baseModel,
                bufferSource,
                partialTick,
                limbSwing,
                limbSwingAmount,
                netHeadYaw,
                headPitch
            );
            ((HumanoidModel) baseModel).copyPropertiesTo((HumanoidModel) renderer);
            renderer.applyBoneVisibilityByPart(equipmentSlot, part, baseModel);
            renderer.renderToBuffer(poseStack, null, packedLight, OverlayTexture.NO_OVERLAY, color);
        }

        private GeckoLib() {
            throw new UnsupportedOperationException();
        }
    }

    private AzForeignArmor() {
        throw new UnsupportedOperationException();
    }
}
