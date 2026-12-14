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
 * <p>
 * Without a shader pack (Veil replaced the entity programs) the textures stay on the main target and this framebuffer
 * only borrows them, so the classification pass draws over the terrain classification already written this frame.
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

    /** The depth format copied from the main target, for the log line. */
    private int depthInternalFormat;

    /** Set when the framebuffer is (re)made, so the first blit afterwards is checked for a GL error. */
    private boolean checkNextBlit;

    /** True once a failed blit has been logged, so a broken setup logs once rather than every frame. */
    private boolean loggedBlitFailure;

    /** True while the framebuffer borrows the main target's textures instead of owning a private set. */
    private boolean sharesMainTarget;

    /**
     * {@link BLibMainTargetMRT#generation()} when the borrowed textures were attached; a change means they were remade.
     */
    private int sharedGeneration;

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

        // Without a pack the textures belong on the main target. Making a private set there moved them off it every
        // frame: the next frame's reconcile moved them back, so both sides rebuilt and logged each frame, and the
        // terrain classification written in between was thrown away. Borrow them instead.
        var shareMainTarget = !BLibIrisCompat.isShaderPackActive();

        if (
            shareMainTarget
                && (!BLibMainTargetMRT.isAttachedToMainTarget()
                    || BLibMainTargetMRT.width() != mainTarget.viewWidth
                    || BLibMainTargetMRT.height() != mainTarget.viewHeight)
        ) {
            return false;
        }

        if (
            frameBufferId != -1
                && width == mainTarget.viewWidth
                && height == mainTarget.viewHeight
                && sharesMainTarget == shareMainTarget
                && (!shareMainTarget || sharedGeneration == BLibMainTargetMRT.generation())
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

        if (shareMainTarget) {
            // Attaches the main target's existing textures to ours as well; nothing is allocated or moved.
            BLibMainTargetMRT.attachExistingToBoundFramebuffer();
            sharedGeneration = BLibMainTargetMRT.generation();
        } else {
            // Allocates the six textures and attaches them to whatever framebuffer is bound - ours, here.
            BLibMainTargetMRT.attachInternal(frameBufferId, width, height);
        }

        sharesMainTarget = shareMainTarget;

        // A depth attachment of our own. Filled each frame by blitting the scene depth in - see copySceneDepth.
        // A depth blit only works when both depth buffers have exactly the same format, and the main target's format
        // is not fixed: a mod that turns on the stencil buffer (Veil/Sable does) changes it to a depth-stencil format.
        // A fixed 24-bit texture made every blit fail there, so the pass tested against an empty depth buffer and drew
        // no entities at all. Copy the main target's real format instead.
        depthInternalFormat = mainDepthInternalFormat(mainTarget.frameBufferId);

        var hasStencil = isDepthStencilFormat(depthInternalFormat);

        depthTextureId = TextureUtil.generateTextureId();

        GlStateManager._bindTexture(depthTextureId);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10241, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10240, 9728);
        GlStateManager._texImage2D(
            GL_TEXTURE_2D,
            0,
            depthInternalFormat,
            width,
            height,
            0,
            hasStencil ? GL_DEPTH_STENCIL : 0x1902,
            hasStencil ? stencilPixelType(depthInternalFormat) : 0x1406,
            null
        );
        GlStateManager._bindTexture(0);

        GlStateManager._glFramebufferTexture2D(
            GL_FRAMEBUFFER,
            hasStencil ? GL_DEPTH_STENCIL_ATTACHMENT : GL_DEPTH_ATTACHMENT,
            GL_TEXTURE_2D,
            depthTextureId,
            0
        );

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
            "[BLib] Iris auxiliary framebuffer {} ready ({}x{}), own depth texture {} (format 0x{}){}.",
            frameBufferId,
            width,
            height,
            depthTextureId,
            Integer.toHexString(depthInternalFormat),
            shareMainTarget ? ", sharing the main target's attachments" : ""
        );

        // The early depth copy was skipped this frame (no framebuffer yet), so take one now rather than test against
        // an empty depth texture. Only without a pack: there the main target holds the scene depth at this point.
        checkNextBlit = true;

        if (shareMainTarget) {
            copySceneDepth();
        }

        return true;
    }

    private static final int GL_DEPTH_STENCIL = 0x84F9;

    private static final int GL_DEPTH_STENCIL_ATTACHMENT = 0x821A;

    private static final int GL_DEPTH_COMPONENT24 = 0x81A6;

    private static final int GL_DEPTH24_STENCIL8 = 0x88F0;

    private static final int GL_DEPTH32F_STENCIL8 = 0x8CAD;

    /**
     * {@return the sized internal format of the main target's depth buffer} Read from the framebuffer attachment, so it
     * is right whether the depth is a texture or a renderbuffer and whether or not it carries a stencil. Falls back to
     * 24-bit depth (the old fixed choice) if the driver won't say.
     */
    private static int mainDepthInternalFormat(int mainFramebufferId) {
        var previousRead = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);
        var format = 0;

        try {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, mainFramebufferId);

            // 0x8CD0/0x8CD1 = attachment object type/name, 0x1702 = GL_TEXTURE, 0x8D41 = GL_RENDERBUFFER,
            // 0x1003/0x8D44 = texture/renderbuffer internal format, 0x8069/0x8CA7 = texture/renderbuffer binding.
            var type = GL30.glGetFramebufferAttachmentParameteri(
                GL30.GL_READ_FRAMEBUFFER,
                GL_DEPTH_ATTACHMENT,
                0x8CD0
            );
            var name = GL30.glGetFramebufferAttachmentParameteri(
                GL30.GL_READ_FRAMEBUFFER,
                GL_DEPTH_ATTACHMENT,
                0x8CD1
            );

            if (type == 0x1702 && name > 0) {
                var previousTexture = GL11.glGetInteger(0x8069);

                GL11.glBindTexture(GL_TEXTURE_2D, name);
                format = GL11.glGetTexLevelParameteri(GL_TEXTURE_2D, 0, 0x1003);
                GL11.glBindTexture(GL_TEXTURE_2D, previousTexture);
            } else if (type == 0x8D41 && name > 0) {
                var previousRenderbuffer = GL11.glGetInteger(0x8CA7);

                GL30.glBindRenderbuffer(0x8D41, name);
                format = GL30.glGetRenderbufferParameteri(0x8D41, 0x8D44);
                GL30.glBindRenderbuffer(0x8D41, previousRenderbuffer);
            }
        } catch (Throwable throwable) {
            BLib.LOGGER.warn("[BLib] could not read the main target's depth format: {}", throwable.toString());
        } finally {
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead);
        }

        // An unsized answer (GL_DEPTH_COMPONENT / GL_DEPTH_STENCIL) can't size a texture reliably.
        if (format == 0 || format == 0x1902) {
            return GL_DEPTH_COMPONENT24;
        }

        if (format == GL_DEPTH_STENCIL) {
            return GL_DEPTH24_STENCIL8;
        }

        return format;
    }

    private static boolean isDepthStencilFormat(int internalFormat) {
        return internalFormat == GL_DEPTH24_STENCIL8 || internalFormat == GL_DEPTH32F_STENCIL8;
    }

    private static int stencilPixelType(int internalFormat) {
        // GL_FLOAT_32_UNSIGNED_INT_24_8_REV for the float format, GL_UNSIGNED_INT_24_8 otherwise.
        return internalFormat == GL_DEPTH32F_STENCIL8 ? 0x8DAD : 0x84FA;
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

        // Checked once after each rebuild: a failed blit leaves the depth empty and the pass draws nothing, silently.
        var check = checkNextBlit;

        if (check) {
            checkNextBlit = false;

            while (GL11.glGetError() != GL11.GL_NO_ERROR) {
                // Drop errors left by earlier calls so the check below only sees the blit's own.
            }
        }

        // 0x100 is GL_DEPTH_BUFFER_BIT, 0x2600 is GL_NEAREST - spec values, as elsewhere.
        GL30.glBlitFramebuffer(0, 0, width, height, 0, 0, width, height, 0x100, 0x2600);

        if (check) {
            var error = GL11.glGetError();

            if (error != GL11.GL_NO_ERROR && !loggedBlitFailure) {
                loggedBlitFailure = true;
                BLib.LOGGER.error(
                    "[BLib] scene depth copy for the classification pass failed (GL error 0x{}, our depth format 0x{});"
                        + " entities will be missing from the vision.",
                    Integer.toHexString(error),
                    Integer.toHexString(depthInternalFormat)
                );
            }
        }

        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousRead);
        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDraw);
    }

    /**
     * Drops the framebuffer and our depth texture, and has {@link BLibMainTargetMRT} destroy the auxiliary textures
     * when they are private to this framebuffer. Textures on the main target were only borrowed and are left alone.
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
        sharesMainTarget = false;

        if (!BLibMainTargetMRT.isAttachedToMainTarget()) {
            BLibMainTargetMRT.destroy();
        }
    }
}
