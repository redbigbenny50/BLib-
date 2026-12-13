package com.blib.api.client.render.v1.dismemberment;

import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.client.renderer.entity.EntityRenderer;
import net.minecraft.client.renderer.entity.EntityRendererProvider;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.Nullable;

import com.blib.api.client.render.v1.entity.AzEntityRenderer;
import com.blib.api.client.render.v1.entity.AzEntityRendererConfig;
import com.blib.api.client.render.v1.entity.pipeline.AzEntityRendererPipeline;
import com.blib.api.common.dismemberment.v1.entity.DismemberedLimbEntity;
import com.blib.internal.mixin.MixinEntityRenderDispatcher_Accessor;
import com.blib.internal.mixin.MixinLivingEntityRenderer_Accessor;
import com.blib.mod.BLib;

/**
 * Renderer for {@link DismemberedLimbEntity}. Takes model, texture and render type from the source mob's own
 * {@link net.minecraft.client.renderer.entity.EntityRenderer} via the limb's ghost, so variants carry over;
 * {@link LimbEntityModelRenderer} draws either the vanilla part or the geo subtree.
 */
public class LimbEntityRenderer extends AzEntityRenderer<DismemberedLimbEntity> {

    /**
     * Used when the source mob is not synced yet or draws with a vanilla renderer. It is BLib's shared default model,
     * which has none of the limb's bones: a geo limb that can't be resolved draws nothing, and a vanilla limb never
     * reads this (LimbEntityModelRenderer draws its ModelPart directly).
     */
    private static final ResourceLocation FALLBACK_MODEL = BLib.MOD.resources()
        .createLocation("geo/default_model.geo.json");

    /**
     * Used only for a limb whose source mob cannot be found. Vanilla's plain white texture always exists, so this never
     * logs a failed texture load.
     */
    private static final ResourceLocation FALLBACK_TEXTURE = ResourceLocation.withDefaultNamespace("textures/misc/white.png");

    @SuppressWarnings("unchecked")
    public LimbEntityRenderer(EntityRendererProvider.Context context) {
        super(
            AzEntityRendererConfig.<DismemberedLimbEntity>builder(
                LimbEntityRenderer::resolveModelLocation,
                LimbEntityRenderer::resolveTextureLocation
            )
                .setRenderType(LimbEntityRenderer::resolveRenderType)
                .setModelRenderer(
                    (pipeline, layer) -> new LimbEntityModelRenderer(
                        (AzEntityRendererPipeline<DismemberedLimbEntity>) pipeline,
                        layer
                    )
                )
                .setShadowRadius(0F)
                .build(),
            context
        );
    }

    private static ResourceLocation resolveModelLocation(DismemberedLimbEntity limb) {
        var ghost = limb.getOrCreateGhost();

        if (ghost == null) {
            return FALLBACK_MODEL;
        }

        var renderer = lookupSourceRenderer(ghost);

        // Only the geo path needs a model location bake. Vanilla limbs render through ModelPart
        // directly inside LimbEntityModelRenderer and never consult this value.
        if (renderer instanceof AzEntityRenderer<?> geoRenderer) {
            @SuppressWarnings({ "rawtypes", "unchecked" })
            var rawConfig = (AzEntityRendererConfig) geoRenderer.config();
            return rawConfig.modelLocation(ghost, ghost);
        }

        return FALLBACK_MODEL;
    }

    private static ResourceLocation resolveTextureLocation(DismemberedLimbEntity limb) {
        var ghost = limb.getOrCreateGhost();

        if (ghost == null) {
            return FALLBACK_TEXTURE;
        }

        var renderer = lookupSourceRenderer(ghost);

        if (renderer == null) {
            return FALLBACK_TEXTURE;
        }

        @SuppressWarnings({ "rawtypes", "unchecked" })
        var raw = (EntityRenderer) renderer;
        return raw.getTextureLocation(ghost);
    }

    /**
     * Mirrors the source mob's render type so cull and transparency carry over (the
     * {@link net.minecraft.client.model.EntityModel} for vanilla, the render-type provider for geo). Falls back to
     * {@code entityCutoutNoCull}, which suits thin geometry.
     */
    private static RenderType resolveRenderType(DismemberedLimbEntity limb) {
        var ghost = limb.getOrCreateGhost();
        var texture = resolveTextureLocation(limb);

        if (ghost == null) {
            return RenderType.entityCutoutNoCull(texture);
        }

        var renderer = lookupSourceRenderer(ghost);

        if (renderer instanceof AzEntityRenderer<?> geoRenderer) {
            @SuppressWarnings({ "rawtypes", "unchecked" })
            var rawConfig = (AzEntityRendererConfig) geoRenderer.config();
            return rawConfig.getRenderType(ghost, ghost);
        }

        if (renderer instanceof LivingEntityRenderer<?, ?> living) {
            var model = ((MixinLivingEntityRenderer_Accessor) living).blib$getModel();

            if (model != null) {
                return model.renderType(texture);
            }
        }

        return RenderType.entityCutoutNoCull(texture);
    }

    private static @Nullable EntityRenderer<?> lookupSourceRenderer(LivingEntity ghost) {
        var dispatcher = Minecraft.getInstance().getEntityRenderDispatcher();
        return ((MixinEntityRenderDispatcher_Accessor) dispatcher).blib$getRenderers().get(ghost.getType());
    }
}
