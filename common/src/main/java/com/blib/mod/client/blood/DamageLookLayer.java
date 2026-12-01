package com.blib.mod.client.blood;

import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.EntityModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.entity.LivingEntityRenderer;
import net.minecraft.client.renderer.entity.RenderLayerParent;
import net.minecraft.client.renderer.entity.layers.RenderLayer;
import net.minecraft.world.entity.LivingEntity;
import org.jetbrains.annotations.NotNull;

/**
 * Nov 30 - draws {@link DamageLook} on vanilla-style mobs (anything with a {@link LivingEntityRenderer}). Added to
 * every such renderer as it is made, before the renderer's own layers, so armour and held items are drawn over the
 * blood. BLib's own models get {@link AzDamageLookLayer} instead.
 * <p>
 * With Cruor installed and this player's {@code defer_to_cruor} on, this layer draws nothing: Cruor paints its own
 * wounds on these models. BLib models still get the look, since Cruor can't paint them.
 */
public final class DamageLookLayer<T extends LivingEntity, M extends EntityModel<T>> extends RenderLayer<T, M> {

    private final RenderLayerParent<T, M> parent;

    public DamageLookLayer(RenderLayerParent<T, M> parent) {
        super(parent);
        this.parent = parent;
    }

    @Override
    public void render(
        @NotNull PoseStack poseStack,
        @NotNull MultiBufferSource buffers,
        int packedLight,
        @NotNull T entity,
        float limbSwing,
        float limbSwingAmount,
        float partialTick,
        float ageInTicks,
        float netHeadYaw,
        float headPitch
    ) {
        if (!BloodClient.isEnabled() || BloodClient.deferToCruor()) {
            return;
        }

        var pass = DamageLook.passFor(entity, parent.getTextureLocation(entity), packedLight);

        if (pass == null) {
            return;
        }

        getParentModel().renderToBuffer(
            poseStack,
            buffers.getBuffer(pass.renderType()),
            pass.packedLight(),
            LivingEntityRenderer.getOverlayCoords(entity, 0.0F),
            0xFFFFFFFF
        );
    }
}
