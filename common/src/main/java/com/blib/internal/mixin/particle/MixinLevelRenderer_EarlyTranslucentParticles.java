package com.blib.internal.mixin.particle;

import com.llamalad7.mixinextras.injector.wrapoperation.Operation;
import com.llamalad7.mixinextras.injector.wrapoperation.WrapOperation;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.Tesselator;
import net.minecraft.client.Minecraft;
import net.minecraft.client.particle.Particle;
import net.minecraft.client.renderer.GameRenderer;
import net.minecraft.client.renderer.LevelRenderer;
import net.minecraft.client.renderer.RenderType;
import org.joml.Matrix4f;
import org.spongepowered.asm.mixin.Mixin;
import org.spongepowered.asm.mixin.Unique;
import org.spongepowered.asm.mixin.injection.At;

import com.blib.api.client.render.v1.particle.BLibParticleRenderTypes;
import com.blib.mod.BLib;

/**
 * Draws {@link BLibParticleRenderTypes#TRANSLUCENT_BEHIND_GLASS} particles just before the translucent block layer, so
 * glass and water are drawn over them instead of hiding them. Wraps the {@code renderSectionLayer} call site inside
 * {@code renderLevel}, which survives Sodium (it replaces the method body, not the call). {@code require = 0}: if the
 * call ever stops matching, these particles are simply not drawn rather than crashing the game.
 */
@Mixin(LevelRenderer.class)
public abstract class MixinLevelRenderer_EarlyTranslucentParticles {

    @Unique
    private static boolean blib$loggedFailure;

    @WrapOperation(
        method = "renderLevel",
        at = @At(
            value = "INVOKE",
            target = "Lnet/minecraft/client/renderer/LevelRenderer;renderSectionLayer(Lnet/minecraft/client/renderer/RenderType;DDDLorg/joml/Matrix4f;Lorg/joml/Matrix4f;)V"
        ),
        require = 0
    )
    private void blib$drawParticlesBeforeTranslucent(
        LevelRenderer self,
        RenderType renderType,
        double x,
        double y,
        double z,
        Matrix4f frustumMatrix,
        Matrix4f projectionMatrix,
        Operation<Void> original
    ) {
        if (renderType == RenderType.translucent()) {
            blib$drawEarlyParticles();
        }

        original.call(self, renderType, x, y, z, frustumMatrix, projectionMatrix);
    }

    @Unique
    private static void blib$drawEarlyParticles() {
        var minecraft = Minecraft.getInstance();
        var queue = ((ParticleEngineAccessor) minecraft.particleEngine).blib$getParticles()
            .get(BLibParticleRenderTypes.TRANSLUCENT_BEHIND_GLASS);

        if (queue == null || queue.isEmpty()) {
            return;
        }

        var camera = minecraft.gameRenderer.getMainCamera();
        var partialTick = camera.getPartialTickTime();
        var lightTexture = minecraft.gameRenderer.lightTexture();

        BLibParticleRenderTypes.setDrawingEarly(true);
        lightTexture.turnOnLightLayer();
        RenderSystem.enableDepthTest();

        try {
            RenderSystem.setShader(GameRenderer::getParticleShader);

            var builder = BLibParticleRenderTypes.TRANSLUCENT_BEHIND_GLASS.begin(
                Tesselator.getInstance(),
                minecraft.getTextureManager()
            );

            if (builder != null) {
                for (Particle particle : queue) {
                    particle.render(builder, camera, partialTick);
                }

                var mesh = builder.build();

                if (mesh != null) {
                    BufferUploader.drawWithShader(mesh);
                }
            }
        } catch (Throwable throwable) {
            if (!blib$loggedFailure) {
                blib$loggedFailure = true;
                BLib.LOGGER.error("[BLib] early translucent particle draw failed; those particles are skipped this frame", throwable);
            }
        } finally {
            BLibParticleRenderTypes.setDrawingEarly(false);
            // Restore what the particle engine leaves behind, so the translucent layer starts from the usual state.
            RenderSystem.depthMask(true);
            RenderSystem.disableBlend();
            lightTexture.turnOffLightLayer();
        }
    }
}
