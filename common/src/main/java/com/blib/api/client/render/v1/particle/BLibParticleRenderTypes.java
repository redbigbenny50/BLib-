package com.blib.api.client.render.v1.particle;

import com.mojang.blaze3d.systems.RenderSystem;
import com.mojang.blaze3d.vertex.BufferBuilder;
import com.mojang.blaze3d.vertex.DefaultVertexFormat;
import com.mojang.blaze3d.vertex.Tesselator;
import com.mojang.blaze3d.vertex.VertexFormat;
import net.minecraft.client.particle.ParticleRenderType;
import net.minecraft.client.renderer.texture.TextureAtlas;
import net.minecraft.client.renderer.texture.TextureManager;
import org.jetbrains.annotations.Nullable;

/**
 * Extra particle render types.
 * <p>
 * {@link #TRANSLUCENT_BEHIND_GLASS} looks exactly like vanilla's {@code PARTICLE_SHEET_TRANSLUCENT}, but is drawn
 * BEFORE translucent blocks (glass, water, ice) instead of after them. Vanilla draws translucent particles last, and
 * glass writes depth, so any translucent particle behind a window fails the depth test and vanishes (outside Fabulous
 * graphics). Drawn first, the glass is then laid over the particles and tints them like everything else behind it.
 * <p>
 * BLib draws this type itself, just before the translucent block layer (see {@code
 * MixinLevelRenderer_EarlyTranslucentParticles}); the particle engine's own passes skip it because
 * {@link ParticleRenderType#begin} returns null outside that draw. Works the same on Fabric (whose engine never
 * iterates custom types) and NeoForge.
 */
public final class BLibParticleRenderTypes {

    /** True only while BLib's early pass is drawing, so the engine's normal passes skip this type. */
    private static boolean drawingEarly;

    public static final ParticleRenderType TRANSLUCENT_BEHIND_GLASS = new ParticleRenderType() {

        @Override
        public @Nullable BufferBuilder begin(Tesselator tesselator, TextureManager textureManager) {
            if (!drawingEarly) {
                return null;
            }

            // Same state as vanilla's PARTICLE_SHEET_TRANSLUCENT.
            RenderSystem.depthMask(true);
            RenderSystem.setShaderTexture(0, TextureAtlas.LOCATION_PARTICLES);
            RenderSystem.enableBlend();
            RenderSystem.defaultBlendFunc();

            return tesselator.begin(VertexFormat.Mode.QUADS, DefaultVertexFormat.PARTICLE);
        }

        @Override
        public String toString() {
            return "BLIB_TRANSLUCENT_BEHIND_GLASS";
        }
    };

    private BLibParticleRenderTypes() {}

    /** Internal: opens and closes the early draw window. */
    public static void setDrawingEarly(boolean drawing) {
        drawingEarly = drawing;
    }
}
