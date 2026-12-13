package com.blib.internal.client.posteffect;

import net.minecraft.client.Minecraft;
import org.jetbrains.annotations.ApiStatus;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;
import org.lwjgl.opengl.GL40;
import org.lwjgl.opengl.GL41;

import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ConcurrentMap;

import com.blib.api.BLibAPI;
import com.blib.api.common.mod.v1.model.loader.ModLoaderType;
import com.blib.mod.BLib;

/**
 * Runs after every {@code ShaderInstance.apply()}: sets the patcher's {@code BlibHeldItem} and background-lane
 * uniforms, and toggles {@code glColorMaski} on aux attachments 1-6 so unpatched overlays (shadows, outlines, glints)
 * can't overwrite the classification beneath them. Uniform locations are cached per program ID.
 */
@ApiStatus.Internal
public final class BLibGbufferUniforms {

    private static final int UNCACHED = Integer.MIN_VALUE;

    private static final ConcurrentMap<Integer, Integer> HELD_ITEM_LOC_CACHE = new ConcurrentHashMap<>();

    private static final ConcurrentMap<Integer, Integer> BACKGROUND_ENTITY_LOC_CACHE = new ConcurrentHashMap<>();

    private static final ConcurrentMap<Integer, Integer> BACKGROUND_ENTITY2_LOC_CACHE = new ConcurrentHashMap<>();

    private static final ConcurrentMap<Integer, Integer> MATERIAL_ID_LOC_CACHE = new ConcurrentHashMap<>();

    /**
     * Tracks the last colorMask state we applied so we don't issue six glColorMaski calls per shader-bind when the
     * state is unchanged. State transitions are clustered (e.g. all terrain draws are patched, then a run of unpatched
     * line draws), so this collapses long runs into a single set.
     */
    private static boolean lastAuxWritesEnabled = true;

    /**
     * False when the real colour mask matches neither cached state (after the translucent pass masks buffers 2-6 but
     * leaves 1 on), so the next bind must re-issue all six masks whatever it wants.
     */
    private static boolean auxMaskKnown = true;

    private BLibGbufferUniforms() {
        throw new UnsupportedOperationException();
    }

    public static void apply(int programId, String shaderName) {
        // Skip under a shader pack, except inside BLib's classification pass, which is where these uniforms and the aux
        // colour mask are wanted.
        if (BLibIrisCompat.isShaderPackActive() && !BLibIrisClassificationPass.isInsidePass()) {
            return;
        }

        // Nothing reads the aux attachments while no effect is on (a predator mask off), so writes to them are masked
        // once and every shader bind skips the blend, mask and uniform calls until an effect turns on.
        if (!BLibPostEffectPipeline.anyEffectActive()) {
            if (lastAuxWritesEnabled || !auxMaskKnown) {
                forceAuxWritesOffForFrame();
            }

            return;
        }

        toggleAuxColorMask(shaderName);
        applyHeldItemUniform(programId);
        applyBackgroundEntityUniform(programId, shaderName);
        applyBackgroundEntity2Uniform(programId, shaderName);
        applyMaterialIdUniform(programId);

        probeApply(programId, shaderName);
    }

    // Uniforms are written by program id (glProgramUniform, GL 4.1), not into whatever is bound: vanilla's
    // ShaderInstance.apply skips rebinding when it believes its program is already bound, and toggling a shader pack
    // binds and deletes programs behind that cache.

    private static final boolean PROBE = Boolean.getBoolean("blib.postEffect.maskProbe");

    private static long lastProbeApplyAt;

