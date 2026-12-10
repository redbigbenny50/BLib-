package com.blib.api.client.render.v1;

import com.mojang.blaze3d.vertex.VertexConsumer;

/**
 * Passes vertices through with their texture coordinates multiplied by a scale, so an overlay texture keeps the same
 * density on a model whose own texture is larger or smaller. Done on the vertices because the entity shaders don't read
 * the texture matrix (only glint-style shaders do), which made {@code RenderSystem.setTextureMatrix} a no-op there, and
 * the batch flush it needed cost a draw call per mob. The overlay texture must repeat (the default) for a scale above
 * 1.
 */
public final class ScaledUvVertexConsumer implements VertexConsumer {

    private final VertexConsumer delegate;

    private final float scaleU;

    private final float scaleV;

    private ScaledUvVertexConsumer(VertexConsumer delegate, float scaleU, float scaleV) {
        this.delegate = delegate;
        this.scaleU = scaleU;
        this.scaleV = scaleV;
    }

    /** {@code delegate} itself when the scale is 1, so the common case adds nothing. */
    public static VertexConsumer of(VertexConsumer delegate, float scale) {
        return scale == 1.0F ? delegate : new ScaledUvVertexConsumer(delegate, scale, scale);
    }

    @Override
    public VertexConsumer addVertex(float x, float y, float z) {
        delegate.addVertex(x, y, z);
        return this;
    }

    @Override
    public VertexConsumer setColor(int red, int green, int blue, int alpha) {
        delegate.setColor(red, green, blue, alpha);
        return this;
    }

    @Override
    public VertexConsumer setUv(float u, float v) {
        delegate.setUv(u * scaleU, v * scaleV);
        return this;
    }

    @Override
    public VertexConsumer setUv1(int u, int v) {
        delegate.setUv1(u, v);
        return this;
    }

    @Override
    public VertexConsumer setUv2(int u, int v) {
        delegate.setUv2(u, v);
        return this;
    }

    @Override
    public VertexConsumer setNormal(float x, float y, float z) {
        delegate.setNormal(x, y, z);
        return this;
    }

    @Override
    public void addVertex(
        float x,
        float y,
        float z,
        int color,
        float u,
        float v,
        int packedOverlay,
        int packedLight,
        float normalX,
        float normalY,
        float normalZ
    ) {
        // The delegate's own one-call path (fast in the game's buffer), with the scaled coordinates.
        delegate.addVertex(x, y, z, color, u * scaleU, v * scaleV, packedOverlay, packedLight, normalX, normalY, normalZ);
    }
}
