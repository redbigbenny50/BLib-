package com.blib.internal.mixin.posteffect;

import com.llamalad7.mixinextras.sugar.Local;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.model.geom.ModelPart;
import net.minecraft.client.renderer.LightTexture;
import net.minecraft.core.BlockPos;
import net.minecraft.world.level.LightLayer;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.ModifyVariable;

import com.blib.api.client.posteffect.v1.BLibPerBoneLightContext;
import com.blib.internal.client.posteffect.BLibIrisClassificationPass;
import com.blib.internal.client.posteffect.BLibLevelRenderState;

/**
 * In thermal vision, replaces the entity's {@code packedLight} with light sampled at each bone's world position, so
 * heat varies per bone. Vanilla's entity PoseStack holds no camera rotation (the camera rotation is on the model-view
 * stack), so its origin is the bone's camera-relative position; adding the camera position gives world coordinates.
 * BLib's shader-pack classification pass draws with the camera rotation in the PoseStack, so there the offset is turned
 * back by the inverse view rotation first. No-op outside thermal mode.
 */
@Mixin(ModelPart.class)
public abstract class MixinModelPart_PerBoneLight {

    @ModifyVariable(method = "compile", at = @At("HEAD"), argsOnly = true, ordinal = 0)
    private int blib$overridePackedLight(int packedLight, @Local(argsOnly = true) PoseStack.Pose pose) {
        var ctx = BLibPerBoneLightContext.current();

        if (ctx == null) {
            return packedLight;
        }

        // The origin transformed by the matrix is just its translation column: the bone's position relative to the
        // camera, rotated by the camera only inside the classification pass (see the class doc).
        var matrix = pose.pose();
        var cam = ctx.cameraPos();
        double x = matrix.m30();
        double y = matrix.m31();
        double z = matrix.m32();

        if (BLibIrisClassificationPass.isInsidePass()) {
            var inv = BLibLevelRenderState.viewMatrixInverse();
            double rx = inv.m00() * x + inv.m10() * y + inv.m20() * z;
            double ry = inv.m01() * x + inv.m11() * y + inv.m21() * z;
            double rz = inv.m02() * x + inv.m12() * y + inv.m22() * z;
            x = rx;
            y = ry;
            z = rz;
        }

        var bonePos = BlockPos.containing(cam.x + x, cam.y + y, cam.z + z);

        var level = ctx.level();
        int blockLight = Math.max(level.getBrightness(LightLayer.BLOCK, bonePos), ctx.blockLightFloor());
        int skyLight = level.getBrightness(LightLayer.SKY, bonePos);

        return LightTexture.pack(blockLight, skyLight);
    }
}
