package com.blib.api.client.render.v1.layer;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.function.Function;
import java.util.function.ToIntFunction;

import com.blib.api.client.render.v1.AzRendererPipelineContext;
import com.blib.api.client.texture.v1.EmissiveMapTexture;
import com.blib.api.common.color.v1.Color;

/**
 * Renders a grayscale {@code _emissive} map over the base texture: black emits nothing, white full, grays partial. Use
 * it for glows that fade across a surface; name a different map with {@link #withTexture}.
 */
public class AzEmissiveMapLayer<K, T> extends AzAutoGlowingLayer<K, T> {

    public AzEmissiveMapLayer() {
        super();
    }

    public AzEmissiveMapLayer(Color glowColor) {
        super(glowColor);
    }

    public AzEmissiveMapLayer(
        @Nullable ToIntFunction<AzRendererPipelineContext<K, T>> glowColor
    ) {
        super(glowColor);
    }

    @Override
    protected boolean usesGeneratedGlowTexture() {
        return true;
    }

    @Override
    protected @Nullable ResourceLocation getGlowTexture(AzRendererPipelineContext<K, T> context) {
        ResourceLocation baseTexture = context.rendererPipeline()
            .config()
            .textureLocation(context.currentEntity(), context.animatable());

        if (baseTexture == null) {
            return null;
        }

        if (!hasTextureProvider()) {
            return EmissiveMapTexture.getEmissiveResource(baseTexture);
        }

        ResourceLocation map = getProvidedTexture(context);
        return map == null ? null : EmissiveMapTexture.getEmissiveResource(baseTexture, map);
    }

    @Override
    public AzEmissiveMapLayer<K, T> withTexture(ResourceLocation texture) {
        return withTexture(context -> texture);
    }

    @Override
    public AzEmissiveMapLayer<K, T> withTexture(Function<AzRendererPipelineContext<K, T>, ResourceLocation> provider) {
        super.withTexture(provider);
        return this;
    }
}
