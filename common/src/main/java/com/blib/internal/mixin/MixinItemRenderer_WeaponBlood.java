package com.blib.internal.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.client.resources.model.BakedModel;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.mod.client.blood.WeaponBlood;

/**
 * Advanced blood: blood on a held weapon, drawn right after the item's own quads while its transforms are still on the
 * pose stack. Items drawn by BLib models get theirs from the BLib render pipeline instead.
 */
@Mixin(ItemRenderer.class)
public abstract class MixinItemRenderer_WeaponBlood {

    /**
     * Whether this render call already drew its blood. NeoForge calls renderModelLists once per render pass and render
     * type, so a weapon with a layered model got its blood stacked (darker) on NeoForge only. Render thread only.
     */
    @org.spongepowered.asm.mixin.Unique
    private static boolean blib$bloodDrawn;

    @Inject(method = "render", at = @At("HEAD"))
    private void blib$resetWeaponBlood(
        ItemStack stack,
        ItemDisplayContext context,
        boolean leftHand,
        PoseStack poseStack,
        MultiBufferSource buffers,
        int light,
        int overlay,
        BakedModel model,
        CallbackInfo ci
    ) {
        blib$bloodDrawn = false;
    }

    @Inject(
        method = "render",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/entity/ItemRenderer;renderModelLists(Lnet/minecraft/client/resources/model/BakedModel;Lnet/minecraft/world/item/ItemStack;IILcom/mojang/blaze3d/vertex/PoseStack;Lcom/mojang/blaze3d/vertex/VertexConsumer;)V",
            shift = At.Shift.AFTER
        ),
        require = 0
    )
    private void blib$weaponBlood(
        ItemStack stack,
        ItemDisplayContext context,
        boolean leftHand,
        PoseStack poseStack,
        MultiBufferSource buffers,
        int light,
        int overlay,
        BakedModel model,
        CallbackInfo ci
    ) {
        if (blib$bloodDrawn) {
            return;
        }

        blib$bloodDrawn = true;
        WeaponBlood.renderVanilla(stack, context, poseStack, buffers, light, model);
    }
}
