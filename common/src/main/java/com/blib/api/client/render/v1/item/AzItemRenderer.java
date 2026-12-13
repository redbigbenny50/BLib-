package com.blib.api.client.render.v1.item;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.ItemRenderer;
import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

import com.blib.api.client.animation.v1.animator.AzItemAnimator;
import com.blib.api.client.model.v1.AzBakedModel;
import com.blib.api.client.render.v1.item.pipeline.AzItemRendererPipeline;
import com.blib.api.client.render.v1.item.pipeline.AzItemRendererPipelineContext;
import com.blib.internal.client.animation.molang.AzMolangQueryContext;
import com.blib.internal.client.render.AzProvider;
import com.blib.internal.client.render.item.AzItemGuiRenderUtil;
import com.blib.mod.common.registry.init.BLibDataComponents;

public abstract class AzItemRenderer {

    private final AzItemRendererConfig config;

    private final AzProvider<UUID, ItemStack> provider;

    public final AzItemRendererPipeline rendererPipeline;

    @Nullable
    private AzItemAnimator reusedAzItemAnimator;

    /** How many draws of this renderer are running, so only the outermost one lets go of the stack. */
    private int renderDepth;

    protected AzItemRenderer(
        AzItemRendererConfig config
    ) {
        this.rendererPipeline = createPipeline(config);
        this.provider = new AzProvider<>(
            config::createAnimator,
            config::modelLocation,
            animator -> animator.get(BLibDataComponents.AZ_ID.get())
        );
        this.config = config;
    }

    protected AzItemRendererPipeline createPipeline(AzItemRendererConfig config) {
        return new AzItemRendererPipeline(config, this);
    }

    public void renderByGui(
        ItemStack stack,
        ItemDisplayContext transformType,
        @NotNull PoseStack poseStack,
        @NotNull MultiBufferSource source,
        int packedLight
    ) {
        // Everything below that looks up the stack's animator (provider, layers, model renderer) resolves to the
        // animator for this display context's view.
        var previousView = com.blib.api.client.animation.v1.animator.AzItemAnimatorView.push(config.animatorView(transformType));
        // Lets Molang answer query.is_first_person for the item's own view.
        var previousDisplay = AzMolangQueryContext.INSTANCE.setItemDisplayContext(transformType);
        var previousAnimator = reusedAzItemAnimator;
        renderDepth++;

        try {
            var context = rendererPipeline.context();
            var model = provider.provideBakedModel(context.currentEntity(), stack);
            var itemContext = (AzItemRendererPipelineContext) context;

            itemContext.setTransformType(transformType);

            prepareAnimator(stack, model);

            AzItemGuiRenderUtil.renderInGui(config, rendererPipeline, stack, model, stack, poseStack, source, packedLight);
        } finally {
            AzMolangQueryContext.INSTANCE.setItemDisplayContext(previousDisplay);
            com.blib.api.client.animation.v1.animator.AzItemAnimatorView.restore(previousView);
            endRender(previousAnimator);
        }
    }

    public void renderByItem(
        ItemStack stack,
        ItemDisplayContext transformType,
        @NotNull PoseStack poseStack,
        @NotNull MultiBufferSource source,
        int packedLight
    ) {
        // See renderByGui.
        var previousView = com.blib.api.client.animation.v1.animator.AzItemAnimatorView.push(config.animatorView(transformType));
        var previousDisplay = AzMolangQueryContext.INSTANCE.setItemDisplayContext(transformType);
        var previousAnimator = reusedAzItemAnimator;
        renderDepth++;

        try {
            renderByItemInView(stack, transformType, poseStack, source, packedLight);
        } finally {
            AzMolangQueryContext.INSTANCE.setItemDisplayContext(previousDisplay);
            com.blib.api.client.animation.v1.animator.AzItemAnimatorView.restore(previousView);
            endRender(previousAnimator);
        }
    }

    /**
     * Lets go of the drawn stack after the outermost draw, like the entity renderers do. A stack in an item frame holds
     * its frame, and the frame its whole world, so a kept stack kept the old world in memory after the player left.
     */
    private void endRender(@Nullable AzItemAnimator previousAnimator) {
        renderDepth--;
        reusedAzItemAnimator = previousAnimator;

        if (renderDepth == 0) {
            reusedAzItemAnimator = null;
            rendererPipeline.context().releaseFrameRefs();
        }
    }

    private void renderByItemInView(
        ItemStack stack,
        ItemDisplayContext transformType,
        @NotNull PoseStack poseStack,
        @NotNull MultiBufferSource source,
        int packedLight
    ) {
        var context = rendererPipeline.context();
        var model = provider.provideBakedModel(context.currentEntity(), stack);
        var partialTick = Minecraft.getInstance().getTimer().getGameTimeDeltaPartialTick(false);
        var textureLocation = config.textureLocation(context.currentEntity(), stack);
        var renderType = rendererPipeline.context()
            .getDefaultRenderType(
                stack,
                textureLocation,
                source,
                partialTick,
                config.getRenderType(context.currentEntity(), stack),
                config.alpha(stack)
            );
        // TODO: Why the null check here?
        var withGlint = stack != null && stack.hasFoil();
        var buffer = ItemRenderer.getFoilBufferDirect(source, renderType, false, withGlint);
        var itemContext = (AzItemRendererPipelineContext) context;

        itemContext.setTransformType(transformType);

        prepareAnimator(stack, model);

        rendererPipeline.render(poseStack, model, stack, source, renderType, buffer, 0, partialTick, packedLight);
    }

    private void prepareAnimator(ItemStack stack, AzBakedModel model) {
        // Point the renderer's current animator reference to the cached entity animator before rendering.
        reusedAzItemAnimator = (AzItemAnimator) provider.provideAnimator(
            rendererPipeline.context().currentEntity(),
            stack
        );
    }

    public @Nullable AzItemAnimator getAnimator() {
        return reusedAzItemAnimator;
    }

    public AzItemRendererConfig config() {
        return config;
    }
}
