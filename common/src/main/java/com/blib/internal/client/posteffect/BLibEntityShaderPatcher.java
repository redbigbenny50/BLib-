package com.blib.internal.client.posteffect;

import com.mojang.blaze3d.shaders.Program;
import org.jetbrains.annotations.ApiStatus;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import com.blib.mod.BLib;

/**
 * Patches vanilla entity, terrain and particle shader source to write extra MRT outputs (category mask, lightmap,
 * normal, thermal data, specular, material id) alongside the colour, so post effects need no re-render pass.
 * <p>
 * If the expected anchors aren't found, the source is returned unchanged with a warning. Applies even with a shader
 * pack on, since the Iris classification pass draws with these vanilla shaders; pack programs never match these names.
 */
@ApiStatus.Internal
public final class BLibEntityShaderPatcher {

    /** Per-fragment category written to the {@code entityMask} R8 attachment. */
    public enum Category {

        /** Living/inanimate entity, including held items and armor. Mask value {@code 1.0}. */
        ENTITY(1.0F),

        /** Terrain block render (solid/cutout/translucent/tripwire/moving block). Mask value {@code 0.5}. */
        TERRAIN(0.5F),

        /** Vanilla particle. Mask value {@code 0.25}. */
        PARTICLE(0.25F),

        /**
         * Sun and moon textures. Low enough to fall under the post shader's sky threshold but distinct from sky {@code
         * 0.0}; alpha blending makes edge pixels fade toward 0, giving the post shader a smooth celestial-alpha signal.
         */
        CELESTIAL(0.0625F),

        /**
         * Sky, cloud, lightning and end-portal shaders: write zero to every aux attachment. Unwritten outputs are
         * undefined and leak garbage on some drivers, which showed up as ring banding around the player and the
         * sun/moon.
         */
        PASSTHROUGH(0.0F);

        public final float maskValue;

        Category(float maskValue) {
            this.maskValue = maskValue;
        }
    }

    private static final Pattern OUT_FRAG_COLOR = Pattern.compile("(?m)^\\s*out\\s+vec4\\s+fragColor\\s*;\\s*$");

    private static final Pattern UV2_DECL = Pattern.compile("(?m)^\\s*in\\s+ivec2\\s+UV2\\s*;\\s*$");

    private static final Pattern SAMPLER2_DECL = Pattern.compile("(?m)^\\s*uniform\\s+sampler2D\\s+Sampler2\\s*;\\s*$");

    private static final Pattern NORMAL_DECL = Pattern.compile("(?m)^\\s*in\\s+vec3\\s+Normal\\s*;\\s*$");

    private static final Pattern LIGHT0_DECL = Pattern.compile("(?m)^\\s*uniform\\s+vec3\\s+Light0_Direction\\s*;\\s*$");

    private static final Pattern LIGHT1_DECL = Pattern.compile("(?m)^\\s*uniform\\s+vec3\\s+Light1_Direction\\s*;\\s*$");

    private static final Pattern ENTITY_SPECULAR_DECL = Pattern.compile(
        "(?m)^\\s*uniform\\s+sampler2D\\s+EntitySpecular\\s*;\\s*$"
    );

    private static final Pattern BLIB_MATERIAL_ID_DECL = Pattern.compile(
        "(?m)^\\s*uniform\\s+int\\s+BlibMaterialId\\s*;\\s*$"
    );

    private static final Pattern TEXCOORD0_DECL = Pattern.compile("(?m)^\\s*in\\s+vec2\\s+texCoord0\\s*;\\s*$");

    private static final Pattern SAMPLER0_DECL = Pattern.compile("(?m)^\\s*uniform\\s+sampler2D\\s+Sampler0\\s*;\\s*$");

    private static final Pattern MAIN_OPEN = Pattern.compile("void\\s+main\\s*\\(\\s*\\)\\s*\\{");

    private static final Pattern VERSION_DIRECTIVE = Pattern.compile("(?m)^\\s*#version\\s+\\d+\\s*$");

    private static final Set<String> LOGGED_NAMES = ConcurrentHashMap.newKeySet();

    private BLibEntityShaderPatcher() {
        throw new UnsupportedOperationException();
    }

