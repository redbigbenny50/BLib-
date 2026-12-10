package com.blib.internal.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.blockentity.PistonHeadRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.block.piston.PistonMovingBlockEntity;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.api.common.block.v1.facade.ExternalFacadeCovers;
import com.blib.internal.facade.ExternalFacadeCoverCarrier;

/** While a piston draws a moving covered pipe, the pipe's model can find the cover it carries. */
@Mixin(PistonHeadRenderer.class)
public abstract class MixinPistonHeadRenderer_ExternalFacadeCover {

    @Inject(
        method = "render(Lnet/minecraft/world/level/block/piston/PistonMovingBlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V",
        at = @At("HEAD")
    )
    private void blib$drawWithCover(
        PistonMovingBlockEntity entity,
        float partialTick,
        PoseStack poseStack,
        MultiBufferSource buffers,
        int light,
        int overlay,
        CallbackInfo ci
    ) {
        var carried = ((ExternalFacadeCoverCarrier) entity).blib$carriedCovers().get(BlockPos.ZERO);
        // A cover kept only as saved (its facade's mod is gone) has nothing to draw.
        ExternalFacadeCovers.setDrawingMoved(carried != null && carried.isPresent() ? carried : null);
    }

    @Inject(
        method = "render(Lnet/minecraft/world/level/block/piston/PistonMovingBlockEntity;FLcom/mojang/blaze3d/vertex/PoseStack;Lnet/minecraft/client/renderer/MultiBufferSource;II)V",
        at = @At("RETURN")
    )
    private void blib$drawWithCoverDone(
        PistonMovingBlockEntity entity,
        float partialTick,
        PoseStack poseStack,
        MultiBufferSource buffers,
        int light,
        int overlay,
        CallbackInfo ci
    ) {
        ExternalFacadeCovers.setDrawingMoved(null);
    }
}
