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
 * Private framebuffer holding the six aux attachments while a shader pack owns the main target (attaching them there
 * breaks the pack's image). Draw buffer 0 is {@code GL_NONE}, so only the classification data is kept. Textures come
 * from {@link BLibMainTargetMRT}; this class owns the FBO and its depth texture.
 */
@ApiStatus.Internal
public final class BLibIrisAuxTarget {

    public static final BLibIrisAuxTarget INSTANCE = new BLibIrisAuxTarget();

    private static final int GL_FRAMEBUFFER = 36160;

    private static final int GL_COLOR_ATTACHMENT0 = 36064;

    private static final int GL_DEPTH_ATTACHMENT = 0x8D00;

    private static final int GL_TEXTURE_2D = 3553;

    private static final int GL_NONE = 0;

    private int frameBufferId = -1;

    private int width;

    private int height;

    /**
     * Our own depth texture, not the main target's. Before translucent terrain the main depth texture is still attached
     * to Iris's framebuffer, and sharing it between two framebuffers made the pass write no pixels at all on some
     * drivers. Scene depth is blitted into this copy instead.
     */
    private int depthTextureId = -1;

    private BLibIrisAuxTarget() {}

    public boolean isReady() {
        return frameBufferId != -1;
    }

    public int frameBufferId() {
        return frameBufferId;
    }

    /**
     * Creates or revalidates the framebuffer for the current main-target size, returning {@code true} if it is ready to
     * be bound. Compares the size on every call and rebuilds when it changed, rather than hooking every resize event.
     */
    public boolean ensure() {
        var mainTarget = Minecraft.getInstance().getMainRenderTarget();

        if (mainTarget == null || mainTarget.viewWidth <= 0 || mainTarget.viewHeight <= 0) {
            return false;
        }

        if (
            frameBufferId != -1
                && width == mainTarget.viewWidth
                && height == mainTarget.viewHeight
        ) {
            return true;
        }

        RenderSystem.assertOnRenderThreadOrInit();

        invalidate();

        width = mainTarget.viewWidth;
        height = mainTarget.viewHeight;

        frameBufferId = GL30.glGenFramebuffers();

        var previousDrawFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        var previousReadFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);

        GL30.glBindFramebuffer(GL_FRAMEBUFFER, frameBufferId);

        // Allocates the six textures and attaches them to whatever framebuffer is bound - ours, here.
        BLibMainTargetMRT.attachInternal(frameBufferId, width, height);

        // A depth attachment of our own. Filled each frame by blitting the scene depth in - see copySceneDepth.
        depthTextureId = TextureUtil.generateTextureId();

        GlStateManager._bindTexture(depthTextureId);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10241, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10240, 9728);
        GlStateManager._texImage2D(GL_TEXTURE_2D, 0, 0x81A6, width, height, 0, 0x1902, 0x1405, null);
        GlStateManager._bindTexture(0);

        GlStateManager._glFramebufferTexture2D(GL_FRAMEBUFFER, GL_DEPTH_ATTACHMENT, GL_TEXTURE_2D, depthTextureId, 0);

        // Buffer 0 discarded; 1-6 keep the classification. See the class note.
        GL30.glDrawBuffers(
            new int[] {
                GL_NONE,
                GL_COLOR_ATTACHMENT0 + 1,
                GL_COLOR_ATTACHMENT0 + 2,
                GL_COLOR_ATTACHMENT0 + 3,
                GL_COLOR_ATTACHMENT0 + 4,
                GL_COLOR_ATTACHMENT0 + 5,
                GL_COLOR_ATTACHMENT0 + 6
            }
        );

        var status = GL30.glCheckFramebufferStatus(GL_FRAMEBUFFER);

        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDrawFramebuffer);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousReadFramebuffer);

        if (status != GL30.GL_FRAMEBUFFER_COMPLETE) {
            // Logged as an error: an incomplete framebuffer silently discards every draw, which would otherwise look
            // like the classification pass not running.
            BLib.LOGGER.error(
                "[BLib] Iris auxiliary framebuffer is INCOMPLETE (status 0x{}); classification under a shader pack"
                    + " cannot run. Own depth texture {}, size {}x{}.",
                Integer.toHexString(status),
                depthTextureId,
                width,
                height
            );

            invalidate();

            return false;
        }

        BLib.LOGGER.info(
            "[BLib] Iris auxiliary framebuffer {} ready ({}x{}), own depth texture {}.",
            frameBufferId,
            width,
            height,
            depthTextureId
        );

        return true;
    }

    /**
     * Copies scene depth only if the framebuffer already exists, for use from the early hook.
     * <p>
     * Doesn't call {@link #ensure()}: creating the framebuffer mid-level-pass would allocate textures inside Iris's
     * pipeline. On the first frame the copy is skipped and the attachment keeps whatever it holds.
     */
    public void copySceneDepthIfReady() {
        if (frameBufferId == -1) {
            return;
        }

        copySceneDepth();
    }

    /**
     * Blits the scene depth from the main render target into our own depth attachment (depth only, nearest). Call
     * before any geometry is drawn into this framebuffer for the frame. Restores the previous bindings.
     */
    public void copySceneDepth() {
        var mainTarget = Minecraft.getInstance().getMainRenderTarget();

        if (mainTarget == null || frameBufferId == -1) {
            return;
        }

        var previousDraw = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        var previousRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);

        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, mainTarget.frameBufferId);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, frameBufferId);

        // 0x100 is GL_DEPTH_BUFFER_BIT, 0x2600 is GL_NEAREST - spec values, as elsewhere.
        GL30.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, 0x100, 0x2600);

        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDraw);
    }

    /**
     * Drops the framebuffer and our depth texture, and has {@link BLibMainTargetMRT} destroy the auxiliary textures.
     */
    public void invalidate() {
        if (frameBufferId != -1) {
            GL30.glDeleteFramebuffers(frameBufferId);
            frameBufferId = -1;
        }

        if (depthTextureId != -1) {
            TextureUtil.releaseTextureId(depthTextureId);
            depthTextureId = -1;
        }

        width = 0;
        height = 0;

        BLibMainTargetMRT.destroy();
    }
}
