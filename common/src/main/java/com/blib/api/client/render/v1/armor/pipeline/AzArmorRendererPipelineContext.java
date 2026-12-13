package com.blib.api.client.render.v1.armor.pipeline;

import net.minecraft.client.model.HumanoidModel;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.RenderType;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.ItemTags;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.component.DyedItemColor;
import org.jetbrains.annotations.Nullable;

import java.util.UUID;

import com.blib.api.client.render.v1.AzRendererPipeline;
import com.blib.api.client.render.v1.AzRendererPipelineContext;
import com.blib.api.client.render.v1.armor.model.bone.AzArmorBoneContext;
import com.blib.api.common.color.v1.Color;
import com.blib.internal.client.render.armor.compat.ShoulderSurfingCompat;

public class AzArmorRendererPipelineContext extends AzRendererPipelineContext<UUID, ItemStack> {

    private final AzArmorBoneContext boneContext;

    private HumanoidModel<?> baseModel;

    private EquipmentSlot currentSlot;

    private ItemStack currentStack;

    public AzArmorRendererPipelineContext(AzRendererPipeline<UUID, ItemStack> rendererPipeline) {
        super(rendererPipeline);
        this.baseModel = null;
        this.boneContext = new AzArmorBoneContext();
        this.currentEntity = null;
        this.currentSlot = null;
        this.currentStack = null;
    }

    @Override
    public RenderType getDefaultRenderType(
        ItemStack animatable,
        ResourceLocation texture,
        @Nullable MultiBufferSource bufferSource,
        float partialTick,
        RenderType defaultRenderType,
        float alpha
    ) {
        // Worked out here from this render's own wearer, not from a flag set in preRender: the render type is picked
        // before preRender runs, and one renderer is shared by every wearer of the item.
        return effectiveAlpha(alpha) < 1.0F
            ? RenderType.itemEntityTranslucentCull(texture)
            : defaultRenderType;
    }

    /** The configured alpha, lowered while ShoulderSurfing fades the camera entity wearing this piece. */
    public float effectiveAlpha(float configAlpha) {
        if (currentEntity != null && ShoulderSurfingCompat.isLoaded()) {
            var cameraAlpha = ShoulderSurfingCompat.getAlpha(currentEntity);

            if (cameraAlpha < 1.0F) {
                return cameraAlpha;
            }
        }

        return configAlpha;
    }

    public void prepare(
        @Nullable Entity entity,
        ItemStack stack,
        @Nullable EquipmentSlot slot,
        @Nullable HumanoidModel<?> baseModel
    ) {
        this.baseModel = baseModel;
        this.currentEntity = entity;
        this.currentStack = stack;
        this.animatable = stack;
        this.currentSlot = slot;
    }

    @Override
    public void releaseFrameRefs() {
        super.releaseFrameRefs();
        this.baseModel = null;
        this.currentStack = null;
        this.currentSlot = null;
    }

    @Override
    public Color getRenderColor(ItemStack animatable, float partialTick, int packedLight) {
        return this.currentStack.is(ItemTags.DYEABLE)
            ? Color.ofOpaque(
                DyedItemColor.getOrDefault(this.currentStack, -6265536)
            )
            : Color.WHITE;
    }

    public HumanoidModel<?> baseModel() {
        return baseModel;
    }

    public AzArmorBoneContext boneContext() {
        return boneContext;
    }

    public Entity currentEntity() {
        return currentEntity;
    }

    public EquipmentSlot currentSlot() {
        return currentSlot;
    }

    public ItemStack currentStack() {
        return currentStack;
    }
}
