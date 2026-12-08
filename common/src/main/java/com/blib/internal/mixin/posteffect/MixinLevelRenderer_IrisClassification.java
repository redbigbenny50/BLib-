package com.blib.internal.mixin.posteffect;

import net.minecraft.client.Camera;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.LightTexture;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.injection.At;
import org.spongepowered.asm.mixin.injection.Inject;
import org.spongepowered.asm.mixin.injection.callback.CallbackInfo;

import com.blib.internal.client.posteffect.BLibIrisAuxTarget;
import com.blib.internal.client.posteffect.BLibIrisClassificationPass;

/**
 * Captures scene depth before water is drawn, then runs {@link BLibIrisClassificationPass} at the end of the level
 * pass, testing against that copy so entities under water keep their classification. Running the whole pass earlier
 * writes nothing (cause unknown), so only the depth blit moves.
 */
@Mixin(LevelRenderer.class)
public abstract class MixinLevelRenderer_IrisClassification {

    /** Copies scene depth into the pass's private attachment while it still contains no translucent terrain. */
    @Inject(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/Sheets;translucentCullBlockSheet()Lnet/minecraft/client/renderer/RenderType;"
        ),
        require = 0
    )
    private void blib$captureSceneDepthBeforeWater(
        DeltaTracker deltaTracker,
        boolean renderBlockOutline,
        Camera camera,
        GameRenderer gameRenderer,
        LightTexture lightTexture,
        Matrix4f frustumMatrix,
        Matrix4f projectionMatrix,
        CallbackInfo ci
    ) {
        BLibIrisAuxTarget.INSTANCE.copySceneDepthIfReady();
    }

    /** Runs the pass where it works, against the pre-water depth captured above. */
    @Inject(method = "renderLevel", at = @At("RETURN"), require = 0)
    private void blib$irisClassificationRun(
        DeltaTracker deltaTracker,
        boolean renderBlockOutline,
        Camera camera,
        GameRenderer gameRenderer,
        LightTexture lightTexture,
        Matrix4f frustumMatrix,
        Matrix4f projectionMatrix,
        CallbackInfo ci
    ) {
        BLibIrisClassificationPass.run(deltaTracker, frustumMatrix, projectionMatrix);
    }
}