    public static String transform(String shaderName, Program.Type type, String source) {
        // No shader-pack gate: the Iris classification pass draws mobs with these vanilla shaders while a pack runs,
        // and F3+T recompiles them with the pack on. Only vanilla shader names match categoryFor, so a pack's programs
        // are never touched.

        var category = categoryFor(shaderName);

        if (category == null) {
            return source;
        }

        if (LOGGED_NAMES.add(shaderName + ":" + type.getName())) {
            BLib.LOGGER.info("[BLib] Patching {} shader '{}' as {}", type.getName(), shaderName, category);
        }

        try {
            if (category == Category.PASSTHROUGH || category == Category.CELESTIAL) {
                // Vertex stage stays untouched - these fragments don't read any blib_* varyings, so adding matching
                // `out` declarations on the vertex side would be wasted work and would risk linker mismatches with
                // shaders that have unusual vertex-output layouts. Both categories use the same minimal-zero patch
                // shape; only the mask byte differs.
                return type == Program.Type.FRAGMENT ? patchFragmentMinimal(source, category) : source;
            }
            return switch (type) {
                case VERTEX -> patchVertex(source, category);
                case FRAGMENT -> patchFragment(source, category);
            };
        } catch (Exception e) {
            BLib.LOGGER.warn("[BLib] Failed to MRT-patch {} shader '{}': {}", type.getName(), shaderName, e.getMessage());
            return source;
        }
    }

    public static @Nullable Category categoryFor(String name) {
        if (name.startsWith("rendertype_entity_")) {
            // Shadow and glint blend over the entity, so patching them would corrupt its mask. Leave them unpatched;
            // BLibGbufferUniforms masks off their aux writes at draw time.
            if (
                name.equals("rendertype_entity_shadow")
                    || name.equals("rendertype_entity_glint")
                    || name.equals("rendertype_entity_glint_direct")
            ) {
                return null;
            }
            return Category.ENTITY;
        }

        if (name.startsWith("rendertype_armor_")) {
            // Armor glint is the same overlay-blending case as entity glint.
            if (name.contains("glint")) {
                return null;
            }
            return Category.ENTITY;
        }

        // rendertype_eyes is additive, so its forced alpha-1 mask write would add onto the body's mask. Leave it
        // unpatched; BLibGbufferUniforms#toggleAuxColorMask masks off its aux writes while the eye colour still draws.

        // Terrain render types - every chunk-mesh family. Excludes specialized water_mask/beacon_beam (they have
        // unusual attribute layouts and are rare enough that a missing thermal contribution is a non-issue).
        if (
            name.equals("rendertype_solid")
                || name.equals("rendertype_cutout")
                || name.equals("rendertype_cutout_mipped")
                || name.equals("rendertype_translucent")
                || name.equals("rendertype_tripwire")
                || name.equals("rendertype_translucent_moving_block")
        ) {
            return Category.TERRAIN;
        }

        if (name.equals("particle")) {
            return Category.PARTICLE;
        }

        // Sun and moon - both drawn with `position_tex` during {@code LevelRenderer.renderSky} (no other level-pass
        // use of `position_tex` writes to MainTarget at sky-rendering time). Tagged separately from generic
        // passthrough so the post shader can identify celestial-body fragments and recolor them via the heat
        // gradient (white-hot sun, yellow moon) while still letting the texture itself drive per-pixel detail.
        if (name.equals("position_tex")) {
            return Category.CELESTIAL;
        }

        // Passthrough: sky-stage shaders drawn before terrain/entities, patched to zero the aux attachments (unwritten
        // outputs leak driver garbage, seen as sky ring banding). Overlays drawn later with blending (lines, shadows,
        // glints, leash, crumbling) are left unpatched instead, and BLibGbufferUniforms masks off their aux writes so
        // the classification beneath survives.
        if (
            name.equals("position")
                || name.equals("position_color")
                || name.equals("position_tex_color")
                || name.equals("position_color_lightmap")
                || name.equals("position_color_tex_lightmap")
                || name.equals("rendertype_clouds")
                || name.equals("rendertype_lightning")
                || name.equals("rendertype_end_portal")
        ) {
            return Category.PASSTHROUGH;
        }

        return null;
    }

