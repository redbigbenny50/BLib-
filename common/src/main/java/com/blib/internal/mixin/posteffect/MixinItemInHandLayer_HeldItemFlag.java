package com.blib.internal.mixin.posteffect;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.layers.ItemInHandLayer;
import net.minecraft.world.entity.LivingEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.internal.client.posteffect.BLibHeldItemRenderState;

/**
 * Pushes the held-item flag around {@link ItemInHandLayer#render}, so third-person held items skip thermal recoloring.
 * Flushes the buffer source at HEAD and RETURN: some items switch render type mid-layer, which would flush the body or
 * armor batch under the held-item flag and miscolor it.
 */
@Mixin(ItemInHandLayer.class)
public abstract class MixinItemInHandLayer_HeldItemFlag {

    /**
     * One bit per nested render call: whether HEAD flushed and pushed, so RETURN undoes exactly that. Render thread
     * only. The flushes cost two full batch flushes per mob holding an item, so they only happen while an effect that
     * reads the flag is showing.
     */
    @org.spongepowered.asm.mixin.Unique
    private static long blib$pushedBits;

    @org.spongepowered.asm.mixin.Unique
    private static int blib$depth;

    @Inject(method = "render", at = @At("HEAD"))
    private void blib$pushHeldItemFlag(
        PoseStack poseStack,
        MultiBufferSource buffer,
        int packedLight,
        LivingEntity livingEntity,
        float limbSwing,
        float limbSwingAmount,
        float partialTicks,
        float ageInTicks,
        float netHeadYaw,
        float headPitch,
        CallbackInfo ci
    ) {
        var push = com.blib.internal.client.posteffect.BLibPostEffectPipeline.anyEffectActive();
        var bit = 1L << Math.min(blib$depth, 63);
        blib$pushedBits = push ? blib$pushedBits | bit : blib$pushedBits & ~bit;
        blib$depth++;

        if (!push) {
            return;
        }

        if (buffer instanceof MultiBufferSource.BufferSource bufferSource) {
            bufferSource.endBatch();
        }

        BLibHeldItemRenderState.push();
    }

    @Inject(method = "render", at = @At("RETURN"))
    private void blib$popHeldItemFlag(
        PoseStack poseStack,
        MultiBufferSource buffer,
        int packedLight,
        LivingEntity livingEntity,
        float limbSwing,
        float limbSwingAmount,
        float partialTicks,
        float ageInTicks,
        float netHeadYaw,
        float headPitch,
        CallbackInfo ci
    ) {
        if (blib$depth == 0) {
            return;
        }

        blib$depth--;

        if ((blib$pushedBits & 1L << Math.min(blib$depth, 63)) == 0L) {
            return;
        }

        if (buffer instanceof MultiBufferSource.BufferSource bufferSource) {
            bufferSource.endBatch();
        }

        BLibHeldItemRenderState.pop();
    }
}
