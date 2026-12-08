package com.blib.api.client.render.v1.layer;

import java.util.function.Supplier;

import com.blib.api.client.animation.v1.animator.AzAnimator;
import com.blib.api.client.model.v1.AzBakedModel;
import com.blib.api.client.model.v1.AzBone;
import com.blib.api.client.render.v1.AzRendererPipelineContext;
import com.blib.internal.client.animation.AzAnimatorAccessor;

public interface AzRenderLayer<K, T> {

    void preRender(AzRendererPipelineContext<K, T> context);

    void render(AzRendererPipelineContext<K, T> context);

    void renderForBone(AzRendererPipelineContext<K, T> context, AzBone bone);

    /**
     * Whether this layer's translucent geometry is sorted together with the model's when the renderer has translucency
     * sorting on ({@code setTranslucencySorting(true)} on its config builder). Return {@code false} for layers drawn
     * over the model's own surfaces, like a glow or overlay texture: they are coplanar with the model, so sorting gains
     * nothing and interleaving them costs a draw call per switch. Opted-out layers still draw after all sorted
     * geometry, in order, as they do without sorting.
     *
     * @return {@code true} (the default) to sort this layer's translucent geometry with the model's
     */
    default boolean sortsTranslucency() {
        return true;
    }

    /**
     * Re-renders the animatable with another baked model posed like the one just drawn: bones with matching names copy
     * its animated pose and visibility. The base bone cache and animator are untouched. Use
     * {@link #reRenderWithAnimatedBakedModel} when the overlay has bones of its own to animate.
     *
     * @param model the model to render, or {@code null} for {@link AzBakedModel#getDefault()}
     */
    default void reRenderWithBakedModel(AzRendererPipelineContext<K, T> context, AzBakedModel model) {
        var baseModel = context.bakedModel();
        var targetModel = model != null ? model : AzBakedModel.getDefault();
        var baseAnimator = AzAnimatorAccessor.getOrNull(context.animatable());
        var baseContext = baseAnimator != null ? baseAnimator.context() : null;
        var overlay = baseModel != null ? AzOverlayModels.posedOverlay(baseContext, baseModel, targetModel) : targetModel;

        renderOverlay(context, overlay);
    }

    /**
     * Like {@link #reRenderWithBakedModel}, for overlays with animated bones of their own. The overlay gets its own
     * animator, synced each frame to the base tracks of the same name; shared bones are copied from the base. Don't
     * register sound or particle handlers on it unless they should fire twice. Costs one extra animator update per
     * frame.
     *
     * @param model                  the overlay's baked model template
     * @param overlayAnimatorFactory creates the overlay's animator; called once per animatable and overlay model
     */
    default void reRenderWithAnimatedBakedModel(
        AzRendererPipelineContext<K, T> context,
        AzBakedModel model,
        Supplier<? extends AzAnimator<?, T>> overlayAnimatorFactory
    ) {
        var baseModel = context.bakedModel();
        var targetModel = model != null ? model : AzBakedModel.getDefault();
        AzAnimator<?, T> baseAnimator = AzAnimatorAccessor.getOrNull(context.animatable());
        var overlay = baseModel != null
            ? AzOverlayModels.animatedOverlay(
                baseAnimator,
                context.animatable(),
                baseModel,
                targetModel,
                overlayAnimatorFactory,
                context.partialTick()
            )
            : targetModel;

        renderOverlay(context, overlay);
    }

    private void renderOverlay(AzRendererPipelineContext<K, T> context, AzBakedModel overlay) {
        var previousModel = context.bakedModel();
        context.setBakedModel(overlay);

        try {
            // Never re-run the base animator: the overlay is already posed.
            context.rendererPipeline().reRender(context, false);
        } finally {
            context.setBakedModel(previousModel);
        }
    }
}
