package com.blib.api.client.render.v1.item.model;

import net.minecraft.world.item.ItemStack;

import java.util.UUID;

import com.blib.api.client.render.v1.AzLayerRenderer;
import com.blib.api.client.render.v1.AzRendererPipelineContext;
import com.blib.api.client.render.v1.item.pipeline.AzItemRendererPipeline;

/**
 * Renders one named bone subtree of a geo model as an item (a mob's head, say). Ancestor bones' bind poses are skipped,
 * so item transforms don't shift when the body above that bone is edited. Renders nothing if the bone is missing.
 */
public class BLibGeoBoneItemModelRenderer extends AzItemModelRenderer {

    private final String targetBoneName;

    public BLibGeoBoneItemModelRenderer(
        AzItemRendererPipeline itemRendererPipeline,
        AzLayerRenderer<UUID, ItemStack> layerRenderer,
        String targetBoneName
    ) {
        super(itemRendererPipeline, layerRenderer);
        this.targetBoneName = targetBoneName;
    }

    @Override
    public void render(AzRendererPipelineContext<UUID, ItemStack> context, boolean isReRender) {
        if (!isReRender) {
            var animator = itemRendererPipeline.getRenderer().getAnimator();

            if (animator != null) {
                handleAnimation(animator, context.animatable(), context.partialTick());
            }
        }

        var poseStack = context.poseStack();
        itemRendererPipeline.getModelRenderTranslations().set(poseStack.last().pose());

        // Replace AzModelRenderer.render's top-level-bone walk with a single-bone walk on the configured
        // target. The ancestor chain (root → ... → target) is never traversed, so its bind-pose translations
        // can't compose into the matrix stack — that's the whole point of this subclass.
        var bakedModel = context.bakedModel();
        var target = bakedModel.getBoneOrNull(targetBoneName);

        itemRendererPipeline.updateAnimatedTextureFrame(context.animatable());

        if (target != null) {
            renderRecursively(context, target, isReRender);
        }

        itemRendererPipeline.config().renderEntry(context);
    }
}
