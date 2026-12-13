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
 * Owns the six aux colour attachments on the main target (1 mask RG8, 2 lightmap, 3 normal, 4 draw data, 5 specular, 6
 * material id R8) and the {@code glDrawBuffers} state that keeps them attached. Mixins call
 * {@link #attach(int, int, int)}, {@link #destroy()} and {@link #clearAuxiliaryAttachments()}.
 */
@ApiStatus.Internal
public final class BLibMainTargetMRT {

    private static final int GL_COLOR_ATTACHMENT0 = 36064;

    private static final int GL_COLOR_ATTACHMENT1 = 36065;

    private static final int GL_COLOR_ATTACHMENT2 = 36066;

    private static final int GL_COLOR_ATTACHMENT3 = 36067;

    private static final int GL_COLOR_ATTACHMENT4 = 36068;

    private static final int GL_COLOR_ATTACHMENT5 = 36069;

    private static final int GL_COLOR_ATTACHMENT6 = 36070;

    private static final int GL_R8 = 33321;

    private static final int GL_RED = 6403;

    private static final int GL_RG8 = 33323;

    private static final int GL_RG = 33319;

    private static final int GL_RGBA8 = 32856;

    private static final int GL_RGBA = 6408;

    private static final int GL_UNSIGNED_BYTE = 5121;

    private static final int GL_TEXTURE_2D = 3553;

    private static int entityMaskTextureId = -1;

    private static int entityLightmapTextureId = -1;

    private static int entityNormalTextureId = -1;

    private static int entityDrawDataTextureId = -1;

    private static int entitySpecularTextureId = -1;

    private static int entityMaterialIdTextureId = -1;

    private static int width;

    private static int height;

    private static boolean attached;

    /**
     * Whether the six attachments are on the main target rather than the private Iris framebuffer. {@code attached}
     * alone only says they exist; code that maps draw buffers on the main target must also check this, or it maps seven
     * draw buffers onto a target with one attachment.
     */
    private static boolean attachedToMainTarget;

    /**
     * Null until the first reconcile, so the very first call always establishes a baseline rather than assuming one.
     */
    private static Boolean lastKnownShaderPackActive;

    /**
     * The MainTarget FBO the auxiliary attachments belong to, so the clear can bind it rather than trust the caller.
     */
    private static int attachedFrameBufferId = -1;

    /**
     * Goes up each time the six textures are made again. The driver may hand back the same texture ids after a resize,
     * so anything that caches the textures (a framebuffer they are attached to) must compare this, not the ids.
     */
    private static int generation;

    private BLibMainTargetMRT() {
        throw new UnsupportedOperationException();
    }

    public static int generation() {
        return generation;
    }

    public static boolean isAttached() {
        return attached;
    }

    /**
     * True only when the attachments are on the main render target, as opposed to the private Iris framebuffer.
     * <p>
     * Anything that touches global GL state on behalf of the attachments must check this, not {@link #isAttached()}.
     * Colour masks and blend enables are per draw buffer but not per framebuffer, so under a shader pack they would
     * also apply to the pack's own gbuffer and composite passes.
     */
    public static boolean isAttachedToMainTarget() {
        return attached && attachedToMainTarget;
    }

    public static int entityMaskTextureId() {
        return entityMaskTextureId;
    }

    public static int entityLightmapTextureId() {
        return entityLightmapTextureId;
    }

    public static int entityNormalTextureId() {
        return entityNormalTextureId;
    }

    public static int entityDrawDataTextureId() {
        return entityDrawDataTextureId;
    }

    public static int entitySpecularTextureId() {
        return entitySpecularTextureId;
    }

    public static int entityMaterialIdTextureId() {
        return entityMaterialIdTextureId;
    }

    public static int width() {
        return width;
    }

    public static int height() {
        return height;
    }

    /**
     * Allocates the six auxiliary attachments on the main target's {@code frameBufferId}, leaving it bound. Does
     * nothing under a shader pack or when no post effect is registered.
     */
    public static void attach(int frameBufferId, int viewWidth, int viewHeight) {
        if (BLibIrisCompat.isShaderPackActive() || BLibPostEffectRegistry.ALL.isEmpty()) {
            return;
        }

        attachInternal(frameBufferId, viewWidth, viewHeight);

        attachedToMainTarget = true;
    }

    /**
     * The body of {@link #attach}, without the shader-pack guard.
     * <p>
     * Under a shader pack the attachments must not go on the main render target, but {@link BLibIrisAuxTarget} still
     * needs exactly these textures, formats and filtering, so it calls this rather than keeping a second copy.
     */
    static void attachInternal(int frameBufferId, int viewWidth, int viewHeight) {
        RenderSystem.assertOnRenderThreadOrInit();

        // Assume the private framebuffer; attach() flips this back on for the main-target path.
        attachedToMainTarget = false;

        destroy();

        generation++;
        attachedFrameBufferId = frameBufferId;
        width = viewWidth;
        height = viewHeight;

        // entityMask is RG8: R holds the category byte (entity / terrain / particle / sky / celestial / held item), G
        // the background-entity lane flags (set from the patcher's BlibBackgroundEntity uniforms).
        entityMaskTextureId = TextureUtil.generateTextureId();
        GlStateManager._bindTexture(entityMaskTextureId);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10241, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10240, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10242, 33071);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10243, 33071);
        GlStateManager._texImage2D(GL_TEXTURE_2D, 0, GL_RG8, viewWidth, viewHeight, 0, GL_RG, GL_UNSIGNED_BYTE, null);

        entityLightmapTextureId = TextureUtil.generateTextureId();
        GlStateManager._bindTexture(entityLightmapTextureId);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10241, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10240, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10242, 33071);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10243, 33071);
        GlStateManager._texImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, viewWidth, viewHeight, 0, GL_RGBA, GL_UNSIGNED_BYTE, null);

        entityNormalTextureId = TextureUtil.generateTextureId();
        GlStateManager._bindTexture(entityNormalTextureId);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10241, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10240, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10242, 33071);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10243, 33071);
        GlStateManager._texImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, viewWidth, viewHeight, 0, GL_RGBA, GL_UNSIGNED_BYTE, null);

        entityDrawDataTextureId = TextureUtil.generateTextureId();
        GlStateManager._bindTexture(entityDrawDataTextureId);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10241, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10240, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10242, 33071);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10243, 33071);
        GlStateManager._texImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, viewWidth, viewHeight, 0, GL_RGBA, GL_UNSIGNED_BYTE, null);

        entitySpecularTextureId = TextureUtil.generateTextureId();
        GlStateManager._bindTexture(entitySpecularTextureId);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10241, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10240, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10242, 33071);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10243, 33071);
        GlStateManager._texImage2D(GL_TEXTURE_2D, 0, GL_RGBA8, viewWidth, viewHeight, 0, GL_RGBA, GL_UNSIGNED_BYTE, null);

        entityMaterialIdTextureId = TextureUtil.generateTextureId();
        GlStateManager._bindTexture(entityMaterialIdTextureId);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10241, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10240, 9728);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10242, 33071);
        GlStateManager._texParameter(GL_TEXTURE_2D, 10243, 33071);
        GlStateManager._texImage2D(GL_TEXTURE_2D, 0, GL_R8, viewWidth, viewHeight, 0, GL_RED, GL_UNSIGNED_BYTE, null);

        GlStateManager._bindTexture(0);

        GlStateManager._glBindFramebuffer(36160, frameBufferId);
        GlStateManager._glFramebufferTexture2D(36160, GL_COLOR_ATTACHMENT1, GL_TEXTURE_2D, entityMaskTextureId, 0);
        GlStateManager._glFramebufferTexture2D(36160, GL_COLOR_ATTACHMENT2, GL_TEXTURE_2D, entityLightmapTextureId, 0);
        GlStateManager._glFramebufferTexture2D(36160, GL_COLOR_ATTACHMENT3, GL_TEXTURE_2D, entityNormalTextureId, 0);
        GlStateManager._glFramebufferTexture2D(36160, GL_COLOR_ATTACHMENT4, GL_TEXTURE_2D, entityDrawDataTextureId, 0);
        GlStateManager._glFramebufferTexture2D(36160, GL_COLOR_ATTACHMENT5, GL_TEXTURE_2D, entitySpecularTextureId, 0);
        GlStateManager._glFramebufferTexture2D(36160, GL_COLOR_ATTACHMENT6, GL_TEXTURE_2D, entityMaterialIdTextureId, 0);

        GL30.glDrawBuffers(
            new int[] {
                GL_COLOR_ATTACHMENT0,
                GL_COLOR_ATTACHMENT1,
                GL_COLOR_ATTACHMENT2,
                GL_COLOR_ATTACHMENT3,
                GL_COLOR_ATTACHMENT4,
                GL_COLOR_ATTACHMENT5,
                GL_COLOR_ATTACHMENT6
            }
        );

        attached = true;

        // Force the aux colour masks to "writes enabled" so BLibGbufferUniforms' cache, which assumes that, starts
        // from a known state. Otherwise a mask left disabled before a re-attach (resize, pack toggle) would carry over
        // and silently drop patched-shader writes.
        for (int buf = 1; buf <= 6; buf++) {
            GL30.glColorMaski(buf, true, true, true, true);
        }
        BLibGbufferUniforms.resetColorMaskCache();

        BLib.LOGGER.debug("[BLib] MRT auxiliary attachments allocated: {}x{}", viewWidth, viewHeight);
    }

    /**
     * Attaches the six existing textures to the bound framebuffer at attachments 1-6, allocating nothing and leaving
     * them on the main target. Used by {@link BLibIrisAuxTarget} without a shader pack, so the classification pass can
     * draw into them through a framebuffer of its own.
     */
    static void attachExistingToBoundFramebuffer() {
        GlStateManager._glFramebufferTexture2D(36160, GL_COLOR_ATTACHMENT1, GL_TEXTURE_2D, entityMaskTextureId, 0);
        GlStateManager._glFramebufferTexture2D(36160, GL_COLOR_ATTACHMENT2, GL_TEXTURE_2D, entityLightmapTextureId, 0);
        GlStateManager._glFramebufferTexture2D(36160, GL_COLOR_ATTACHMENT3, GL_TEXTURE_2D, entityNormalTextureId, 0);
        GlStateManager._glFramebufferTexture2D(36160, GL_COLOR_ATTACHMENT4, GL_TEXTURE_2D, entityDrawDataTextureId, 0);
        GlStateManager._glFramebufferTexture2D(36160, GL_COLOR_ATTACHMENT5, GL_TEXTURE_2D, entitySpecularTextureId, 0);
        GlStateManager._glFramebufferTexture2D(36160, GL_COLOR_ATTACHMENT6, GL_TEXTURE_2D, entityMaterialIdTextureId, 0);
    }

    /**
     * Whether the level pass is in progress (from the start of LevelRenderer.renderLevel until the post pipeline has
     * consumed the mask).
     * <p>
     * Under Veil, aux draw buffers are mapped only inside this window: patched entity shaders drawing GUI items later
     * in the frame would otherwise write the mask, and Veil's post timing turns those writes into visible ghosts.
     * Outside Veil the mapping stays on all frame; restricting it everywhere caused stale-mask trails on Fabric.
     */
    private static boolean levelPassActive;

    public static void setLevelPassActive(boolean active) {
        levelPassActive = active;

        // Only under Veil; on every other install the draw-buffer mapping must stay on all frame.
        if (!attached || !attachedToMainTarget || !BLibIrisCompat.isVeilLoaded()) {
            return;
        }

        var previousDrawFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);

        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, attachedFrameBufferId);

        if (active) {
            mapAuxDrawBuffers();
        } else {
            GL30.glDrawBuffers(new int[] { GL_COLOR_ATTACHMENT0 });
        }

        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDrawFramebuffer);
    }

    /**
     * Restores the bound framebuffer's draw-buffer list to {@code [0..6]} so entity draws populate the auxiliary
     * attachments. Anything that changes MainTarget's {@code glDrawBuffers} (a blit that writes only attachment 0, say)
     * must call this afterwards, or later frames silently drop writes to attachments 1-6.
     */
    public static void restoreDrawBuffers() {
        // This maps draw buffers 0-6 onto whatever framebuffer is bound. Called after each MainTarget clear
        // (MixinRenderTarget_MRT), by the post-effect pipeline and by the terrain mask fixup. When the attachments live
        // on the private Iris framebuffer the main target has one attachment, so
        // mapping seven onto it would be undefined writes. Outside the level pass under Veil, the mapping stays off
        // (see levelPassActive).
        if (!attached || !attachedToMainTarget || (!levelPassActive && BLibIrisCompat.isVeilLoaded())) {
            return;
        }

        mapAuxDrawBuffers();
    }

    /** The raw 0-6 mapping, used by the level-pass window and unconditionally by the clear, which must map to wipe. */
    private static void mapAuxDrawBuffers() {
        GL30.glDrawBuffers(
            new int[] {
                GL_COLOR_ATTACHMENT0,
                GL_COLOR_ATTACHMENT1,
                GL_COLOR_ATTACHMENT2,
                GL_COLOR_ATTACHMENT3,
                GL_COLOR_ATTACHMENT4,
                GL_COLOR_ATTACHMENT5,
                GL_COLOR_ATTACHMENT6
            }
        );
    }

    /**
     * Clears the auxiliary attachments to 0, binding the MainTarget for itself first.
     * <p>
     * {@code glClearBufferfv} acts on the draw framebuffer, so this binds its own instead of trusting the caller; with
     * something else bound, ours would keep last frame's contents and show through as trails where no geometry is
     * drawn. The previous binding is restored.
     */
    public static void clearAuxiliaryAttachments() {
        if (!attached || attachedFrameBufferId == -1) {
            return;
        }

        // Under a shader pack attachedFrameBufferId is the private Iris framebuffer. This is called after MainTarget
        // clears and by the classification pass, and a clear arriving after the classification is drawn (Iris's later
        // passes) would wipe it. So skip it there; the classification pass clears for itself when it wants a clean
        // buffer.
        if (!attachedToMainTarget && !BLibIrisClassificationPass.isInsidePass()) {
            return;
        }

        // With no effect on, nothing reads these and their writes are masked (BLibGbufferUniforms.apply), so the six
        // full-screen clears are skipped. The first frame an effect is on clears them as usual.
        if (attachedToMainTarget && !BLibPostEffectPipeline.anyEffectActive()) {
            return;
        }

        var previousDrawFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);

        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, attachedFrameBufferId);

        // The clears address draw buffers by index, so map the aux attachments first, on the same framebuffer. Mapped
        // raw, not through the level-pass gate: the clear must always be able to wipe. The private shader-pack
        // framebuffer has no attachment 0, so there buffer 0 stays GL_NONE as BLibIrisAuxTarget set it: draw-buffer
        // state belongs to the framebuffer, and naming a missing attachment makes it incomplete on older drivers.
        if (attachedToMainTarget) {
            mapAuxDrawBuffers();
        } else {
            GL30.glDrawBuffers(
                new int[] {
                    GL11.GL_NONE,
                    GL_COLOR_ATTACHMENT1,
                    GL_COLOR_ATTACHMENT2,
                    GL_COLOR_ATTACHMENT3,
                    GL_COLOR_ATTACHMENT4,
                    GL_COLOR_ATTACHMENT5,
                    GL_COLOR_ATTACHMENT6
                }
            );
        }

        GL30.glClearBufferfv(GL30.GL_COLOR, 1, new float[] { 0.0F, 0.0F, 0.0F, 0.0F });
        GL30.glClearBufferfv(GL30.GL_COLOR, 2, new float[] { 0.0F, 0.0F, 0.0F, 0.0F });
        GL30.glClearBufferfv(GL30.GL_COLOR, 3, new float[] { 0.0F, 0.0F, 0.0F, 0.0F });
        GL30.glClearBufferfv(GL30.GL_COLOR, 4, new float[] { 0.0F, 0.0F, 0.0F, 0.0F });
        GL30.glClearBufferfv(GL30.GL_COLOR, 5, new float[] { 0.0F, 0.0F, 0.0F, 0.0F });
        GL30.glClearBufferfv(GL30.GL_COLOR, 6, new float[] { 0.0F, 0.0F, 0.0F, 0.0F });

        // Under Veil outside the level pass, drop the main target back to colour 0 only; see levelPassActive. Never on
        // the private framebuffer, which has no attachment 0.
        if (attachedToMainTarget && !levelPassActive && BLibIrisCompat.isVeilLoaded()) {
            GL30.glDrawBuffers(new int[] { GL_COLOR_ATTACHMENT0 });
        }

        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDrawFramebuffer);
    }

    /**
     * Attaches or detaches the aux attachments when the shader-pack state changes mid-session (otherwise they'd stay
     * under Iris and overexpose the image). Cheap when nothing changed; called once per level pass.
     */
    public static void reconcileForShaderPackState() {
        var packActive = BLibIrisCompat.isShaderPackActive();
        var wanted = !BLibPostEffectRegistry.ALL.isEmpty();

        // Nothing registered means nothing attached. Otherwise BLib alone would put six attachments on the main target
        // and forceAuxWritesOffForFrame would mask draw buffers 1-6 for a shader pack's own passes. This can't be
        // decided in MainTarget.createFrameBuffer, which runs before mods register anything, so it is re-asked here
        // each frame.
        if (!wanted) {
            if (attached) {
                detachFromMainTarget();
                BLibIrisAuxTarget.INSTANCE.invalidate();
            }

            lastKnownShaderPackActive = packActive;

            return;
        }

        // Compare against the actual attachment state, not a remembered flag. A needless detach/reattach gives the
        // textures new GL ids under BLibTerrainMaskFixup's scratch framebuffer, which would then use deleted textures.
        var alreadyCorrect = packActive ? !attached : (attached && attachedToMainTarget);

        // Attached must mean attached to the main target that exists now: switching a pack off can rebuild the main
        // render target after this class re-attached, leaving the flags pointing at a framebuffer no longer drawn.
        if (alreadyCorrect && !packActive && !mainTargetStillMatches()) {
            BLib.LOGGER.info(
                "[BLib] Main render target changed under the auxiliary attachments (framebuffer {} {}x{}); re-attaching.",
                attachedFrameBufferId,
                width,
                height
            );
            BLibIrisAuxTarget.INSTANCE.invalidate();
            reattachToMainTarget();
            lastKnownShaderPackActive = packActive;

            return;
        }

        if (alreadyCorrect) {
            lastKnownShaderPackActive = packActive;

            return;
        }

        if (lastKnownShaderPackActive != null && lastKnownShaderPackActive == packActive && attached == packActive) {
            return;
        }

        lastKnownShaderPackActive = packActive;

        // A pack switching on or off swaps (and deletes and creates) the programs that draw entities, so every cached
        // uniform location is suspect. Look them up again; it costs one lookup per shader.
        BLibGbufferUniforms.clearProgramCaches();

        if (packActive) {
            detachFromMainTarget();
            BLibIrisAuxTarget.INSTANCE.invalidate();
        } else {
            BLibIrisAuxTarget.INSTANCE.invalidate();
            reattachToMainTarget();
        }
    }

    /**
     * Takes the auxiliary attachments back off the main target and restores a single-draw-buffer configuration.
     * <p>
     * {@link #destroy()} alone isn't enough: it releases the textures but the draw-buffer list would still name
     * attachments 1-6, and a draw buffer pointing at nothing means undefined writes. So the attachment points are
     * cleared and the draw-buffer list reset to attachment 0 before the textures go.
     */
    private static void detachFromMainTarget() {
        if (attachedFrameBufferId != -1) {
            RenderSystem.assertOnRenderThreadOrInit();

            var previousDrawFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
            var previousReadFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);

            // GL_FRAMEBUFFER, so the attachment edits below apply to the same object the draw-buffer call does.
            GL30.glBindFramebuffer(36160, attachedFrameBufferId);

            for (var attachment = 1; attachment <= 6; attachment++) {
                GlStateManager._glFramebufferTexture2D(36160, GL_COLOR_ATTACHMENT0 + attachment, GL_TEXTURE_2D, 0, 0);
            }

            GL30.glDrawBuffers(new int[] { GL_COLOR_ATTACHMENT0 });

            // Leave the masks open. A future re-attach starts from "writes enabled", which is what
            // BLibGbufferUniforms's cache assumes, and a disabled mask surviving a pack toggle would silently drop
            // every patched-shader write once the pack came off again.
            for (var buffer = 1; buffer <= 6; buffer++) {
                GL30.glColorMaski(buffer, true, true, true, true);
            }

            GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDrawFramebuffer);
            GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousReadFramebuffer);

            BLibGbufferUniforms.resetColorMaskCache();
        }

        destroy();

        BLib.LOGGER.info("[BLib] Shader pack enabled; auxiliary attachments detached from the main render target.");
    }

    /** {@return whether the attachments are on the current main target, at its current size} */
    private static boolean mainTargetStillMatches() {
        var mainTarget = Minecraft.getInstance().getMainRenderTarget();

        if (mainTarget == null || mainTarget.viewWidth <= 0 || mainTarget.viewHeight <= 0) {
            return true; // nothing to compare against yet - not a mismatch
        }

        return attachedFrameBufferId == mainTarget.frameBufferId
            && width == mainTarget.viewWidth
            && height == mainTarget.viewHeight;
    }

    /** The mirror of {@link #detachFromMainTarget()}, for a pack being switched back off mid-session. */
    private static void reattachToMainTarget() {
        var mainTarget = Minecraft.getInstance().getMainRenderTarget();

        if (mainTarget == null || mainTarget.viewWidth <= 0 || mainTarget.viewHeight <= 0) {
            return;
        }

        RenderSystem.assertOnRenderThreadOrInit();

        var previousDrawFramebuffer = GL11.glGetInteger(GL30.GL_DRAW_FRAMEBUFFER_BINDING);
        var previousReadFramebuffer = GL11.glGetInteger(GL30.GL_READ_FRAMEBUFFER_BINDING);

        GL30.glBindFramebuffer(36160, mainTarget.frameBufferId);

        attach(mainTarget.frameBufferId, mainTarget.viewWidth, mainTarget.viewHeight);

        GL30.glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, previousDrawFramebuffer);
        GL30.glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, previousReadFramebuffer);

        BLib.LOGGER.info(
            "[BLib] Shader pack disabled; auxiliary attachments restored to the main render target (framebuffer {} {}x{}).",
            attachedFrameBufferId,
            width,
            height
        );
    }

    public static void destroy() {
        attachedFrameBufferId = -1;

        if (entityMaskTextureId != -1) {
            TextureUtil.releaseTextureId(entityMaskTextureId);
            entityMaskTextureId = -1;
        }

        if (entityLightmapTextureId != -1) {
            TextureUtil.releaseTextureId(entityLightmapTextureId);
            entityLightmapTextureId = -1;
        }

        if (entityNormalTextureId != -1) {
            TextureUtil.releaseTextureId(entityNormalTextureId);
            entityNormalTextureId = -1;
        }

        if (entityDrawDataTextureId != -1) {
            TextureUtil.releaseTextureId(entityDrawDataTextureId);
            entityDrawDataTextureId = -1;
        }

        if (entitySpecularTextureId != -1) {
            TextureUtil.releaseTextureId(entitySpecularTextureId);
            entitySpecularTextureId = -1;
        }

        if (entityMaterialIdTextureId != -1) {
            TextureUtil.releaseTextureId(entityMaterialIdTextureId);
            entityMaterialIdTextureId = -1;
        }

        attached = false;
        attachedToMainTarget = false;
        width = 0;
        height = 0;
    }
}
