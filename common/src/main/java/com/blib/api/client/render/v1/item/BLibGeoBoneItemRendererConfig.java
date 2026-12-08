package com.blib.api.client.render.v1.item;

import net.minecraft.client.Minecraft;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.function.Predicate;
import java.util.function.Supplier;

import com.blib.api.client.render.v1.BLibTransform;
import com.blib.internal.client.render.item.config.BLibItemRendererConfigs;

/**
 * Configuration for a {@link BLibGeoBoneItemRenderer}: which bone of which geo model to draw, its texture, and
 * per-{@link net.minecraft.world.item.ItemDisplayContext} transforms, with an optional set for shield blocking.
 *
 * @param geoModel           Geo JSON to take bones from, usually an existing entity's.
 * @param texture            Texture for the bone subtree, usually the source entity's.
 * @param boneName           Bone whose subtree is rendered; nothing outside it is drawn.
 * @param hiddenBoneNames    Descendant bones to hide while rendering the subtree.
 * @param idleTransforms     Per-context transforms when not blocking; missing contexts use
 *                           {@link BLibTransform#IDENTITY}.
 * @param blockingTransforms Transforms while {@code isBlocking} is true, or {@code null} to always use
 *                           {@code idleTransforms}.
 * @param isBlocking         Per-frame blocking check; the default reads the local player, so it suits first person
 *                           only.
 * @param assetConfigId      Asset id when built with {@link #fromAsset} (used by the modeler inspector); null
 *                           otherwise.
 */
public record BLibGeoBoneItemRendererConfig(
    ResourceLocation geoModel,
    ResourceLocation texture,
    String boneName,
    List<String> hiddenBoneNames,
    BLibItemTransforms idleTransforms,
    @Nullable BLibItemTransforms blockingTransforms,
    Predicate<ItemStack> isBlocking,
    @Nullable ResourceLocation assetConfigId
) {

    public BLibGeoBoneItemRendererConfig {
        if (boneName == null || boneName.isBlank()) {
            throw new IllegalArgumentException("boneName must be non-blank");
        }

        hiddenBoneNames = List.copyOf(hiddenBoneNames);
    }

    public static Builder builder(ResourceLocation geoModel, ResourceLocation texture, String boneName) {
        return new Builder(geoModel, texture, boneName);
    }

    /**
     * Builds a config from a JSON asset entry loaded by {@code BLibItemRendererConfigLoader}. Transforms are read live
     * via {@link BLibTunableItemTransforms#wrapDynamic}, so reloads apply without a new renderer; model, texture and
     * bone are fixed at construction. {@code itemId} is the item's registry id.
     */
    public static BLibGeoBoneItemRendererConfig fromAsset(
        ResourceLocation itemId,
        ResourceLocation configId,
        Predicate<ItemStack> isBlocking
    ) {
        var resolved = BLibItemRendererConfigs.getOrNull(configId);

        Supplier<BLibItemTransforms> idleSupplier = () -> {
            var live = BLibItemRendererConfigs.getOrNull(configId);
            return live != null ? live.idleTransforms() : null;
        };

        Supplier<BLibItemTransforms> blockingSupplier = () -> {
            var live = BLibItemRendererConfigs.getOrNull(configId);
            return live != null ? live.blockingTransforms() : null;
        };

        var idleTunable = BLibTunableItemTransforms.wrapDynamic(itemId, BLibItemTransformMode.IDLE, idleSupplier);
        var blockingTunable = BLibTunableItemTransforms.wrapDynamic(itemId, BLibItemTransformMode.BLOCKING, blockingSupplier);

        // Placeholder structural fields when the asset isn't loaded yet — boneName must satisfy the non-blank
        // invariant.
        var model = resolved != null ? resolved.model() : ResourceLocation.fromNamespaceAndPath("blib", "missing");
        var texture = resolved != null ? resolved.texture() : ResourceLocation.fromNamespaceAndPath("blib", "missing");
        var bone = resolved != null ? resolved.boneName() : "missing";
        var hiddenBoneNames = resolved != null ? resolved.hiddenBoneNames() : List.<String>of();

        return new BLibGeoBoneItemRendererConfig(model, texture, bone, hiddenBoneNames, idleTunable, blockingTunable, isBlocking, configId);
    }

    public static final class Builder {

        private final ResourceLocation geoModel;

        private final ResourceLocation texture;

        private final String boneName;

        private List<String> hiddenBoneNames = List.of();

        private BLibItemTransforms idleTransforms = BLibItemTransforms.builder().build();

        private @Nullable BLibItemTransforms blockingTransforms = null;

        private Predicate<ItemStack> isBlocking = BLibGeoBoneItemRendererConfig::defaultIsBlockingPredicate;

        private Builder(ResourceLocation geoModel, ResourceLocation texture, String boneName) {
            this.geoModel = geoModel;
            this.texture = texture;
            this.boneName = boneName;
        }

        public Builder idleTransforms(BLibItemTransforms transforms) {
            this.idleTransforms = transforms;
            return this;
        }

        public Builder blockingTransforms(BLibItemTransforms transforms) {
            this.blockingTransforms = transforms;
            return this;
        }

        public Builder hiddenBones(String... boneNames) {
            this.hiddenBoneNames = List.of(boneNames);
            return this;
        }

        public Builder isBlocking(Predicate<ItemStack> predicate) {
            this.isBlocking = predicate;
            return this;
        }

        public BLibGeoBoneItemRendererConfig build() {
            return new BLibGeoBoneItemRendererConfig(
                geoModel,
                texture,
                boneName,
                hiddenBoneNames,
                idleTransforms,
                blockingTransforms,
                isBlocking,
                null
            );
        }
    }

    /**
     * The Builder's default blocking predicate: true when the local client player is actively using {@code stack}
     * (e.g., holding right-mouse on a shield). Exposed so callers of {@link #fromAsset} and
     * {@code BLibClientRegistryAccess#registerGeoBoneItemRendererFromAsset} can reuse it without rewriting the body.
     * <p>
     * Correct for first-person rendering of the local player only — third-person views of remote players hit the same
     * predicate but the {@code player} reference is always the local player, so remote use state isn't reflected.
     */
    public static boolean defaultIsBlockingPredicate(ItemStack stack) {
        var mc = Minecraft.getInstance();
        var player = mc.player;

        if (player == null) {
            return false;
        }

        if (!player.isUsingItem()) {
            return false;
        }

        return player.getUseItem() == stack;
    }
}
