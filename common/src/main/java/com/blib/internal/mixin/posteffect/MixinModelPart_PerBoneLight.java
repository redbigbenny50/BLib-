package com.blib.internal.mixin.posteffect;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import org.joml.Vector4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import com.blib.api.client.posteffect.v1.BLibPerBoneLightContext;

/**
 * In thermal vision, replaces the entity's {@code packedLight} with light sampled at each bone's world position, so
 * heat varies per bone. The entity PoseStack holds no camera rotation, so its origin is the bone's camera-relative
 * position; adding the camera position gives world coordinates. No-op outside thermal mode.
 */
@Mixin(ModelPart.class)
public abstract class MixinModelPart_PerBoneLight {

    @ModifyVariable(method = "compile", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int blib$overridePackedLight(int packedLight, @Local(argsOnly = true) PoseStack.Pose pose) {
        var ctx = BLibPerBoneLightContext.current();

        if (ctx == null) {
            return packedLight;
        }

        // No camera rotation in this matrix (see the class doc), so the transformed origin is the bone's position
        // relative to the camera.
        var localOrigin = new Vector4f(0.0F, 0.0F, 0.0F, 1.0F);
        pose.pose().transform(localOrigin);

        var cam = ctx.cameraPos();
        var bonePos = BlockPos.containing(cam.x + localOrigin.x, cam.y + localOrigin.y, cam.z + localOrigin.z);

        var level = ctx.level();
        int blockLight = Math.max(level.getBrightness(LightLayer.BLOCK, bonePos), ctx.blockLightFloor());
        int skyLight = level.getBrightness(LightLayer.SKY, bonePos);

        return LightTexture.pack(blockLight, skyLight);
    }
}
