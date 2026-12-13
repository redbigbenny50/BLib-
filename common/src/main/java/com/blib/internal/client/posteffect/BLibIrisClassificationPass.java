package com.blib.internal.client.posteffect;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.ByteBufferBuilder;
import com.mojang.blaze3d.vertex.PoseStack;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.MultiBufferSource;
import net.minecraft.client.renderer.culling.Frustum;
import net.minecraft.util.Mth;
import org.jetbrains.annotations.ApiStatus;
import org.joml.Matrix4f;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import com.blib.mod.BLib;

/**
 * Re-renders visible entities into {@link BLibIrisAuxTarget} when a shader pack or Veil prevents the normal
 * classification, like vanilla's glowing-outline pass. Depth test on, depth write off, so the pack's depth is
 * untouched.
 */
@ApiStatus.Internal
public final class BLibIrisClassificationPass {

    private static final int GL_FRAMEBUFFER = 36160;

    private static boolean insidePass;

    /** True while the pass draws with BLib's private entity shaders (Veil replaced the patched ones). */
    private static boolean usingPrivateShaders;

    private static MultiBufferSource.BufferSource bufferSource;

    private BLibIrisClassificationPass() {
        throw new UnsupportedOperationException();
    }

    /**
     * True only while the classification pass is drawing. Consumer mixins that normally stand down under a shader pack
     * check this, since this pass is where their per-entity classification is wanted.
     */
    public static boolean isInsidePass() {
        return insidePass;
    }

    /**
     * {@return the pass's own buffer while it is drawing, otherwise null}
     * <p>
     * For render code that cannot use the buffer it was handed and would otherwise reach for the level's shared one
     * (armour models). Anything queued into the shared buffer during this pass is drawn later, by someone else, into
     * the real picture.
     */
    public static MultiBufferSource.BufferSource activeBufferSource() {
        return insidePass ? bufferSource : null;
    }

    /** {@return whether entity shaders are being swapped for BLib's private copies right now} */
    public static boolean isUsingPrivateShaders() {
        return usingPrivateShaders;
    }

    /**
     * Runs the pass, if a shader pack is active and something actually wants a classification.
     * <p>
     * Called at the end of {@code LevelRenderer.renderLevel} (the hand is not drawn yet). The depth it tests against is
     * copied earlier, before translucent terrain, so water surfaces don't hide entities below them.
     */
    public static void run(DeltaTracker deltaTracker, Matrix4f frustumMatrix, Matrix4f projectionMatrix) {
        if (!BLibIrisStage2.isEnabled()) {
            return;
        }

        // Also runs when Veil has replaced the patched entity programs, with or without Iris (see BLibVeilCompat).
        // Plain play never gets here, so its main-pass classification is untouched.
        if (!anyEffectRunning()) {
            return;
        }

        var packActive = BLibIrisCompat.isShaderPackActive();
        var veilReplaced = BLibVeilCompat.patchReplacedByVeil();

        if (!packActive && !veilReplaced) {
            return;
        }

        var mc = Minecraft.getInstance();
        var level = mc.level;
        var camera = mc.gameRenderer.getMainCamera();

        if (level == null || !BLibIrisAuxTarget.INSTANCE.ensure()) {
            return;
        }

        // The target is made (and kept at the window size) above even when no effect reads entities this frame: the
        // post pipeline will not run under a pack until it exists. Only the redraw itself is skipped.
        if (!wantsClassification()) {
            return;
        }

        // Don't copy depth here. The copy is taken earlier, before translucent terrain, by
        // MixinLevelRenderer_IrisClassification; copying now would include the water surface and make entities below it
        // fail the depth test. If the early copy didn't happen this frame, last frame's copy is used.

        RenderSystem.assertOnRenderThreadOrInit();

        var previousDrawFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        var previousReadFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);

        GL30.glBindFramebuffer(GL_FRAMEBUFFER, BLibIrisAuxTarget.INSTANCE.frameBufferId());