    /** Diagnostic only (maskProbe): what one entity-shader apply actually wrote, once a second. */
    private static void probeApply(int programId, String shaderName) {
        if (!PROBE || !"rendertype_entity_cutout_no_cull".equals(shaderName) && !"rendertype_entity_cutout".equals(shaderName)) {
            return;
        }

        var now = System.currentTimeMillis();

        if (now - lastProbeApplyAt < 1000L) {
            return;
        }

        lastProbeApplyAt = now;

        BLib.LOGGER.info(
            "[BLib][maskProbe] apply shader={} program={} boundProgram={} bgLoc={} matLoc={} laneA={} laneB={} material={}",
            shaderName,
            programId,
            GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM),
            BACKGROUND_ENTITY_LOC_CACHE.get(programId),
            MATERIAL_ID_LOC_CACHE.get(programId),
            isBackgroundEntity(),
            BLibBackgroundEntityRenderState.isActiveB(),
            BLibMaterialIdRenderState.current()
        );
    }

    /**
     * Resets the cached colorMask state, so the next shader bind re-issues the colour mask. Call when the auxiliary
     * attachments are (re)attached.
     */
    public static void resetColorMaskCache() {
        lastAuxWritesEnabled = true;
        auxMaskKnown = false;
    }

    /**
     * Forgets every cached uniform location. Called whenever a shader is compiled.
     * <p>
     * The caches are keyed by GL program id, and a reload (F3+T, a shader-pack switch) deletes programs and hands the
     * freed ids to different shaders, so a stale entry would write to the wrong uniform. Lookups are cheap and compiles
     * are rare.
     */
    public static void clearProgramCaches() {
        HELD_ITEM_LOC_CACHE.clear();
        BACKGROUND_ENTITY_LOC_CACHE.clear();
        BACKGROUND_ENTITY2_LOC_CACHE.clear();
        MATERIAL_ID_LOC_CACHE.clear();
        resetColorMaskCache();
    }

    /**
     * Forces the auxiliary colour mask off and syncs the cache to match, at the start of every level pass.
     * <p>
     * {@code toggleAuxColorMask} skips the GL call when the requested state matches {@code lastAuxWritesEnabled}, but
     * other mods can change the real colour mask behind that cache. Off is the safe default: a foreign pass drawing
     * before the first patched shader of the frame then can't write undefined values into attachments 1-6. The first
     * patched draw turns writes back on. Six GL calls per frame.
     */
    public static void forceAuxWritesOffForFrame() {
        // isAttachedToMainTarget, not isAttached: glColorMaski is global per-draw-buffer state, not per framebuffer.
        // When the attachments live on the private Iris framebuffer, masking buffers 1-6 here would also mask the
        // pack's own gbuffer and composite passes.
        if (!BLibMainTargetMRT.isAttachedToMainTarget()) {
            return;
        }

        for (int buf = 1; buf <= 6; buf++) {
            GL30.glColorMaski(buf, false, false, false, false);
        }

        lastAuxWritesEnabled = false;
        auxMaskKnown = true;
    }

    /**
     * Turns blending off for the aux attachments only, so additive sky draws replace the classification byte instead of
     * mixing with it. Re-applied at every shader bind because a plain {@code glEnable(GL_BLEND)} undoes it.
     */
    public static void disableAuxBlending() {
        // Same reasoning as forceAuxWritesOffForFrame: glDisablei is global per-draw-buffer state, so don't issue it
        // for attachments that live on someone else's framebuffer. The classification pass is the exception while it
        // owns the bindings.
        if (!BLibMainTargetMRT.isAttachedToMainTarget() && !BLibIrisClassificationPass.isInsidePass()) {
            return;
        }

        // With no effect showing the aux writes are masked off, so their blend state doesn't matter. Skipping here
        // saves
        // six driver calls per blend enable; the first shader bind once an effect turns on re-asserts it (apply).
        if (!BLibPostEffectPipeline.anyEffectActive()) {
            return;
        }

        for (int buf = 1; buf <= 6; buf++) {
            GL30.glDisablei(GL30.GL_BLEND, buf);
        }
    }

    /**
     * Shaders whose category applies only during the sky stage: vanilla reuses {@code position_tex} and
     * {@code position_tex_color} for overlays drawn later (e.g. underwater). Outside the sky stage they are treated as
     * unpatched overlays with aux writes suppressed.
     */
    private static boolean isSkyStageOnlyShader(String shaderName) {
        return shaderName.equals("position_tex") || shaderName.equals("position_tex_color");
    }

    /**
     * Debug trace ({@code -Dblib.postEffect.maskWriterTrace=true}): logs the shader bound before each change of the
     * mask byte at screen centre. Stalls with {@code glReadPixels} per bind; look for the first value other than
     * 255/223/128/64/16/0.
     */
    private static final boolean MASK_WRITER_TRACE = Boolean.getBoolean("blib.postEffect.maskWriterTrace");

    private static void traceMaskWriter(String shaderName) {
        if (!MASK_WRITER_TRACE) {
            return;
        }

        var maskTexture = BLibMainTargetMRT.entityMaskTextureId();

        if (maskTexture == 0) {
            lastTracedShader = shaderName;

            return;
        }

        var target = Minecraft.getInstance().getMainRenderTarget();
        var previousFramebuffer = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        var scratch = GL30.glGenFramebuffers();
        var category = -1;

        try {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, scratch);
            GL30.glFramebufferTexture2D(
                GL30.GL_FRAMEBUFFER,
                GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D,
                maskTexture,
                0
            );

            if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) == GL30.GL_FRAMEBUFFER_COMPLETE) {
                var pixel = BufferUtils.createByteBuffer(4);

                GL11.glReadPixels(
                    target.width / 2,
                    target.height / 2,
                    1,
                    1,
                    GL11.GL_RGBA,
                    GL11.GL_UNSIGNED_BYTE,
                    pixel
                );

                category = pixel.get(0) & 0xFF;
            }
        } finally {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, previousFramebuffer);
            GL30.glDeleteFramebuffers(scratch);
        }

        if (category != -1 && category != lastTracedCategory) {
            var transition = lastTracedCategory + ">" + category + "@" + lastTracedShader;

            if (!transition.equals(lastLoggedTransition)) {
                lastLoggedTransition = transition;

                BLib.LOGGER.info(
                    "[BLib][maskWriterTrace] centre {} -> {}{} after={} nowBinding={}",
                    lastTracedCategory,
                    category,
                    isKnownCategory(category) ? "" : "  <<< NOT A VALID CATEGORY",
                    lastTracedShader,
                    shaderName
                );
            }

            lastTracedCategory = category;
        }

        lastTracedShader = shaderName;
    }

    private static boolean isKnownCategory(int category) {
        return category == 255 || category == 223 || category == 128 || category == 64 || category == 16
            || category == 0;
    }

    private static int lastTracedCategory = -1;

    private static String lastTracedShader = "<frame start>";

    private static String lastLoggedTransition = "";

    /**
     * Whether the translucent pass may use {@code GL_MAX} on the mask (see {@code applyTranslucentMaxBlend}).
     * {@code glBlendEquationi(1, GL_MAX)} crashes the driver at world join on some Fabric setups, so it defaults off on
     * Fabric; override with {@code -Dblib.translucentMaxBlend=true|false}.
     */
    private static final boolean TRANSLUCENT_MAX_BLEND_ENABLED = resolveTranslucentMaxBlendEnabled();

    private static boolean resolveTranslucentMaxBlendEnabled() {
        var override = System.getProperty("blib.translucentMaxBlend");

        if (override != null) {
            return Boolean.parseBoolean(override);
        }

        return BLibAPI.getModLoaderType() != ModLoaderType.FABRIC;
    }

    /**
     * Blends the mask with {@code GL_MAX} for translucent terrain, so the most foreground category wins (entity 255
     * &gt; held item 223 &gt; terrain 128 &gt; particle 64 &gt; celestial 16 &gt; sky 0): fish under water stay warm,
     * glass over sky reads as terrain. Attachment 1 only. Returns true when it took over the colour mask.
     */
    private static boolean applyTranslucentMaxBlend(String shaderName) {
        if (!isTranslucentTerrainShader(shaderName)) {
            return false;
        }

        GL30.glColorMaski(1, true, true, true, true);

        for (int buf = 2; buf <= 6; buf++) {
            GL30.glColorMaski(buf, false, false, false, false);
        }

        GL30.glEnablei(GL30.GL_BLEND, 1);

        // glBlendEquationi is GL 4.0, not GL30 (indexed enable and colour mask are 3.0). See
        // TRANSLUCENT_MAX_BLEND_ENABLED before touching this.
        if (TRANSLUCENT_MAX_BLEND_ENABLED) {
            setMaskBlendMax();
        }

        // Buffer 1 on and 2-6 off matches neither cached state, so the next ordinary shader must re-issue all six.
        auxMaskKnown = false;

        return true;
    }

    /** 1 = GL 4.0, 2 = the ARB_draw_buffers_blend extension, 0 = neither; -1 until first read. */
    private static int indexedBlendEquation = -1;

    /**
     * Sets {@code GL_MAX} on attachment 1 only. Minecraft needs just GL 3.2, and on a driver without the indexed call
     * it threw on the first water or glass draw, so the driver is asked first (the same way as setProgramInt). With
     * neither, the mask keeps the plain blend, as it does on Fabric by default.
     */
    private static void setMaskBlendMax() {
        if (indexedBlendEquation < 0) {
            var caps = org.lwjgl.opengl.GL.getCapabilities();
            indexedBlendEquation = caps.OpenGL40 ? 1 : caps.GL_ARB_draw_buffers_blend ? 2 : 0;
        }

        if (indexedBlendEquation == 1) {
            GL40.glBlendEquationi(1, GL30.GL_MAX);
        } else if (indexedBlendEquation == 2) {
            org.lwjgl.opengl.ARBDrawBuffersBlend.glBlendEquationiARB(1, GL30.GL_MAX);
        }
    }

    private static boolean isTranslucentTerrainShader(String shaderName) {
        return shaderName.equals("rendertype_translucent")
            || shaderName.equals("rendertype_translucent_moving_block");
    }

    private static void toggleAuxColorMask(String shaderName) {
        if (!BLibMainTargetMRT.isAttached()) {
            return;
        }

        traceMaskWriter(shaderName);

        // Re-asserted at every bind; see disableAuxBlending.
        disableAuxBlending();

        if (applyTranslucentMaxBlend(shaderName)) {
            return;
        }

        var patched = BLibEntityShaderPatcher.categoryFor(shaderName) != null;

        // Some vanilla shaders use one name for several jobs in a frame (void plane and sunrise gradient during the sky
        // stage, the underwater overlay later). As passthrough they zero the aux attachments, which is right for the
        // sky and wrong for the overlay, so outside the sky stage they are treated as unpatched. Only the timing can
        // tell the cases apart.
        if (patched && !BLibSkyStage.isDrawing() && isSkyStageOnlyShader(shaderName)) {
            patched = false;
        }

        // Vanilla draws rain and snow with the particle shader, which thermal reads as warm. Suppressed rather than
        // given a cold value so warm bodies behind the rain keep their classification. Scoped to the weather window so
        // real particles keep theirs.
        if (patched && BLibWeatherStage.isDrawing() && shaderName.equals("particle")) {
            patched = false;
        }

        if (auxMaskKnown && patched == lastAuxWritesEnabled) {
            return;
        }

        // Buffers 1-6 correspond to the six auxiliary color attachments of MainTarget. Setting all four
        // channel-mask bits at once gates whether fragment writes to those attachments take effect; attachment 0
        // is left untouched so the bound shader's color output always lands.
        for (int buf = 1; buf <= 6; buf++) {
            GL30.glColorMaski(buf, patched, patched, patched, patched);
        }

        lastAuxWritesEnabled = patched;
        auxMaskKnown = true;
    }

    /** Whether the driver has program-addressed uniforms (GL 4.1, or the extension on older GL). */
    private static Boolean programUniforms;

    /**
     * Writes an int uniform into a program by id. glProgramUniform is GL 4.1, and Minecraft only needs 3.2: on a driver
     * without it the call threw on the first entity or terrain draw. There the program is bound for the write and the
     * previous binding put back.
     */
    private static void setProgramInt(int programId, int location, int value) {
        if (programUniforms == null) {
            var caps = org.lwjgl.opengl.GL.getCapabilities();
            programUniforms = caps.OpenGL41 || caps.GL_ARB_separate_shader_objects;
        }

        if (programUniforms) {
            GL41.glProgramUniform1i(programId, location, value);
            return;
        }

        var previous = org.lwjgl.opengl.GL11.glGetInteger(GL20.GL_CURRENT_PROGRAM);

        if (previous != programId) {
            GL20.glUseProgram(programId);
        }

        GL20.glUniform1i(location, value);

        if (previous != programId) {
            GL20.glUseProgram(previous);
        }
    }

    private static void applyHeldItemUniform(int programId) {
        var loc = HELD_ITEM_LOC_CACHE.computeIfAbsent(
            programId,
            p -> GL20.glGetUniformLocation(p, "BlibHeldItem")
        );

        if (loc == -1) {
            return;
        }

        setProgramInt(programId, loc, BLibHeldItemRenderState.isActive() ? 1 : 0);
    }

    private static void applyBackgroundEntityUniform(int programId, String shaderName) {
        var loc = BACKGROUND_ENTITY_LOC_CACHE.computeIfAbsent(
            programId,
            p -> GL20.glGetUniformLocation(p, "BlibBackgroundEntity")
        );

        if (loc == -1) {
            return;
        }

        setProgramInt(programId, loc, isBackgroundEntity() ? 1 : 0);
    }

    /**
     * Block entities draw through entity render types, so they reuse background lane A (via
     * {@link BLibBlockEntityStage}) to read as world rather than entity. TODO: no opt-in yet for block entities that
     * should stay visible.
     */
    private static boolean isBackgroundEntity() {
        return BLibBackgroundEntityRenderState.isActiveA() || BLibBlockEntityStage.isDrawing();
    }

    /**
     * Pushes the per-draw material ID. Zero unless a consumer has set one around this draw, so shaders and consumers
     * that never touch it are unaffected.
     */
    private static void applyMaterialIdUniform(int programId) {
        var loc = MATERIAL_ID_LOC_CACHE.computeIfAbsent(
            programId,
            p -> GL20.glGetUniformLocation(p, "BlibMaterialId")
        );

        if (loc == -1) {
            return;
        }

        setProgramInt(programId, loc, BLibMaterialIdRenderState.current());
    }

    private static void applyBackgroundEntity2Uniform(int programId, String shaderName) {
        var loc = BACKGROUND_ENTITY2_LOC_CACHE.computeIfAbsent(
            programId,
            p -> GL20.glGetUniformLocation(p, "BlibBackgroundEntity2")
        );

        if (loc == -1) {
            return;
        }

        setProgramInt(programId, loc, BLibBackgroundEntityRenderState.isActiveB() ? 1 : 0);
    }
}
