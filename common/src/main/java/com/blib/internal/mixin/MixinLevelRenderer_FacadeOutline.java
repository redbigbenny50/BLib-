package com.blib.internal.mixin;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.core.BlockPos;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.block.state.BlockState;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.api.common.block.v1.facade.FacadeBlock;
import com.blib.api.common.block.v1.facade.FacadeGeometry;

/**
 * Nov 7 - [stated] "when you look at them the outline isnt following the edges it has weird step like shapes".
 * <p>
 * A facade's selection outline is drawn from its real edges (FacadeGeometry.outlineEdges) instead of its shape - a
 * shape is made of boxes, so vanilla traced a slope's collision staircase. Same look as vanilla otherwise: black at 40%
 * opacity, each line's normal its own direction, as LevelRenderer.renderShape draws them. Only the outline changes;
 * collision, picking and walking are untouched. Pipes and cables carrying a cover keep their own outline.
 * </p>
 */
@Mixin(LevelRenderer.class)
public abstract class MixinLevelRenderer_FacadeOutline {

    @Inject(method = "renderHitOutline", at = @At("HEAD"), cancellable = true)
    private void blib$facadeOutline(
        PoseStack poseStack,
        VertexConsumer consumer,
        Entity entity,
        double camX,
        double camY,
        double camZ,
        BlockPos pos,
        BlockState state,
        CallbackInfo ci
    ) {
        if (!(state.getBlock() instanceof FacadeBlock facade)) {
            return;
        }

        var edges = FacadeGeometry.outlineEdges(
            facade.geometryShape(state),
            state.getValue(FacadeBlock.FACING),
            state.getValue(FacadeBlock.HALF)
        );
        var pose = poseStack.last();
        var ox = pos.getX() - camX;
        var oy = pos.getY() - camY;
        var oz = pos.getZ() - camZ;

        for (int i = 0; i + 5 < edges.length; i += 6) {
            float dx = edges[i + 3] - edges[i];
            float dy = edges[i + 4] - edges[i + 1];
            float dz = edges[i + 5] - edges[i + 2];
            float length = (float) Math.sqrt(dx * dx + dy * dy + dz * dz);

            if (length < 1.0e-6f) {
                continue;
            }

            dx /= length;
            dy /= length;
            dz /= length;
            consumer.addVertex(pose, (float) (edges[i] + ox), (float) (edges[i + 1] + oy), (float) (edges[i + 2] + oz))
                .setColor(0.0F, 0.0F, 0.0F, 0.4F)
                .setNormal(pose, dx, dy, dz);
            consumer.addVertex(pose, (float) (edges[i + 3] + ox), (float) (edges[i + 4] + oy), (float) (edges[i + 5] + oz))
                .setColor(0.0F, 0.0F, 0.0F, 0.4F)
                .setNormal(pose, dx, dy, dz);
        }

        ci.cancel();
    }
}
