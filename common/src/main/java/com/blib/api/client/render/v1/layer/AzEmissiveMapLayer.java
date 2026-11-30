package com.blib.api.client.render.v1.layer;

import net.minecraft.resources.ResourceLocation;
import org.jetbrains.annotations.Nullable;

import java.util.function.Function;
import java.util.function.ToIntFunction;

import com.blib.api.client.render.v1.AzRendererPipelineContext;
import com.blib.api.client.texture.v1.EmissiveMapTexture;
import com.blib.api.common.color.v1.Color;

/**
 * Renders a grayscale emissive intensity map over the base texture. Black pixels produce no emission, white pixels
 * produce full emission, and intermediate grayscale values produce partial emission. Uses textures with the "_emissive"
 * suffix. Unlike AzAutoGlowingLayer, the original base texture is not modified.
 * <p>
 * AzureLib 3.2.10 (ported Nov 28). Use it where a glow should fade in and out across a surface instead of being all on
 * or all off: put {@code <texture>_emissive.png} beside the texture (same size, grayscale), or name a map with
 * {@link #withTexture}.
 * </p>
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