        // Binding a framebuffer doesn't set the viewport, and under a pack it is left at whatever Iris last used, so
        // set it explicitly. Restored on the way out.
        var previousViewport = new int[4];

        GL11.glGetIntegerv(GL11.GL_VIEWPORT, previousViewport);
        RenderSystem.viewport(0, 0, BLibMainTargetMRT.width(), BLibMainTargetMRT.height());

        // Set before the clear: clearAuxiliaryAttachments only touches the private framebuffer when this pass asks.
        privateBufferSource();
        insidePass = true;
        usingPrivateShaders = veilReplaced;

        // Every pixel must be defined each frame or last frame's classification smears across the view. Under a pack
        // the attachments hold nothing of ours yet, so start clean. Under Veil without a pack they already hold this
        // frame's terrain classification (the Sodium fixup ran earlier), so don't clear; entities are drawn over it.
        if (packActive) {
            BLibMainTargetMRT.clearAuxiliaryAttachments();
        }

        GL30.glBindFramebuffer(GL_FRAMEBUFFER, BLibIrisAuxTarget.INSTANCE.frameBufferId());

        // Disable scissor (inherited from Iris/Sodium it would clip us) and restore all changed state afterwards, since
        // this runs mid level pass. 3089 = GL_SCISSOR_TEST, 3042 = GL_BLEND, 2932 = GL_DEPTH_FUNC.
        var scissorWasEnabled = GL11.glIsEnabled(3089);
        var blendWasEnabled = GL11.glIsEnabled(3042);
        var previousDepthFunc = GL11.glGetInteger(2932);

        GlStateManager._disableScissorTest();

        // Pull the redrawn geometry toward the camera. It is already in the scene depth at exactly the same depth, so
        // GL_LEQUAL ties would resolve randomly per fragment (z-fighting). A polygon offset, as vanilla uses for
        // decals, lets the redraw win its own ties without punching through anything in front.
        RenderSystem.enablePolygonOffset();
        RenderSystem.polygonOffset(-3.0F, -3.0F);

        GlStateManager._enableDepthTest();
        // 515 is GL_LEQUAL.
        GlStateManager._depthFunc(515);
        GlStateManager._depthMask(false);
        GlStateManager._disableBlend();

        // Open the auxiliary writes here: they are off by default each frame, and the code that normally opens them
        // (BLibGbufferUniforms.apply) doesn't run under a pack. Reset the colour-mask cache so the next bind re-issues
        // it.
        for (var buffer = 1; buffer <= 6; buffer++) {
            GL30.glColorMaski(buffer, true, true, true, true);
        }

        BLibGbufferUniforms.resetColorMaskCache();

        // Blending would mix the classification byte with what is underneath instead of replacing it.
        BLibGbufferUniforms.disableAuxBlending();

