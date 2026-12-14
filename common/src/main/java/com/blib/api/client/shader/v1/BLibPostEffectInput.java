package com.blib.api.client.shader.v1;

/**
 * Optional inputs a post-effect's fragment shader can request. Each input maps to a fixed sampler binding name (shown
 * in parens below) that the framework wires automatically when the effect runs. Effects only request the inputs they
 * actually use; unused MRT attachments aren't allocated when no active effect needs them.
 */
public enum BLibPostEffectInput {

    /** {@code sampler2D DiffuseSampler} — current scene color (the framebuffer up to the moment this effect runs). */
    COLOR_TEXTURE,

    /** {@code sampler2D depthtex0} — current scene depth, sampled with screen-space texCoord. */
    DEPTH_TEXTURE,

    /**
     * {@code sampler2D lightmap} — Minecraft's {@code LightTexture} (a 16x16 LUT). Sampled with lightmap coordinates
     * (block-light on x, sky-light on y); has no per-fragment screen-space form on its own. Combine with
     * {@link #ENTITY_LIGHTMAP} for entities, or with heuristic warm-pixel detection in {@link #COLOR_TEXTURE} for world
     * heat sources.
     */
    LIGHTMAP_TEXTURE,

    /**
     * {@code sampler2D entityMask}, RG8, screen-space. R is the category: 1.0 entity, 0.5 terrain, 0.25 particle, 0.0
     * not captured (sky, GUI); pick one with {@code step()} thresholds. G is a two-lane background-entity flag (lane A
     * adds 0.25, lane B 0.5) that lets a post-effect draw flagged entities as world; single-lane users treat any
     * non-zero G as set. Requires the MainTarget MRT mixin (not active under Iris/Oculus).
     */
    ENTITY_MASK,

    /**
     * {@code sampler2D entityLightmap} — RGBA8, sampled with screen-space texCoord. The lightmap value sampled at the
     * entity's per-fragment lightmap coord during its original draw. Black for non-entity pixels. Same MRT requirement
     * as {@link #ENTITY_MASK}.
     */
    ENTITY_LIGHTMAP,

    /**
     * {@code sampler2D entityNormal}, RGBA8: the entity fragment's normal packed as {@code n * 0.5 + 0.5}; unpack with
     * {@code normalize(rgb * 2.0 - 1.0)}. Alpha is 1 on entity fragments and 0 elsewhere; gate on it before unpacking.
     * Same MRT requirement as {@link #ENTITY_MASK}.
     */
    ENTITY_NORMAL,

    /**
     * {@code sampler2D entityDrawData}, RGBA8: R the raw texel red ({@code Sampler0.r}), G and B the raw block and sky
     * light coords ({@code UV2 / 240}), A the vanilla diffuse face-light term. Same MRT requirement as
     * {@link #ENTITY_MASK}.
     */
    ENTITY_DRAW_DATA,

    /**
     * {@code sampler2D entitySpecular}, RGBA8: optional LabPBR-style data (R smoothness, G roughness, B metalness, A
     * emission). Stays zero unless an entity shader declares {@code uniform sampler2D EntitySpecular}; the thermal
     * shader then uses its non-PBR branch. Same MRT requirement as {@link #ENTITY_MASK}.
     */
    ENTITY_SPECULAR,

    /**
     * {@code sampler2D entityMaterialId}, R8: {@code (BlibMaterialId & 0xFF) / 255} from an optional
     * {@code uniform int BlibMaterialId}, 0 where it isn't declared. Used by the thermal shader for per-material heat;
     * always allocated so the binding is stable. Same MRT requirement as {@link #ENTITY_MASK}.
     */
    ENTITY_MATERIAL_ID,

    /**
     * {@code sampler2D dhDepthTex} — Distant Horizons' depth texture, so far-away terrain (LODs) can be told from sky:
     * Minecraft's own depth is at the far plane behind LODs. Only bound while DH is installed, running on OpenGL and
     * ready; check {@link BLibDistantHorizonsDepth#textureId()} (positive when bound) before sampling, and compare
     * against {@link BLibDistantHorizonsDepth#farDepth()}.
     */
    DISTANT_HORIZONS_DEPTH
}
