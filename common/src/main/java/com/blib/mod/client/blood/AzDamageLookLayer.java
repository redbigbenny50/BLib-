package com.blib.mod.client.blood;

import net.minecraft.world.entity.Entity;

import java.util.UUID;

import com.blib.api.client.model.v1.AzBone;
import com.blib.api.client.render.v1.AzRendererPipelineContext;
import com.blib.api.client.render.v1.layer.AzRenderLayer;

/**
 * Nov 30 - draws {@link DamageLook} on BLib (AzureLib-style) entity models. Every BLib entity renderer gets one, added
 * last by {@code AzEntityRendererConfig.Builder#build}, so no mod has to add it itself.
 * <p>
 * The re-render skips every quad whose part of the skin the overlay doesn't touch, and flat single-face cubes (fins,
 * whiskers), the same as the glow layer. Bones a renderer gives a texture of their own (attachments such as shackles)
 * keep that texture, as they do in the glow layer's pass, so they get no overlay.
 */
public final class AzDamageLookLayer<T> implements AzRenderLayer<UUID, T> {

    @Override
    public boolean sortsTranslucency() {
        return false;
    }

    @Override
    public void preRender(AzRendererPipelineContext<UUID, T> context) {}

    @Override
    public void render(AzRendererPipelineContext<UUID, T> context) {
        if (!(context.animatable() instanceof Entity entity) || !BloodClient.isEnabled()) {
            return;
        }

        var texture = context.rendererPipeline().config().textureLocation(context.currentEntity(), context.animatable());
        var pass = DamageLook.passFor(entity, texture, context.packedLight());

        if (pass == null) {
            return;
        }

        var prevRenderType = context.renderType();
        var prevVertexConsumer = context.vertexConsumer();
        var prevPackedLight = context.packedLight();
        var prevFilter = context.quadFilter();
        var prevSkipFlat = context.skipFlatCubes();

        try {
            context.setRenderType(pass.renderType());
            context.setPackedLight(pass.packedLight());
            context.setVertexConsumer(context.multiBufferSource().getBuffer(pass.renderType()));
            context.setQuadFilter(pass.stage().coverage());
            context.setSkipFlatCubes(true);
            context.rendererPipeline().reRender(context);
        } finally {
            context.setRenderType(prevRenderType);
            context.setVertexConsumer(prevVertexConsumer);
            context.setPackedLight(prevPackedLight);
            context.setQuadFilter(prevFilter);
            context.setSkipFlatCubes(prevSkipFlat);
        }
    }

    @Override
    public void renderForBone(AzRendererPipelineContext<UUID, T> context, AzBone bone) {}
}
