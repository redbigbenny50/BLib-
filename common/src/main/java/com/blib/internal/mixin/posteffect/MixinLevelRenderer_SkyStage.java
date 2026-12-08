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

import com.blib.internal.client.posteffect.BLibBlockEntityStage;
import com.blib.internal.client.posteffect.BLibGbufferUniforms;
import com.blib.internal.client.posteffect.BLibMainTargetMRT;
import com.blib.internal.client.posteffect.BLibSkyStage;
import com.blib.internal.client.posteffect.BLibWeatherStage;

/**
 * Marks the window in which the sky stage is drawing, so shaders vanilla reuses across stages can be treated
 * differently depending on when they run. See {@link BLibSkyStage}.
 * <p>
 * {@code require = 0} on the sky pair is deliberate: if a future Minecraft renames this, the flag stays false and
 * {@code position_tex_color} is treated as an overlay everywhere. That degrades to a cosmetic sky artifact rather than
 * wiping entity classification, which is the safer of the two failures.
 */
@Mixin(LevelRenderer.class)
public abstract class MixinLevelRenderer_SkyStage {

    /**
     * Clears the render-stage flags at the top of every level pass. A mod that cancels {@code renderSky} at HEAD skips
     * the end hook, and a stuck sky flag would make everything after it (even the underwater overlay) read as sky.
     */
    @Inject(method = "renderLevel", at = @At("HEAD"))
    private void blib$resetRenderStagesForFrame(
        DeltaTracker deltaTracker,
        boolean renderBlockOutline,
        Camera camera,
        GameRenderer gameRenderer,
        LightTexture lightTexture,
        Matrix4f frustumMatrix,
        Matrix4f projectionMatrix,
        CallbackInfo ci
    ) {
        BLibSkyStage.end();
        BLibWeatherStage.end();
        BLibBlockEntityStage.end();
        BLibGbufferUniforms.forceAuxWritesOffForFrame();

        // A shader pack can be switched on or off at any moment. Whether the auxiliary attachments belong on the main
        // target is decided at framebuffer creation; this is the only place that re-checks it. Steady state is one
        // boolean compare.
        BLibMainTargetMRT.reconcileForShaderPackState();
    }

    /**
     * Closes auxiliary writes at the end of the level pass. {@code toggleAuxColorMask} only runs from
     * {@code ShaderInstance.apply()}, so a mod drawing with its own GL programs would otherwise leave the mask open and
     * smear classification into the next frame.
     */
    @Inject(method = "renderLevel", at = @At("RETURN"))
    private void blib$closeAuxWritesAfterLevelPass(
        DeltaTracker deltaTracker,
        boolean renderBlockOutline,
        Camera camera,
        GameRenderer gameRenderer,
        LightTexture lightTexture,
        Matrix4f frustumMatrix,
        Matrix4f projectionMatrix,
        CallbackInfo ci
    ) {
        BLibGbufferUniforms.forceAuxWritesOffForFrame();
    }

    @Inject(method = "renderSky", at = @At("HEAD"), require = 0)
    private void blib$beginSkyStage(CallbackInfo ci) {
        BLibSkyStage.begin();
    }

    @Inject(method = "renderSky", at = @At("RETURN"), require = 0)
    private void blib$endSkyStage(CallbackInfo ci) {
        BLibSkyStage.end();
    }
}