        try {
            // Apply the camera rotation. Vanilla puts it on the model-view stack instead, which is back to identity by
            // the time this runs, so here it goes in the PoseStack (per-bone light undoes it, see
            // MixinModelPart_PerBoneLight).
            var poseStack = new PoseStack();

            poseStack.mulPose(frustumMatrix);
            // Our own buffer source, not the shared one: this runs while vanilla is mid-batch, so geometry queued into
            // the shared source would be flushed later by vanilla into the main target.
            var bufferSource = privateBufferSource();
            var cameraPosition = camera.getPosition();
            var partialTick = deltaTracker.getGameTimeDeltaPartialTick(false);
            var dispatcher = mc.getEntityRenderDispatcher();
            // Not LevelRenderer.getFrustum(): that is a NeoForge addition, unavailable in common code. Rebuild the
            // frustum from the two matrices instead, as LevelRenderer does.
            var frustum = new Frustum(frustumMatrix, projectionMatrix);

            frustum.prepare(cameraPosition.x, cameraPosition.y, cameraPosition.z);

            for (var entity : level.entitiesForRendering()) {
                if (entity == camera.getEntity() && !camera.isDetached()) {
                    // The wearer's own body is never part of what the helmet's optics show.
                    continue;
                }

                if (!dispatcher.shouldRender(entity, frustum, cameraPosition.x, cameraPosition.y, cameraPosition.z)) {
                    continue;
                }

                // Interpolated position and yaw, as LevelRenderer draws them. The raw tick values can be up to a tick
                // away from what is in the depth buffer, so moving or turning entities would lose the depth test
                // against themselves.
                dispatcher.render(
                    entity,
                    Mth.lerp(partialTick, entity.xOld, entity.getX()) - cameraPosition.x,
                    Mth.lerp(partialTick, entity.yOld, entity.getY()) - cameraPosition.y,
                    Mth.lerp(partialTick, entity.zOld, entity.getZ()) - cameraPosition.z,
                    Mth.lerp(partialTick, entity.yRotO, entity.getYRot()),
                    partialTick,
                    poseStack,
                    bufferSource,
                    dispatcher.getPackedLightCoords(entity, partialTick)
                );

            }

            bufferSource.endBatch();
        } catch (Throwable throwable) {
            BLib.LOGGER.error("[BLib] Iris classification pass failed: {}", throwable.toString());
        } finally {
            insidePass = false;
            usingPrivateShaders = false;

            RenderSystem.polygonOffset(0.0F, 0.0F);
            RenderSystem.disablePolygonOffset();

            // 3089 is GL_SCISSOR_TEST.
            if (scissorWasEnabled) {
                GlStateManager._enableScissorTest();
            }

            RenderSystem.viewport(
                previousViewport[0],
                previousViewport[1],
                previousViewport[2],
                previousViewport[3]
            );

            GlStateManager._depthMask(true);
            GlStateManager._depthFunc(previousDepthFunc);

            if (blendWasEnabled) {
                GlStateManager._enableBlend();
            } else {
                GlStateManager._disableBlend();
            }

            // Restore global state: colour masks and blend enables on draw buffers 1-6 are shared with Iris's own
            // colortex targets.
            // Blend goes back to what it was before the pass, as buffer 0 does: always enabling it left the pack's
            // later passes blending into colortex 1-6 when blend had been off.
            for (var buffer = 1; buffer <= 6; buffer++) {
                GL30.glColorMaski(buffer, true, true, true, true);

                if (blendWasEnabled) {
                    GL30.glEnablei(GL30.GL_BLEND, buffer);
                } else {
                    GL30.glDisablei(GL30.GL_BLEND, buffer);
                }
            }

            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDrawFramebuffer);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousReadFramebuffer);
        }
    }

    /**
     * A buffer source owned entirely by this pass, created once and reused.
     * <p>
     * Never share vanilla's: this pass runs while vanilla is part-way through its own batching, and anything queued
     * into the shared source is drawn by whoever flushes it next.
     */
    private static MultiBufferSource.BufferSource privateBufferSource() {
        if (bufferSource == null) {
            // 256 KiB initial capacity; it grows as needed and is reused for the lifetime of the game.
            bufferSource = MultiBufferSource.immediate(new ByteBufferBuilder(256 * 1024));
        }

        return bufferSource;
    }

    /**
     * Only worth drawing if a running post effect reads the entity inputs this frame. Checked here rather than left to
     * the caller so the pass costs nothing when no vision is up, or when the one that is up only recolours the scene.
     */
    private static boolean anyEffectRunning() {
        for (var effect : BLibPostEffectRegistry.ALL) {
            if (effect.isActive() && effect.shaderInstance() != null) {
                return true;
            }
        }

        return false;
    }

    private static boolean wantsClassification() {
        for (var effect : BLibPostEffectRegistry.ALL) {
            if (effect.isActive() && effect.shaderInstance() != null && effect.spec().needsEntitiesWhen().getAsBoolean()) {
                return true;
            }
        }

        return false;
    }
}
