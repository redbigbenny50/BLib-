package com.blib.internal.client.posteffect;

import com.mojang.blaze3d.pipeline.RenderTarget;
import com.mojang.blaze3d.platform.GlStateManager;
import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferUploader;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.DeltaTracker;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.ShaderInstance;
import org.jetbrains.annotations.ApiStatus;
import org.lwjgl.BufferUtils;
import org.lwjgl.opengl.GL11;
import org.lwjgl.opengl.GL20;
import org.lwjgl.opengl.GL30;

import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import com.blib.api.client.shader.v1.BLibPostEffectInput;
import com.blib.api.client.shader.v1.BLibPostEffectUniform;
import com.blib.internal.mixin.posteffect.LightTextureAccessor;
import com.blib.mod.BLib;

/**
 * Per-frame runner. Walks {@link BLibPostEffectRegistry#ALL}, filters by active state, ping-pongs source/dest across
 * two {@link BLibPostEffectFramebuffers} targets while compositing, and blits the final result back to the MainTarget's
 * color attachment.
 * <p>
 * No-ops when no effects are active, or when a shader pack is active and the Iris classification framebuffer isn't
 * ready.
 */
@ApiStatus.Internal
public final class BLibPostEffectPipeline {

    /**
     * Debug probe ({@code -Dblib.postEffect.maskProbe=true}): logs the mask byte at screen centre and fog distances
     * about once a second. Valid values: 255 entity, 223 held item, 128 terrain, 64 particle, 16 celestial, 0 sky.
     */
    private static void blib$probeMaskAtCentre() {
        if (!Boolean.getBoolean("blib.postEffect.maskProbe")) {
            return;
        }

        var now = System.currentTimeMillis();

        if (now - blib$lastProbeAt < 1000L) {
            return;
        }

        blib$lastProbeAt = now;

        var maskTexture = BLibMainTargetMRT.entityMaskTextureId();

        if (maskTexture == 0) {
            return;
        }

        var target = Minecraft.getInstance().getMainRenderTarget();
        var previousFramebuffer = GL11.glGetInteger(GL30.GL_FRAMEBUFFER_BINDING);
        var scratch = GL30.glGenFramebuffers();

        try {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, scratch);
            GL30.glFramebufferTexture2D(
                GL30.GL_FRAMEBUFFER,
                GL30.GL_COLOR_ATTACHMENT0,
                GL11.GL_TEXTURE_2D,
                maskTexture,
                0
            );

            if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                return;
            }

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

            var category = pixel.get(0) & 0xFF;
            // The mask's G channel is the background-entity lane flag; with the material id it shows what each vision
            // mode will decide about the mob under the crosshair.
            var backgroundFlag = pixel.get(1) & 0xFF;
            var materialId = blib$readCentreRed(BLibMainTargetMRT.entityMaterialIdTextureId(), target);