    private static String patchVertex(String source, Category category) {
        var canSampleLightmap = UV2_DECL.matcher(source).find() && SAMPLER2_DECL.matcher(source).find();
        var hasLightCoords = UV2_DECL.matcher(source).find();
        var hasNormal = NORMAL_DECL.matcher(source).find();
        var hasVanillaLights = LIGHT0_DECL.matcher(source).find() && LIGHT1_DECL.matcher(source).find();

        var lightmapWrite = canSampleLightmap
            ? "    blib_lightmap = texelFetch(Sampler2, UV2 / 16, 0);\n"
            : "    blib_lightmap = vec4(0.0);\n";

        var lightCoordWrite = hasLightCoords
            ? "    blib_lightCoord = clamp(vec2(UV2) / 240.0, 0.0, 1.0);\n"
            : "    blib_lightCoord = vec2(0.0);\n";

        var normalWrite = hasNormal
            ? "    blib_normal = Normal;\n"
            : "    blib_normal = vec3(0.0, 1.0, 0.0);\n";

        // Face light: vanilla Light0/Light1 (entities), else a synthetic key light against Normal (terrain),
        // else flat 1.0 (particles and shaders without a Normal).
        String faceLightWrite;
        if (hasNormal && hasVanillaLights) {
            faceLightWrite =
                "    float blib_l0 = max(0.0, dot(Light0_Direction, Normal));\n"
                    + "    float blib_l1 = max(0.0, dot(Light1_Direction, Normal));\n"
                    + "    blib_faceLight = min(1.0, (blib_l0 + blib_l1) * 0.6 + 0.4);\n";
        } else if (hasNormal) {
            // Synthetic light direction - close to the vanilla Light0_Direction default (top-front).
            faceLightWrite =
                "    vec3 blib_keyDir = normalize(vec3(0.4, 0.8, 0.5));\n"
                    + "    blib_faceLight = clamp(dot(normalize(Normal), blib_keyDir) * 0.5 + 0.5, 0.0, 1.0);\n";
        } else {
            faceLightWrite = "    blib_faceLight = 1.0;\n";
        }

        var categoryComment = "    // BLib MRT category: " + category.name() + "\n";

        var newDecls =
            "out vec4 blib_lightmap;\n"
                + "out vec3 blib_normal;\n"
                + "out vec2 blib_lightCoord;\n"
                + "out float blib_faceLight;\n";

        var withDecls = insertBeforeMain(source, newDecls);
        return insertAtMainStart(
            withDecls,
            categoryComment + lightmapWrite + lightCoordWrite + normalWrite + faceLightWrite
        );
    }

