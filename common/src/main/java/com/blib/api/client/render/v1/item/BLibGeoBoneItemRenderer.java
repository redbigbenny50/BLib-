package com.blib.api.client.render.v1.item;

import net.minecraft.world.item.ItemDisplayContext;
import net.minecraft.world.item.ItemStack;
import org.jetbrains.annotations.Nullable;
import org.joml.Vector3f;

import java.util.Set;
import java.util.UUID;

import com.blib.api.client.model.v1.AzBakedModel;
import com.blib.api.client.render.v1.AzRendererPipelineContext;
import com.blib.api.client.render.v1.BLibTransform;
import com.blib.api.client.render.v1.item.model.BLibGeoBoneItemModelRenderer;
import com.blib.api.client.render.v1.item.pipeline.AzItemRendererPipeline;
import com.blib.api.client.render.v1.item.pipeline.AzItemRendererPipelineContext;

/**
 * Renders one named bone subtree of an existing geo model as an item, such as a mob's head as a shield. Only the target
 * subtree is walked, so changes above it don't move the item. Animation is frozen at bind pose and the bone's pivot is
 * anchored to the pose-stack origin, after the context's {@link BLibTransform}. Register it like any
 * {@link AzItemRenderer}.
 */
public class BLibGeoBoneItemRenderer extends AzItemRenderer {

    private final BLibGeoBoneItemRendererConfig config;

    public BLibGeoBoneItemRenderer(BLibGeoBoneItemRendererConfig config) {
        super(buildConfig(config));
        this.config = config;
    }

    public BLibGeoBoneItemRendererConfig geoBoneItemConfig() {
        return config;
    }

    private static AzItemRendererConfig buildConfig(BLibGeoBoneItemRendererConfig config) {
        var hiddenBoneNames = Set.copyOf(config.hiddenBoneNames());

        return AzItemRendererConfig.builder(config.geoModel(), config.texture())
            .setModelRenderer(
                (pipeline, layerRenderer) -> new BLibGeoBoneItemModelRenderer(
                    (AzItemRendererPipeline) pipeline,
                    layerRenderer,
                    config.boneName()
                )
            )
            .disableAnimationInAllContexts()
            .setBoneVisibilityFilter((bone, stack) -> hiddenBoneNames.contains(bone.getName()))
            .setPrerenderEntry(context -> {
                applyTransforms(config, context);
                return context;
            })
            .build();
    }

    private static void applyTransforms(BLibGeoBoneItemRendererConfig config, AzRendererPipelineContext<UUID, ItemStack> context) {
        var itemContext = (AzItemRendererPipelineContext) context;
        var displayContext = itemContext.getTransformType();
        var stack = context.animatable();

        // Short-circuit the blocking predicate when the debug `force-blocking` toggle is on so the user
        // can tune blocking-pose transforms (with gizmos / set-nudge commands) without physically holding
        // RMB. Otherwise the predicate runs as normal — typically `isBlocking` checks the player's use state.
        var blockingActive = config.blockingTransforms() != null
            && (BLibItemTransformOverrides.isForceBlockingEnabled() || config.isBlocking().test(stack));

        BLibTransform transform = null;

        if (blockingActive) {
            transform = config.blockingTransforms().getOrNull(displayContext);
        }

        if (transform == null) {
            // Cascade: blocking is treated as a per-context override layered on top of idle. Any context the
            // user didn't explicitly set on the blocking transforms falls through to idle, instead of snapping
            // to IDENTITY (which would yank the item to model origin during a block).
            transform = config.idleTransforms().get(displayContext);
        }

        // Fixed-surface overrides: callers flip one of these flags immediately before invoking the item-render
        // pipeline, so the FIXED display context can resolve to separately-tuned item-frame, wall-block, and
        // floor-block transforms. Surface placement changes translation and pivot behavior enough that a single
        // rotation cannot reliably derive one from another.
        if (displayContext == ItemDisplayContext.FIXED) {
            if (BLibItemTransformOverrides.isRenderAsWallBlock()) {
                var wallTransform = fixedSurfaceTransform(
                    config,
                    blockingActive,
                    BLibItemTransforms::getFixedWallOrNull
                );

                if (wallTransform != null) {
                    transform = wallTransform;
                }
            } else if (BLibItemTransformOverrides.isRenderAsGroundBlock()) {
                var groundTransform = fixedSurfaceTransform(
                    config,
                    blockingActive,
                    BLibItemTransforms::getFixedGroundOrNull
                );

                if (groundTransform != null) {
                    transform = groundTransform;
                }
            }
        }

        var pivot = bonePivotInPoseFrame(context.bakedModel(), config.boneName());
        var poseStack = itemContext.poseStack();

        // pose = T(translation) T(user.pivot) R S T(-user.pivot) T(-bone.pivot/16). The last term cancels the bind
        // transform's
        // pivot, so the bone's pivot lands on the user-transformed origin and rotation/scale act around it.
        transform.apply(poseStack);
        poseStack.translate(-pivot.x, -pivot.y, -pivot.z);
    }

    private static @Nullable BLibTransform fixedSurfaceTransform(
        BLibGeoBoneItemRendererConfig config,
        boolean blockingActive,
        java.util.function.Function<BLibItemTransforms, @Nullable BLibTransform> getter
    ) {
        if (blockingActive && config.blockingTransforms() != null) {
            var blocking = getter.apply(config.blockingTransforms());

            if (blocking != null) {
                return blocking;
            }
        }

        return getter.apply(config.idleTransforms());
    }

    /**
     * Returns the bone's authored pivot point in pose-stack coordinates (BLib's per-16 block convention, with the
     * X-axis flip already applied by the model factory). The bone walk's bind transform
     * {@code T(+pivot) · R · S · T(-pivot)} is rotation-around-pivot in BLib coords, so the pivot point is invariant
     * under the bone walk and ends up at exactly this position in pose-stack frame.
     */
    private static Vector3f bonePivotInPoseFrame(AzBakedModel model, String boneName) {
        var bone = model.getBoneOrNull(boneName);

        if (bone == null) {
            return new Vector3f();
        }

        return new Vector3f(bone.getPivotX() / 16f, bone.getPivotY() / 16f, bone.getPivotZ() / 16f);
    }
}