            BLib.LOGGER.info(
                "[BLib][maskProbe] category={} ({}) backgroundFlag={} materialId={} attachedToMain={} packActive={} depthCapturesSinceLastTick={} fogStart={} fogEnd={}",
                category,
                blib$describeCategory(category),
                backgroundFlag,
                materialId,
                BLibMainTargetMRT.isAttachedToMainTarget(),
                BLibIrisCompat.isShaderPackActive(),
                BLibDepthSnapshot.consumeCaptureCount(),
                RenderSystem.getShaderFogStart(),
                RenderSystem.getShaderFogEnd()
            );
        } finally {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, previousFramebuffer);
            GL30.glDeleteFramebuffers(scratch);
        }
    }

    /** Diagnostic only (maskProbe): the red byte at the screen centre of an attachment texture, or -1. */
    private static int blib$readCentreRed(int textureId, com.mojang.blaze3d.pipeline.RenderTarget target) {
        if (textureId <= 0) {
            return -1;
        }

        var scratch = GL30.glGenFramebuffers();

        try {
            GL30.glBindFramebuffer(GL30.GL_FRAMEBUFFER, scratch);
            GL30.glFramebufferTexture2D(GL30.GL_FRAMEBUFFER, GL30.GL_COLOR_ATTACHMENT0, GL11.GL_TEXTURE_2D, textureId, 0);

            if (GL30.glCheckFramebufferStatus(GL30.GL_FRAMEBUFFER) != GL30.GL_FRAMEBUFFER_COMPLETE) {
                return -1;
            }

            var pixel = BufferUtils.createByteBuffer(4);
            GL11.glReadPixels(target.width / 2, target.height / 2, 1, 1, GL11.GL_RGBA, GL11.GL_UNSIGNED_BYTE, pixel);
            return pixel.get(0) & 0xFF;
        } finally {
            GL30.glDeleteFramebuffers(scratch);
        }
    }

    private static String blib$describeCategory(int category) {
        return switch (category) {
            case 255 -> "entity";
            case 223 -> "held item";
            case 128 -> "terrain";
            case 64 -> "particle";
            case 16 -> "celestial";
            case 0 -> "sky";
            default -> "NOT A VALID CATEGORY";
        };
    }

    private static long blib$lastProbeAt;

    private static final Set<String> WARNED_ARRAY_UNIFORMS = new HashSet<>();

    private BLibPostEffectPipeline() {
        throw new UnsupportedOperationException();
    }

    /**
     * {@return whether any registered post effect is showing} The gate for per-frame work that only feeds an effect
     * (the depth copy, the Sodium mask fixup, the held-item flag flushes): without it every BLib install paid for them
     * every frame, with no effect on screen or none registered at all. The Iris classification pass counts as showing.
     */
    public static boolean anyEffectActive() {
        if (BLibIrisClassificationPass.isInsidePass()) {
            return true;
        }

        // Indexed: this runs at every shader bind, so no iterator per call.
        var registry = BLibPostEffectRegistry.ALL;

        for (var i = 0; i < registry.size(); i++) {
            if (registry.get(i).isActive()) {
                return true;
            }
        }

        return false;
    }

    /** This frame's active effects, reused every frame so picking them allocates nothing. Render thread only. */
    private static final java.util.ArrayList<BLibPostEffectImpl> ACTIVE = new java.util.ArrayList<>();

    private static final Comparator<BLibPostEffectImpl> BY_PRIORITY = Comparator.comparingInt(e -> e.spec().priority());

    /** Upload scratch for an array uniform whose supplier hands back more than the shader holds; grown when needed. */
    private static java.nio.FloatBuffer arrayScratch = BufferUtils.createFloatBuffer(256);

    private static final float[] ZERO_VEC4 = new float[4];

    public static void run(DeltaTracker deltaTracker) {
        // Whatever happens below, the level-pass aux-write window closes here: the rest of the frame is UI rendering
        // and its aux outputs must be discarded. See BLibMainTargetMRT.setLevelPassActive.
        try {
            com.blib.internal.client.posteffect.BLibMainTargetMRT.setLevelPassActive(false);
        } catch (Throwable ignored) {}

        // Under a shader pack, BLibIrisClassificationPass draws the classification into a private framebuffer and
        // BLibMainTargetMRT's accessors return those textures, so the samplers below work unchanged. Stand down only
        // when a pack is active and that framebuffer isn't ready.
        if (BLibIrisCompat.isShaderPackActive() && !BLibIrisAuxTarget.INSTANCE.isReady()) {
            return;
        }

        var registry = BLibPostEffectRegistry.ALL;

        if (registry.isEmpty()) {
            return;
        }

        var active = ACTIVE;
        active.clear();

        for (var i = 0; i < registry.size(); i++) {
            var effect = registry.get(i);

            if (effect.isActive() && effect.shaderInstance() != null) {
                active.add(effect);
            }
        }

        // A short list: the sort does not allocate.
        active.sort(BY_PRIORITY);

        if (active.isEmpty()) {
            return;
        }

        var mc = Minecraft.getInstance();
        var mainTarget = mc.getMainRenderTarget();

        if (mainTarget == null) {
            return;
        }

        // Bind the MainTarget explicitly: other mods (Polytone, for one) run their own post-processing from the same
        // GameRenderer.render hook in arbitrary order, so it may not be bound now.
        mainTarget.bindWrite(false);

        // Repair the terrain mask immediately before it is consumed. See BLibTerrainMaskFixup.
        BLibTerrainMaskFixup.runLateRepair();

        var fbs = BLibPostEffectFramebuffers.INSTANCE;
        fbs.ensureSize(mainTarget.width, mainTarget.height);

        var targetA = fbs.targetA();
        var targetB = fbs.targetB();

        if (targetA == null || targetB == null) {
            return;
        }

        // Set the GL state the passes need. Relies on RenderSystem state being consistent on the way in.
        GlStateManager._disableDepthTest();
        GlStateManager._depthMask(false);
        GlStateManager._disableBlend();
        GlStateManager._colorMask(true, true, true, true);

        // Stage 0: copy MainTarget color -> targetA via an FBO blit.
        blitColor(mainTarget, targetA);

        var source = targetA;
        var dest = targetB;

        for (var i = 0; i < active.size(); i++) {
            applyEffect(active.get(i), source, dest, mainTarget, deltaTracker);
            var swap = source;
            source = dest;
            dest = swap;
        }

        // Final stage: copy whatever ended up in `source` back to MainTarget color.
        blitColor(source, mainTarget);

        // Rebind the main framebuffer for the GUI and restore its full draw-buffer list: blitColor left only buffer 0
        // enabled, which would silently drop writes to the aux attachments in later frames.
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, mainTarget.frameBufferId);
        BLibMainTargetMRT.restoreDrawBuffers();
        RenderSystem.viewport(0, 0, mainTarget.width, mainTarget.height);

        GlStateManager._depthMask(true);
        GlStateManager._enableDepthTest();
    }

    private static void applyEffect(
        BLibPostEffectImpl effect,
        RenderTarget source,
        RenderTarget dest,
        RenderTarget mainTarget,
        DeltaTracker deltaTracker
    ) {
        var shader = effect.shaderInstance();

        if (shader == null) {
            return;
        }

        dest.bindWrite(true);

        var inputs = effect.spec().inputs();

        if (inputs.contains(BLibPostEffectInput.COLOR_TEXTURE)) {
            shader.setSampler("DiffuseSampler", source.getColorTextureId());
        }

        if (inputs.contains(BLibPostEffectInput.DEPTH_TEXTURE)) {
            // The snapshot, not the live attachment: vanilla clears depth for the item in hand before post-processing,
            // so the live one holds only the held item (with or without a shader pack). Falls back to the live
            // attachment if no capture has happened. See BLibDepthSnapshot.
            shader.setSampler("depthtex0", BLibDepthSnapshot.textureId());
        }

        if (inputs.contains(BLibPostEffectInput.DISTANT_HORIZONS_DEPTH)) {
            var dhDepth = com.blib.api.client.shader.v1.BLibDistantHorizonsDepth.textureId();

            if (dhDepth > 0) {
                shader.setSampler("dhDepthTex", dhDepth);
            }
        }

        if (inputs.contains(BLibPostEffectInput.LIGHTMAP_TEXTURE)) {
            var lightmap = mc().gameRenderer.lightTexture();
            var loc = ((LightTextureAccessor) lightmap).blib$getLightTextureLocation();
            var tex = mc().getTextureManager().getTexture(loc);

            if (tex != null) {
                shader.setSampler("lightmap", tex.getId());
            }
        }

        if (inputs.contains(BLibPostEffectInput.ENTITY_MASK) && BLibMainTargetMRT.isAttached()) {
            shader.setSampler("entityMask", BLibMainTargetMRT.entityMaskTextureId());

            blib$probeMaskAtCentre();
        }

        if (inputs.contains(BLibPostEffectInput.ENTITY_LIGHTMAP) && BLibMainTargetMRT.isAttached()) {
            shader.setSampler("entityLightmap", BLibMainTargetMRT.entityLightmapTextureId());
        }

        if (inputs.contains(BLibPostEffectInput.ENTITY_NORMAL) && BLibMainTargetMRT.isAttached()) {
            shader.setSampler("entityNormal", BLibMainTargetMRT.entityNormalTextureId());
        }

        if (inputs.contains(BLibPostEffectInput.ENTITY_DRAW_DATA) && BLibMainTargetMRT.isAttached()) {
            shader.setSampler("entityDrawData", BLibMainTargetMRT.entityDrawDataTextureId());
        }

        if (inputs.contains(BLibPostEffectInput.ENTITY_SPECULAR) && BLibMainTargetMRT.isAttached()) {
            shader.setSampler("entitySpecular", BLibMainTargetMRT.entitySpecularTextureId());
        }

        if (inputs.contains(BLibPostEffectInput.ENTITY_MATERIAL_ID) && BLibMainTargetMRT.isAttached()) {
            shader.setSampler("entityMaterialId", BLibMainTargetMRT.entityMaterialIdTextureId());
        }

        BLibPostEffectStdUniforms.apply(shader, deltaTracker, dest.width, dest.height);
        applyEffectUniforms(shader, effect.spec().uniforms());

        shader.apply();

        // Array uniforms go after apply(): they are pushed straight to the program, which apply() is what binds.
        applyArrayUniforms(shader, effect.spec().uniforms());

        drawFullscreenQuad();

        shader.clear();
    }

    private static void applyEffectUniforms(ShaderInstance shader, List<BLibPostEffectUniform> uniforms) {
        for (var u : uniforms) {
            if (u instanceof BLibPostEffectUniform.Float4Array) {
                continue;
            }

            var slot = shader.getUniform(u.name());

            if (slot == null) {
                continue;
            }

            switch (u) {
                case BLibPostEffectUniform.Float4Array ignored -> { /* pushed in applyArrayUniforms, after apply() */ }
                case BLibPostEffectUniform.Float1 f -> slot.set(f.value().getAsFloat());
                case BLibPostEffectUniform.Float2 f -> {
                    var v = f.value().get();
                    slot.set(v.x, v.y);
                }
                case BLibPostEffectUniform.Float3 f -> {
                    var v = f.value().get();
                    slot.set(v.x, v.y, v.z);
                }
                case BLibPostEffectUniform.Float4 f -> {
                    var v = f.value().get();
                    slot.set(v.x, v.y, v.z, v.w);
                }
                case BLibPostEffectUniform.Int1 i -> slot.set(i.value().getAsInt());
                case BLibPostEffectUniform.Matrix4 m -> slot.set(m.value().get());
                case BLibPostEffectUniform.Texture t -> {
                    var loc = t.value().get();
                    var tex = Minecraft.getInstance().getTextureManager().getTexture(loc);
                    if (tex != null) {
                        shader.setSampler(t.name(), tex.getId());
                    }
                }
            }
        }
    }

    /**
     * Pushes {@link BLibPostEffectUniform.Float4Array} values directly to the bound program. Vanilla's
     * {@code ShaderInstance} has no array uniform support - {@code getUniform} returns null for one - so the location
     * is resolved by name against the program id and uploaded with {@code glUniform4fv}. A location of -1 means the
     * shader does not declare it (or the linker dropped it as unused), which is not an error.
     */
    private static void applyArrayUniforms(ShaderInstance shader, List<BLibPostEffectUniform> uniforms) {
        for (var u : uniforms) {
            if (!(u instanceof BLibPostEffectUniform.Float4Array array)) {
                continue;
            }

            var location = resolveArrayLocation(shader.getId(), array.name());

            if (location == -1) {
                continue;
            }

            var values = array.value().get();

            if (values == null || values.length < 4) {
                GL20.glUniform4fv(location, ZERO_VEC4);

                continue;
            }

            var count = Math.min(values.length / 4, array.maxCount());

            // The usual case is an exact fit, sent as is. Otherwise only the first count vec4s go, through a kept
            // buffer,
            // so nothing is allocated per frame.
            if (values.length == count * 4) {
                GL20.glUniform4fv(location, values);

                continue;
            }

            if (arrayScratch.capacity() < count * 4) {
                arrayScratch = BufferUtils.createFloatBuffer(count * 4);
            }

            arrayScratch.clear();
            arrayScratch.put(values, 0, count * 4);
            arrayScratch.flip();
            GL20.glUniform4fv(location, arrayScratch);
        }
    }

    /**
     * Resolves an array uniform's location, trying the bare name first and then {@code name[0]}.
     * <p>
     * The GL spec allows the bare name, but some drivers (often AMD) only resolve the subscripted form. A miss is
     * logged once per name, since an unresolved array uniform otherwise just silently does nothing.
     */
    private static int resolveArrayLocation(int programId, String name) {
        var location = GL20.glGetUniformLocation(programId, name);

        if (location != -1) {
            return location;
        }

        location = GL20.glGetUniformLocation(programId, name + "[0]");

        if (location == -1 && WARNED_ARRAY_UNIFORMS.add(name)) {
            BLib.LOGGER.warn(
                "[BLib] Post-effect array uniform '{}' resolved to no location (tried '{}' and '{}[0]')."
                    + " The shader either does not declare it or the linker dropped it as unused.",
                name,
                name,
                name
            );
        }

        return location;
    }

    private static void drawFullscreenQuad() {
        var bb = RenderSystem.renderThreadTesselator().begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.BLIT_SCREEN);
        bb.addVertex(0.0F, 0.0F, 0.0F);
        bb.addVertex(1.0F, 0.0F, 0.0F);
        bb.addVertex(1.0F, 1.0F, 0.0F);
        bb.addVertex(0.0F, 1.0F, 0.0F);
        BufferUploader.draw(bb.buildOrThrow());
    }

    private static void blitColor(RenderTarget src, RenderTarget dst) {
        GlStateManager._glBindFramebuffer(GL30.GL_READ_FRAMEBUFFER, src.frameBufferId);
        GlStateManager._glBindFramebuffer(GL30.GL_DRAW_FRAMEBUFFER, dst.frameBufferId);
        GL30.glReadBuffer(GL30.GL_COLOR_ATTACHMENT0);
        GL30.glDrawBuffers(GL30.GL_COLOR_ATTACHMENT0);
        GL30.glBlitFramebuffer(
            0,
            0,
            src.width,
            src.height,
            0,
            0,
            dst.width,
            dst.height,
            GL11.GL_COLOR_BUFFER_BIT,
            GL11.GL_NEAREST
        );
        GlStateManager._glBindFramebuffer(GL30.GL_FRAMEBUFFER, 0);
    }

    private static Minecraft mc() {
        return Minecraft.getInstance();
    }
}