    private static String patchFragment(String source, Category category) {
        var matcher = OUT_FRAG_COLOR.matcher(source);

        if (!matcher.find()) {
            return source;
        }

        // R8 attachments are declared as vec4 with alpha forced to 1.0: with `out float` some drivers give alpha 0, and
        // SRC_ALPHA blending (entity_translucent: players, piglins) then zeros the mask write.
        var replacement =
            "in vec4 blib_lightmap;\n"
                + "in vec3 blib_normal;\n"
                + "in vec2 blib_lightCoord;\n"
                + "in float blib_faceLight;\n"
                + "uniform int BlibHeldItem;\n"
                + "uniform int BlibBackgroundEntity;\n"
                + "uniform int BlibBackgroundEntity2;\n"
                + "uniform int BlibMaterialId;\n"
                + "layout(location = 0) out vec4 fragColor;\n"
                + "layout(location = 1) out vec4 blib_entityMask;\n"
                + "layout(location = 2) out vec4 blib_entityLightmap;\n"
                + "layout(location = 3) out vec4 blib_entityNormal;\n"
                + "layout(location = 4) out vec4 blib_entityDrawData;\n"
                + "layout(location = 5) out vec4 blib_entitySpecular;\n"
                + "layout(location = 6) out vec4 blib_entityMaterialId;\n";

        var withOuts = matcher.replaceFirst(Matcher.quoteReplacement(replacement));

        // GLSL 150 doesn't include `layout(location = N)` on outs without an extension; backport via the ARB.
        var withExt = insertAfterVersion(withOuts, "#extension GL_ARB_explicit_attrib_location : require\n");

        // Read detail and a warm-colour heuristic from raw Sampler0, which is untinted (`color` is already lightmap-
        // and biome-tinted). detail -> entityDrawData.r, warmth -> entitySpecular.a (LabPBR emission slot).
        var canSampleBaseColor = SAMPLER0_DECL.matcher(source).find()
            && TEXCOORD0_DECL.matcher(source).find();
        var baseColorWrite = canSampleBaseColor
            ? "    vec3 blib_baseRGB = texture(Sampler0, texCoord0).rgb;\n"
                + "    float blib_detail = clamp(blib_baseRGB.r, 0.0, 1.0);\n"
                + "    float blib_redDom = max(blib_baseRGB.r - max(blib_baseRGB.g, blib_baseRGB.b) * 0.6, 0.0);\n"
                + "    float blib_warmAx = max(blib_baseRGB.r * 0.7 + blib_baseRGB.g * 0.3 - blib_baseRGB.b, 0.0);\n"
                + "    float blib_warmHeur = clamp(blib_redDom * 1.6 + blib_warmAx * 0.6, 0.0, 1.0);\n"
            : "    float blib_detail = clamp(color.r, 0.0, 1.0);\n"
                + "    float blib_warmHeur = 0.0;\n";

        // Vanilla has no EntitySpecular sampler, so specular.a falls back to the warm heuristic (the post shader gates
        // it by high block light). A mod that declares EntitySpecular gets real LabPBR data.
        var canSampleSpecular = ENTITY_SPECULAR_DECL.matcher(source).find()
            && TEXCOORD0_DECL.matcher(source).find();
        var specularWrite = canSampleSpecular
            ? "    blib_entitySpecular = texture(EntitySpecular, texCoord0);\n"
            : "    blib_entitySpecular = vec4(0.0, 0.0, 0.0, blib_warmHeur);\n";

        // Material ID (JCL ipbr_id equivalent). The uniform is injected for every patched entity shader, so the write
        // is unconditional; it reads 0 unless a consumer sets it per draw (BLibPostEffectFramework.pushMaterialId).
        var materialIdWrite = "    blib_entityMaterialId = vec4(float(BlibMaterialId & 0xFF) / 255.0, 0.0, 0.0, 1.0);\n";

        var maskLiteral = String.format(Locale.ROOT, "%.4f", category.maskValue);

        // entityDrawData: R = untinted texel red, G = block light (UV2.x / 240), B = sky light (UV2.y / 240), A = face
        // light. BlibHeldItem forces mask 0.875 (post shader passes held items through). The two background lanes pack
        // into entityMask.g as 0.25 * laneA + 0.5 * laneB. length() > 0.0 guards a collapsed normal.
        var writes =
            "    float blib_maskValue = (BlibHeldItem != 0) ? 0.875 : " + maskLiteral + ";\n"
                + "    float blib_bgLaneA = (BlibBackgroundEntity != 0) ? 1.0 : 0.0;\n"
                + "    float blib_bgLaneB = (BlibBackgroundEntity2 != 0) ? 1.0 : 0.0;\n"
                + "    float blib_backgroundFlag = blib_bgLaneA * 0.25 + blib_bgLaneB * 0.5;\n"
                + "    blib_entityMask = vec4(blib_maskValue, blib_backgroundFlag, 0.0, 1.0);\n"
                + "    blib_entityLightmap = blib_lightmap;\n"
                + "    vec3 blib_n = blib_normal;\n"
                + "    blib_n = length(blib_n) > 0.0 ? normalize(blib_n) : vec3(0.0, 1.0, 0.0);\n"
                + "    blib_entityNormal = vec4(blib_n * 0.5 + 0.5, 1.0);\n"
                + baseColorWrite
                + "    blib_entityDrawData = vec4(blib_detail, blib_lightCoord.x, blib_lightCoord.y, clamp(blib_faceLight, 0.0, 1.0));\n"
                + specularWrite
                + materialIdWrite;

        return insertBeforeFinalCloseBrace(withExt, writes);
    }

