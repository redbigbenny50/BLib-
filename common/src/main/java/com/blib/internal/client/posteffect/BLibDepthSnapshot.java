package com.blib.internal.client.posteffect;

import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.platform.TextureUtil;
import com.mojang.blaze3d.systems.RenderSystem;
import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.ApiStatus;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL30;

import com.blib.mod.BLib;

/**
 * A copy of the level depth buffer taken at the end of the level pass, before vanilla clears depth for the held item.
 * Post effects sample this copy. Costs one GPU-side {@code glCopyTexSubImage2D} per frame, no readback.
 */
@ApiStatus.Internal
public final class BLibDepthSnapshot {

    private static final int GL_DEPTH_COMPONENT24 = 33190;

    private static final int GL_DEPTH_COMPONENT = 6402;

    private static final int GL_TEXTURE_2D = 3553;

    private static final int GL_FLOAT = 5126;

    private static int textureId = -1;

    private static int width;

    private static int height;

    private static boolean failed;

    /**
     * Frames to wait before retrying a failed allocation, so a temporary failure doesn't disable the snapshot for the
     * session. See {@link #ensureTexture}.
     */
    private static final int RETRY_AFTER_FRAMES = 200;

    /** Frames left before the next allocation attempt after a failure; 0 when not waiting. */
    private static int retryCountdown;

    private BLibDepthSnapshot() {
        throw new UnsupportedOperationException();
    }

    /**
     * @return the snapshot texture, or the main target's live depth texture when no snapshot has been taken. The
     *         fallback keeps consumers working rather than handing them texture 0, though it will be the
     *         post-hand-clear depth and therefore mostly far plane.
     */
    public static int textureId() {
        if (textureId != -1) {
            return textureId;
        }

        var mainTarget = Minecraft.getInstance().getMainRenderTarget();

        return mainTarget == null ? 0 : mainTarget.getDepthTextureId();
    }

    public static boolean isAvailable() {
        return textureId != -1;
    }

    /**
     * Diagnostic only: counts completed captures so the mask probe can report how many landed between its reports. A
     * count near zero means the capture hook isn't firing; its injection is {@code require = 0}, so it can silently
     * stop matching.
     */
    public static int consumeCaptureCount() {
        var count = captureCount;

        captureCount = 0;

        return count;
    }

    private static int captureCount;

    /**
     * Copies the MainTarget's depth into the snapshot, at the end of the level pass while that depth still describes
     * the world.
     * <p>
     * {@code glCopyTexSubImage2D} copies from the bound read framebuffer, so the MainTarget is bound explicitly: other
     * mods (Polytone, for one) run their own passes at this hook and may leave their framebuffer bound. The previous
     * binding is restored afterwards.
     */
    public static void capture() {
        // Only while an effect is showing: its only reader is the post pipeline, which runs only then, and the copy is
        // a full-screen depth blit plus driver syncs every frame on every install otherwise.
        if (!BLibPostEffectPipeline.anyEffectActive()) {
            return;
        }

        // Runs under shader packs too: the post pipeline runs under a pack and this is its only usable scene depth.
        // At the end of the level pass the world's depth is complete and the hand isn't drawn yet, with or without
        // Iris.
        if (failed) {
            if (--retryCountdown > 0) {
                return;
            }

            failed = false;
        }

        var mainTarget = Minecraft.getInstance().getMainRenderTarget();

        if (mainTarget == null || mainTarget.width <= 0 || mainTarget.height <= 0) {
            return;
        }

        if (!ensureTexture(mainTarget.width, mainTarget.height)) {
            return;
        }

        var previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);
        var previousReadFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);

        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, mainTarget.frameBufferId);
        GlStateManager._bindTexture(textureId);

        GL11.glCopyTexSubImage2D(GL_TEXTURE_2D, 0, 0, 0, 0, 0, mainTarget.width, mainTarget.height);

        GlStateManager._bindTexture(previousTexture);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousReadFramebuffer);

        captureCount++;
    }

    public static void destroy() {
        if (textureId != -1) {
            TextureUtil.releaseTextureId(textureId);
            textureId = -1;
        }

        width = 0;
        height = 0;
    }

    private static boolean ensureTexture(int targetWidth, int targetHeight) {
        if (textureId != -1 && width == targetWidth && height == targetHeight) {
            return true;
        }

        RenderSystem.assertOnRenderThreadOrInit();

        destroy();

        // Drain errors other code left pending first: glGetError returns the oldest unread error, so otherwise another
        // mod's error would be read as this allocation failing.
        for (var drained = 0; drained < 16 && GL11.glGetError() != GL11.GL_NO_ERROR; drained++) {
            // discard
        }

        textureId = TextureUtil.generateTextureId();

        var previousTexture = GL11.glGetInteger(GL11.GL_TEXTURE_BINDING_2D);

        GlStateManager._bindTexture(textureId);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10241, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10240, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10242, 33071);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10243, 33071);
        GlStateManager._texImage2D(
            GL_TEXTURE_2D,
            0,
            GL_DEPTH_COMPONENT24,
            targetWidth,
            targetHeight,
            0,
            GL_DEPTH_COMPONENT,
            GL_FLOAT,
            null
        );
        GlStateManager._bindTexture(previousTexture);

        var error = GL11.glGetError();

        if (error != GL11.GL_NO_ERROR) {
            BLib.LOGGER.error(
                "[BLib] Depth snapshot texture allocation failed (GL error 0x{}); post effects will see the"
                    + " post-hand-clear depth until it is retried in a few seconds.",
                Integer.toHexString(error)
            );

            destroy();

            // A real failure (out of video memory mid-resize, say) is usually temporary, so retry after a short wait.
            failed = true;
            retryCountdown = RETRY_AFTER_FRAMES;

            return false;
        }

        width = targetWidth;
        height = targetHeight;

        return true;
    }
}
