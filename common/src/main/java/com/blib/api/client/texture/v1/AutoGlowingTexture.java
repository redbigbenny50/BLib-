package com.blib.api.client.texture.v1;

import com.mojang.blaze3d.pipeline.RenderCall;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.texture.AbstractTexture;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.client.resources.metadata.texture.TextureMetadataSection;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.server.packs.resources.Resource;
import net.minecraft.server.packs.resources.ResourceManager;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.util.Optional;
import java.util.concurrent.ExecutionException;

import com.blib.api.BLibAPI;
import com.blib.mod.BLib;

public class AutoGlowingTexture extends AzAbstractTexture {

    protected final ResourceLocation textureBase;

    protected final ResourceLocation glowLayer;

    /** {@return whether the texture has an animation section in its .mcmeta} */
    private static boolean hasAnimationMetadata(ResourceManager resourceManager, ResourceLocation texture) {
        return resourceManager.getResource(texture).flatMap(resource -> {
            try {
                return resource.metadata()
                    .getSection(net.minecraft.client.resources.metadata.animation.AnimationMetadataSection.SERIALIZER);
            } catch (java.io.IOException exception) {
                return java.util.Optional.empty();
            }
        }).isPresent();
    }

    public AutoGlowingTexture(ResourceLocation originalLocation, ResourceLocation location) {
        super(originalLocation);
        this.textureBase = originalLocation;
        this.glowLayer = location;
    }

    @Nullable
    @Override
    protected RenderCall loadTexture(ResourceManager resourceManager, Minecraft mc) throws IOException {
        AbstractTexture originalTexture;

        try {
            // If another mod (GeckoLib, for one) replaced the base texture's animated wrapper with its own, the
            // glowmask would be built from the whole frame strip squashed together. An animated base that is not ours
            // is re-registered as ours first.
            originalTexture = mc.submit(() -> {
                var textureManager = mc.getTextureManager();
                var texture = textureManager.getTexture(this.textureBase);

                if (!(texture instanceof AnimatableTexture) && hasAnimationMetadata(resourceManager, this.textureBase)) {
                    var ours = new AnimatableTexture(this.textureBase);
                    textureManager.register(this.textureBase, ours);
                    texture = ours;
                }

                return texture;
            }).get();
        } catch (InterruptedException | ExecutionException e) {
            throw new IOException("Failed to load original texture: " + this.textureBase, e);
        }

        Resource textureBaseResource = resourceManager.getResourceOrThrow(this.textureBase);
        NativeImage baseImage = originalTexture instanceof DynamicTexture dynamicTexture
            ? dynamicTexture.getPixels()
            : NativeImage.read(textureBaseResource.open());
        NativeImage glowImage = null;
        Optional<TextureMetadataSection> textureBaseMeta = textureBaseResource.metadata()
            .getSection(TextureMetadataSection.SERIALIZER);
        boolean blur = textureBaseMeta.isPresent() && textureBaseMeta.get().isBlur();
        boolean clamp = textureBaseMeta.isPresent() && textureBaseMeta.get().isClamp();

        try {
            Optional<Resource> glowLayerResource = resourceManager.getResource(this.glowLayer);
            GeoGlowingTextureMeta glowLayerMeta = null;

            if (glowLayerResource.isPresent()) {
                glowImage = NativeImage.read(glowLayerResource.get().open());

                if (baseImage.getWidth() != glowImage.getWidth() || baseImage.getHeight() != glowImage.getHeight()) {
                    BLib.LOGGER.error(
                        "Glowmask size mismatch with base texture. Base size: {}x{}, Glowmask size: {}x{}, Location: {}",
                        baseImage.getWidth(),
                        baseImage.getHeight(),
                        glowImage.getWidth(),
                        glowImage.getHeight(),
                        this.glowLayer
                    );
                    glowImage.close();

                    if (!(originalTexture instanceof DynamicTexture)) {
                        baseImage.close();
                    }

                    AzGlowCoverage.unregister(this.glowLayer);
                    return null;
                }

                try {
                    glowLayerMeta = GeoGlowingTextureMeta.fromExistingImage(glowImage);
                } catch (IllegalStateException emptyMask) {
                    // No visible pixel: the blank glowmask is kept, so it glows nowhere and the layer skips it.
                    glowLayerMeta = null;
                }
            } else {
                Optional<GeoGlowingTextureMeta> meta = textureBaseResource.metadata()
                    .getSection(GeoGlowingTextureMeta.DESERIALIZER);

                if (meta.isPresent()) {
                    glowLayerMeta = meta.get();
                    glowImage = new NativeImage(baseImage.getWidth(), baseImage.getHeight(), true);
                }
            }

            if (glowLayerMeta != null) {
                glowLayerMeta.createImageMask(baseImage, glowImage);

                if (BLibAPI.isDevelopmentEnvironment()) {
                    printDebugImageToDisk(this.textureBase, baseImage);
                    printDebugImageToDisk(this.glowLayer, glowImage);
                }
            }
        } catch (IOException e) {
            BLib.LOGGER.warn("Resource failed to open for glowlayer meta: {}", this.glowLayer, e);
        } catch (RuntimeException e) {
            // Broken glowsections metadata (no sections, a 0-size or out-of-bounds section): glow nowhere rather than
            // let the texture manager turn the error into a client crash.
            BLib.LOGGER.warn("Invalid glowlayer metadata, this texture will not glow: {}", this.glowLayer, e);

            if (glowImage != null) {
                glowImage.close();
            }

            glowImage = new NativeImage(baseImage.getWidth(), baseImage.getHeight(), true);
        }

        // With no glowmask and no glowsections metadata, the whole base texture glows. Irradiated xenos rely on this.
        NativeImage mask = glowImage != null ? glowImage : copyImage(baseImage);

        boolean animated = originalTexture instanceof AnimatableTexture animatableTexture
            && animatableTexture
                .isAnimated();

        // Record which UV areas actually glow, so AzAutoGlowingLayer can skip quads that would draw nothing.
        if (animated) {
            var frameSize = ((AnimatableTexture) originalTexture).animationContents.frameSize;
            AzGlowCoverage.registerFrames(this.glowLayer, mask, frameSize.width(), frameSize.height());
        } else {
            AzGlowCoverage.register(this.glowLayer, mask);
        }

        return () -> {
            // An animated base takes its glowmask on the render thread and uploads the current frame of both itself.
            // Uploading the base below as well would show every frame squashed together until the next frame change.
            if (animated) {
                var contents = ((AnimatableTexture) originalTexture).animationContents;

                // The base may have been reloaded as a plain texture since; it re-makes this glowmask itself.
                if (contents != null && contents.animatedTexture != null) {
                    contents.animatedTexture.setGlowMaskTexture(this, baseImage, mask);
                } else {
                    mask.close();
                }

                baseImage.close();
                return;
            }

            uploadSimple(getId(), mask, blur, clamp);

            if (originalTexture instanceof DynamicTexture dynamicTexture) {
                dynamicTexture.upload();
            } else {
                uploadSimple(originalTexture.getId(), baseImage, blur, clamp);
            }
        };
    }

    private static NativeImage copyImage(NativeImage image) {
        NativeImage copy = new NativeImage(image.getWidth(), image.getHeight(), true);
        copy.copyFrom(image);
        return copy;
    }
}