    /**
     * Minimal patch for sky-stage shaders: adds the six aux outputs and writes the category to the mask and zero to the
     * rest at the end of {@code main()}, so undefined outputs can't leak driver garbage. Discarded fragments write
     * nothing and keep the cleared zero, which is the same result.
     */
    private static String patchFragmentMinimal(String source, Category category) {
        var matcher = OUT_FRAG_COLOR.matcher(source);

        if (!matcher.find()) {
            return source;
        }

        var replacement =
            "layout(location = 0) out vec4 fragColor;\n"
                + "layout(location = 1) out vec4 blib_entityMask;\n"
                + "layout(location = 2) out vec4 blib_entityLightmap;\n"
                + "layout(location = 3) out vec4 blib_entityNormal;\n"
                + "layout(location = 4) out vec4 blib_entityDrawData;\n"
                + "layout(location = 5) out vec4 blib_entitySpecular;\n"
                + "layout(location = 6) out vec4 blib_entityMaterialId;\n";

        var withOuts = matcher.replaceFirst(Matcher.quoteReplacement(replacement));
        var withExt = insertAfterVersion(withOuts, "#extension GL_ARB_explicit_attrib_location : require\n");

        var maskLiteral = String.format(Locale.ROOT, "%.4f", category.maskValue);

        // Sun/moon are additive, so the colour buffer holds sky colour where the texture is black. Capture the raw
        // texture luma into entityDrawData.r so the post shader can tell dark sun corners from sky and avoid a hard
        // quad edge.
        boolean isCelestial = category == Category.CELESTIAL;
        var canSampleBaseColor = isCelestial
            && SAMPLER0_DECL.matcher(source).find()
            && TEXCOORD0_DECL.matcher(source).find();
        String thermalDataWrite;

        if (canSampleBaseColor) {
            thermalDataWrite =
                "    vec3 blib_celestRGB = texture(Sampler0, texCoord0).rgb;\n"
                    + "    float blib_celestLuma = dot(blib_celestRGB, vec3(0.299, 0.587, 0.114));\n"
                    + "    blib_entityDrawData = vec4(clamp(blib_celestLuma, 0.0, 1.0), 0.0, 0.0, 1.0);\n";
        } else {
            thermalDataWrite = "    blib_entityDrawData = vec4(0.0, 0.0, 0.0, 1.0);\n";
        }

        var writes =
            "    blib_entityMask = vec4(" + maskLiteral + ", 0.0, 0.0, 1.0);\n"
                + "    blib_entityLightmap = vec4(0.0, 0.0, 0.0, 1.0);\n"
                + "    blib_entityNormal = vec4(0.5, 0.5, 0.5, 1.0);\n"
                + thermalDataWrite
                + "    blib_entitySpecular = vec4(0.0, 0.0, 0.0, 0.0);\n"
                + "    blib_entityMaterialId = vec4(0.0, 0.0, 0.0, 1.0);\n";

        return insertBeforeFinalCloseBrace(withExt, writes);
    }

    private static String insertAfterVersion(String source, String snippet) {
        var matcher = VERSION_DIRECTIVE.matcher(source);

        if (!matcher.find()) {
            // No #version -> fall back to inserting at the very top.
            return snippet + source;
        }

        var insertAt = matcher.end();
        return source.substring(0, insertAt) + "\n" + snippet + source.substring(insertAt);
    }

    private static String insertBeforeMain(String source, String snippet) {
        var matcher = MAIN_OPEN.matcher(source);

        if (!matcher.find()) {
            return source;
        }

        var insertAt = matcher.start();
        return source.substring(0, insertAt) + snippet + source.substring(insertAt);
    }

    private static String insertAtMainStart(String source, String snippet) {
        var matcher = MAIN_OPEN.matcher(source);

        if (!matcher.find()) {
            return source;
        }

        var insertAt = matcher.end();
        return source.substring(0, insertAt) + "\n" + snippet + source.substring(insertAt);
    }

    private static String insertBeforeFinalCloseBrace(String source, String snippet) {
        var lastBrace = source.lastIndexOf('}');

        if (lastBrace < 0) {
            return source;
        }

        return source.substring(0, lastBrace) + snippet + source.substring(lastBrace);
    }
}
